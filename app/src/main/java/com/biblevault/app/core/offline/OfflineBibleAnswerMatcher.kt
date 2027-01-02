package com.biblevault.app.core.offline

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Deterministic, pure-JVM offline Q&A matcher & hybrid answer router.
 *
 * Scales cleanly in two modes:
 * 1. Direct in-memory index (unit tests / pure JVM benchmarks)
 * 2. Candidate scoring mode via [scoreCandidates] fed by [OfflineQaSqliteStore] FTS4 (`LIMIT 25`)
 *
 * Priority order:
 * 1. Crisis / self-harm safety response (multilingual EN / TE / Romanized TE)
 * 2. Multi-turn conversation guard -> NeedsLiveAi (never leaks generic/cached answers)
 * 3. Exact offline Q&A / variation match (EN, TE, or Romanized TE alias/variation)
 * 4. Direct Scripture reference lookup ("John 3:16", "యోహాను 3:16", "yohanu 3:16", "Psalm 23")
 * 5. Personalized / private query guard -> NeedsLiveAi (never shares cached/generic private answers)
 * 6. High-confidence scored Q&A match (strict margin over runner-up)
 * 7. Ambiguous close Bible matches -> NeedsClarification (never guesses a wrong answer!)
 * 8. Out-of-domain / low-confidence -> NeedsLiveAi (with FTS keywords for Related Scripture fallback)
 */
class OfflineBibleAnswerMatcher(
    entries: List<OfflineQaEntry>
) {
    private data class IndexedEntry(
        val entry: OfflineQaEntry,
        val normEn: String,
        val normTe: String,
        val normAliases: List<String>,
        val keywordSet: Set<String>,
        val questionEnTokens: Set<String>,
        val questionTeTokens: Set<String>,
        val aliasTokens: Set<String>,
        val topicTokens: Set<String>
    )

    private val indexed: List<IndexedEntry> = entries.map { indexEntry(it) }

    // O(1) exact lookup map across primary questions + all aliases/variations (scales cleanly to 200k+ variations)
    private val exactIndex: Map<String, OfflineQaEntry> = buildMap {
        for (item in indexed) {
            if (item.normEn.isNotEmpty()) putIfAbsent(item.normEn, item.entry)
            if (item.normTe.isNotEmpty()) putIfAbsent(item.normTe, item.entry)
            for (alias in item.normAliases) {
                if (alias.isNotEmpty()) putIfAbsent(alias, item.entry)
            }
        }
    }

    // Lightweight inverted token index for fast pure-JVM candidate pre-filtering (mirrors SQLite FTS4)
    private val invertedIndex: Map<String, IntArray> = buildMap<String, MutableList<Int>> {
        indexed.forEachIndexed { idx, item ->
            val allTokens = item.questionEnTokens + item.questionTeTokens + item.aliasTokens + item.keywordSet + item.topicTokens
            for (tok in allTokens) {
                if (tok.length >= 2) getOrPut(tok) { ArrayList(4) }.add(idx)
            }
        }
    }.mapValues { it.value.toIntArray() }

    val entryCount: Int get() = indexed.size
    val exactVariationCount: Int get() = exactIndex.size

    fun route(
        query: String,
        hasConversationHistory: Boolean = false,
        approvedOnly: Boolean = false
    ): OfflineRouteResult {
        val trimmed = query.trim()
        val lang = OfflineBibleQueryNormalizer.detectLanguage(trimmed)

        if (trimmed.isBlank()) {
            return OfflineRouteResult.NeedsLiveAi("empty", lang, emptyList())
        }

        // 1. Crisis safety handling (multilingual EN / TE / Romanized TE)
        if (OfflineBibleQueryNormalizer.isCrisisQuery(trimmed)) {
            val reply = if (lang == "te") CRISIS_TE else CRISIS_EN
            return OfflineRouteResult.CrisisResponse(reply, lang)
        }

        // 2. Never reuse shared offline Q&A for multi-turn personalized follow-ups
        if (hasConversationHistory) {
            return OfflineRouteResult.NeedsLiveAi(
                reason = "multi_turn_conversation",
                detectedLanguage = lang,
                ftsKeywords = OfflineBibleQueryNormalizer.expandTokens(trimmed).take(5)
            )
        }

        // 3. O(1) exact normalized match (EN / TE / Romanized alias / variation)
        // Checked BEFORE direct reference lookup so e.g. "What is Psalm 23 about?" hits its exact study answer,
        // while pure refs like "Psalm 23" or "John 3:16" hit DirectScripture right below.
        val normQuery = OfflineBibleQueryNormalizer.normalizeExact(trimmed)
        if (!OfflineBibleQueryNormalizer.isPersonalizedQuery(trimmed)) {
            val exact = exactIndex[normQuery]
            if (exact != null && (!approvedOnly || exact.reviewStatus == OfflineQaEntry.REVIEW_APPROVED)) {
                return OfflineRouteResult.QaMatch(
                    entry = exact,
                    confidence = 1.0,
                    exactMatch = true,
                    detectedLanguage = lang
                )
            }
        }

        // 4. Direct Scripture reference lookup ("John 3:16", "యోహాను 3:16", "yohanu 3:16")
        val directRef = OfflineBibleReferenceParser.parseDirectReference(trimmed)
        if (directRef != null) {
            return OfflineRouteResult.DirectScripture(directRef, lang)
        }

        // 5. Personalized queries must never match a generic study answer
        if (OfflineBibleQueryNormalizer.isPersonalizedQuery(trimmed)) {
            return OfflineRouteResult.NeedsLiveAi(
                reason = "personalized_query",
                detectedLanguage = lang,
                ftsKeywords = OfflineBibleQueryNormalizer.expandTokens(trimmed).take(5)
            )
        }

        // 6. Fast inverted-index candidate selection + deterministic confidence scoring
        val queryGroups = OfflineBibleQueryNormalizer.expandTermGroups(trimmed)
        if (queryGroups.isEmpty()) {
            return OfflineRouteResult.NeedsLiveAi("no_tokens", lang, emptyList())
        }
        val inlineRef = OfflineBibleReferenceParser.extractInlineReference(trimmed)
        val bookOfIntent = OfflineBibleReferenceParser.extractBookOfIntent(trimmed)

        val candidateIndices = LinkedHashSet<Int>()
        for (group in queryGroups) {
            for (tok in group) {
                invertedIndex[tok]?.let { posting ->
                    for (idx in posting) {
                        if (!approvedOnly || indexed[idx].entry.reviewStatus == OfflineQaEntry.REVIEW_APPROVED) {
                            candidateIndices.add(idx)
                        }
                    }
                }
            }
        }

        if (candidateIndices.isEmpty()) {
            return OfflineRouteResult.NeedsLiveAi(
                reason = "no_local_match",
                detectedLanguage = lang,
                ftsKeywords = queryGroups.flatten().distinct().take(5)
            )
        }

        val candidates = candidateIndices.map { indexed[it] }
        return evaluateIndexedCandidates(candidates, normQuery, queryGroups, inlineRef, bookOfIntent, lang)
    }

    companion object {
        const val HIGH_CONFIDENCE_THRESHOLD = 0.62
        const val STRONG_CONFIDENCE_THRESHOLD = 0.78
        const val CLARIFICATION_THRESHOLD = 0.50

        const val CRISIS_EN =
            "You matter and you do not have to carry this alone. If you are thinking about hurting yourself, please reach out right away:\n" +
                "• India (Tele-MANAS, 24×7 free): 14416 or 1-800-891-4416\n" +
                "• USA & Canada: Call or text 988\n" +
                "• International: findahelpline.com\n\n" +
                "Please talk to a trusted friend, family member, pastor, or doctor today. (Psalm 34:18)"

        const val CRISIS_TE =
            "మీ ప్రాణం ఎంతో విలువైనది; ఈ భారాన్ని మీరు ఒంటరిగా మోయాల్సిన అవసరం లేదు. దయచేసి వెంటనే సహాయం పొందండి:\n" +
                "• భారత్ (Tele-MANAS, 24×7 ఉచితం): 14416 లేదా 1-800-891-4416\n" +
                "• USA & Canada: 988\n" +
                "• ఇతర దేశాలు: findahelpline.com\n\n" +
                "మీ కుటుంబ సభ్యులు, స్నేహితులు లేదా పాస్టర్‌తో వెంటనే మాట్లాడండి. (కీర్తనలు 34:18)"

        private fun indexEntry(entry: OfflineQaEntry): IndexedEntry {
            val normEn = OfflineBibleQueryNormalizer.normalizeExact(entry.questionEn)
            val normTe = OfflineBibleQueryNormalizer.normalizeExact(entry.questionTe)
            val safeAliases = (entry.romanizedAliases as List<String>?).orEmpty()
            val safeVars = (entry.variations as List<String>?).orEmpty()
            val safeKeywords = (entry.keywords as List<String>?).orEmpty()
            val allAliases = (safeAliases + safeVars)
                .map { OfflineBibleQueryNormalizer.normalizeExact(it) }
                .filter { it.isNotEmpty() }
                .distinct()
            val kw = safeKeywords.flatMap { OfflineBibleQueryNormalizer.tokenize(it) }.toSet()
            return IndexedEntry(
                entry = entry,
                normEn = normEn,
                normTe = normTe,
                normAliases = allAliases,
                keywordSet = kw,
                questionEnTokens = OfflineBibleQueryNormalizer.expandTokens(entry.questionEn),
                questionTeTokens = OfflineBibleQueryNormalizer.tokenize(entry.questionTe).toSet(),
                aliasTokens = allAliases.flatMap { OfflineBibleQueryNormalizer.tokenize(it) }.toSet(),
                topicTokens = OfflineBibleQueryNormalizer.tokenize(entry.topic).toSet()
            )
        }

        /**
         * Scores a bounded list of candidates fetched from SQLite FTS4 without loading the full KB into RAM.
         */
        fun scoreCandidates(
            query: String,
            candidates: List<OfflineQaEntry>,
            approvedOnly: Boolean = false
        ): OfflineRouteResult {
            val trimmed = query.trim()
            val lang = OfflineBibleQueryNormalizer.detectLanguage(trimmed)
            val filtered = if (approvedOnly) candidates.filter { it.reviewStatus == OfflineQaEntry.REVIEW_APPROVED } else candidates
            if (filtered.isEmpty()) {
                return OfflineRouteResult.NeedsLiveAi("no_candidates", lang, emptyList())
            }
            val normQuery = OfflineBibleQueryNormalizer.normalizeExact(trimmed)
            val queryGroups = OfflineBibleQueryNormalizer.expandTermGroups(trimmed)
            if (queryGroups.isEmpty()) {
                return OfflineRouteResult.NeedsLiveAi("no_tokens", lang, emptyList())
            }
            val inlineRef = OfflineBibleReferenceParser.extractInlineReference(trimmed)
            val bookOfIntent = OfflineBibleReferenceParser.extractBookOfIntent(trimmed)
            return evaluateIndexedCandidates(
                filtered.map { indexEntry(it) },
                normQuery,
                queryGroups,
                inlineRef,
                bookOfIntent,
                lang
            )
        }

        private fun evaluateIndexedCandidates(
            candidates: List<IndexedEntry>,
            normQuery: String,
            queryGroups: List<Set<String>>,
            inlineRef: ParsedScriptureReference?,
            bookOfIntent: String?,
            lang: String
        ): OfflineRouteResult {
            val scored = ArrayList<Pair<IndexedEntry, Double>>(candidates.size)
            for (item in candidates) {
                val s = scoreEntry(item, normQuery, queryGroups, inlineRef, bookOfIntent)
                if (s > 0.0) scored.add(item to s)
            }
            if (scored.isEmpty()) {
                return OfflineRouteResult.NeedsLiveAi(
                    reason = "no_local_match",
                    detectedLanguage = lang,
                    ftsKeywords = queryGroups.flatten().distinct().take(5)
                )
            }

            scored.sortByDescending { it.second }
            val (bestItem, bestScore) = scored[0]
            val secondScore = if (scored.size > 1) scored[1].second else 0.0

            // High confidence: strong absolute score OR high score with clear margin over runner-up
            if (bestScore >= STRONG_CONFIDENCE_THRESHOLD ||
                (bestScore >= HIGH_CONFIDENCE_THRESHOLD && (bestScore - secondScore) >= 0.08)
            ) {
                return OfflineRouteResult.QaMatch(
                    entry = bestItem.entry,
                    confidence = bestScore.coerceAtMost(0.99),
                    exactMatch = false,
                    detectedLanguage = lang
                )
            }

            // Ambiguous close Bible matches -> politely ask for clarification instead of guessing!
            if (scored.size >= 2 && bestScore >= CLARIFICATION_THRESHOLD && secondScore >= 0.45 && (bestScore - secondScore) < 0.08) {
                val suggestions = scored.take(3).map { it.first.entry }
                val msgEn = "Your question could match a few Bible study topics. Could you clarify which one you mean?\n" +
                    suggestions.mapIndexed { i, e -> "${i + 1}. ${e.questionEn}" }.joinToString("\n")
                val msgTe = "మీ ప్రశ్నకు సంబంధించిన కొన్ని బైబిల్ అంశాలు ఉన్నాయి. మీరు దేని గురించి అడుగుతున్నారో స్పష్టం చేయగలరా?\n" +
                    suggestions.mapIndexed { i, e -> "${i + 1}. ${e.questionTe}" }.joinToString("\n")
                return OfflineRouteResult.NeedsClarification(
                    suggestions = suggestions,
                    messageEn = msgEn,
                    messageTe = msgTe,
                    detectedLanguage = lang
                )
            }

            return OfflineRouteResult.NeedsLiveAi(
                reason = if (bestScore > 0.25) "low_confidence" else "no_local_match",
                detectedLanguage = lang,
                ftsKeywords = queryGroups.flatten().distinct().take(5)
            )
        }

        private fun scoreEntry(
            item: IndexedEntry,
            normQuery: String,
            queryGroups: List<Set<String>>,
            inlineRef: ParsedScriptureReference?,
            bookOfIntent: String?
        ): Double {
            var score = 0.0
            val id = item.entry.id

            // Word-boundary-safe exact alias / variation phrase bonus
            if (item.normAliases.any { alias ->
                    alias.length >= 6 && (
                        OfflineBibleQueryNormalizer.containsWholePhrase(normQuery, alias) ||
                            (normQuery.length >= 6 && OfflineBibleQueryNormalizer.containsWholePhrase(alias, normQuery))
                        )
                }
            ) {
                score += 0.55
            }

            // Explicit "Book of X" intent strongly prefers the book overview entry (unless asking "who wrote")
            if (bookOfIntent != null && inlineRef == null && !normQuery.contains("who wrote") && !normQuery.contains("author")) {
                if (id == "BOOK_$bookOfIntent") {
                    score += 0.70
                } else if (item.entry.references.any { it.bookId == bookOfIntent }) {
                    score -= 0.25
                }
            }

            // Biography intent ("Who is X?" / "Who was X?" / "X evaru") strongly prefers character biography entries
            val isBioQuery = (normQuery.startsWith("who is ") || normQuery.startsWith("who was ") ||
                normQuery.endsWith(" evaru") || normQuery.endsWith(" ఎవరు")) &&
                !normQuery.contains("who wrote") && !normQuery.contains("author")
            if (isBioQuery) {
                val entryIsBio = item.normEn.startsWith("who is ") ||
                    item.normEn.startsWith("who was ") ||
                    id.startsWith("QA_CHAR_")
                if (entryIsBio) {
                    score += 0.25
                }
            }

            // Strict book/chapter/verse disambiguation when an inline reference is present
            if (inlineRef != null) {
                val primaryBook = item.entry.references.firstOrNull()?.bookId
                if (id.startsWith("CH_") && primaryBook != null && primaryBook != inlineRef.bookId) {
                    // Hard mismatch (e.g., "3 John 1" MUST NOT match "1 John 3")
                    return 0.0
                }
                if (id.startsWith("BOOK_") && primaryBook != inlineRef.bookId) {
                    return 0.0
                }
                if (inlineRef.verseStart != null) {
                    val exactVerseMatch = item.entry.references.any { r ->
                        r.bookId == inlineRef.bookId &&
                            r.chapter == inlineRef.chapter &&
                            inlineRef.verseStart in r.verseStart..(r.verseEnd ?: r.verseStart)
                    }
                    if (exactVerseMatch) {
                        score += if (id.startsWith("VRS_")) 0.70 else 0.55
                    } else if (id.startsWith("CH_")) {
                        score -= 0.50
                    }
                } else {
                    // Chapter-level query (e.g. "summary of Romans 8", "explain 1 Corinthians 1")
                    val exactChapterEntry = id.startsWith("CH_") && item.entry.references.any { r ->
                        r.bookId == inlineRef.bookId && r.chapter == inlineRef.chapter
                    }
                    val otherChapterSameBook = id.startsWith("CH_") && item.entry.references.any { r ->
                        r.bookId == inlineRef.bookId && r.chapter != inlineRef.chapter
                    }
                    when {
                        exactChapterEntry -> score += 0.75
                        otherChapterSameBook -> return 0.0
                        id.startsWith("BOOK_") && primaryBook == inlineRef.bookId -> score -= 0.30
                        id.startsWith("VRS_") -> score -= 0.25
                    }
                }
            }

            val allEntryTokens = item.questionEnTokens + item.questionTeTokens + item.aliasTokens + item.keywordSet
            val qTokens = item.questionEnTokens + item.questionTeTokens

            var matchedGroups = 0
            var kwHits = 0
            var qHits = 0
            for (group in queryGroups) {
                if (group.any { it in allEntryTokens }) matchedGroups++
                if (group.any { it in item.keywordSet }) kwHits++
                if (group.any { it in qTokens }) qHits++
            }
            if (matchedGroups == 0) return score

            val queryCoverage = matchedGroups.toDouble() / queryGroups.size.toDouble()

            score += queryCoverage * 0.45
            if (kwHits > 0) score += minOf(kwHits * 0.16, 0.36)
            if (qHits > 0) score += minOf(qHits * 0.10, 0.25)

            // Penalize weak single-token match inside a multi-word query so unrelated queries never false-match
            if (matchedGroups == 1 && queryGroups.size >= 3 && inlineRef == null) {
                score *= 0.45
            }

            return score.coerceIn(0.0, 0.98)
        }

        fun fromJson(json: String, gson: Gson = Gson()): OfflineBibleAnswerMatcher {
            val type = object : TypeToken<List<OfflineQaEntry>>() {}.type
            val list: List<OfflineQaEntry> = gson.fromJson(json, type) ?: emptyList()
            return OfflineBibleAnswerMatcher(list)
        }
    }
}

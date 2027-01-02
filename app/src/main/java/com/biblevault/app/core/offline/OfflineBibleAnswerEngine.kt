package com.biblevault.app.core.offline

import android.content.Context
import com.biblevault.app.data.local.dao.BibleDao
import com.biblevault.app.data.local.entity.VerseEntity
import com.biblevault.app.domain.model.BibleReference
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedOfflineAnswer(
    val reply: String,
    val references: List<BibleReference>,
    val source: String,
    val latencyMs: Long,
    val qaId: String? = null,
    val reviewStatus: String? = null
)

/**
 * Hilt singleton implementing the zero-cost hybrid offline-first router:
 * 1. Crisis safety response (multilingual EN / TE / Romanized TE)
 * 2. Multi-turn guard (never leaks generic or cached answers into personal follow-ups)
 * 3. Direct Scripture lookup (`OFFLINE_BIBLE`) from existing `biblevault_db`
 * 4. Personalized query guard (never shares generic/cached answers for personal questions)
 * 5. Exact O(log N) SQLite prepared Q&A / variation lookup (`BIBLE_STUDY_ANSWER`)
 * 6. High-confidence SQLite FTS4 candidate match (`BIBLE_STUDY_ANSWER`)
 * 7. Ambiguous close Bible matches (`CLARIFICATION` — never guesses wrong answer!)
 * 8. Safe reusable public answer cache (`CACHED_AI`, TTL 7 days, non-personalized only)
 * 9. Falls through (`null`) to eligible live Groq AI -> Related Scripture fallback on outage
 *
 * All database and asset work executes strictly on [Dispatchers.IO] with zero startup preload.
 */
@Singleton
class OfflineBibleAnswerEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bibleDao: BibleDao,
    private val qaStore: OfflineQaSqliteStore
) {
    /**
     * Resolves eligible queries locally before any network request, AI quota deduction, or ad.
     *
     * `approvedOnly` defaults to `true` in production so `UNREVIEWED_DRAFT` entries are NEVER
     * served as authoritative answers until promoted to `APPROVED` by human theological review.
     * Direct Scripture lookups, crisis helpline responses, and safe `CACHED_AI` hits remain active.
     *
     * Returns `null` only when the query needs live Groq AI (or offline Related Scripture fallback).
     */
    suspend fun tryResolveBeforeNetwork(
        query: String,
        preferredLanguage: String? = null,
        hasConversationHistory: Boolean = false,
        approvedOnly: Boolean = true,
        contextRef: String = "",
        selectedBookId: String? = null,
        selectedChapter: Int? = null,
        selectedVerse: Int? = null,
        selectedVerseText: String? = null
    ): ResolvedOfflineAnswer? = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext null

        val lang = OfflineBibleQueryNormalizer.detectLanguage(trimmed)
        val useTelugu = preferredLanguage.equals("te", ignoreCase = true) || lang == "te"
        val translationId = if (useTelugu) "TELUGU" else "KJV"

        // 1. Crisis safety check
        if (OfflineBibleQueryNormalizer.isCrisisQuery(trimmed)) {
            val reply = if (useTelugu) OfflineBibleAnswerMatcher.CRISIS_TE else OfflineBibleAnswerMatcher.CRISIS_EN
            return@withContext ResolvedOfflineAnswer(
                reply = reply,
                references = listOf(BibleReference("PSA", 34, 18)),
                source = AnswerSource.OFFLINE_BIBLE,
                latencyMs = System.currentTimeMillis() - start
            )
        }

        // Resolve any Bible reference from: typed query (short OR long verse-quote prompt) OR selected verse context
        val directRef = OfflineBibleReferenceParser.parseDirectReference(trimmed)
        val inlineRef = OfflineBibleReferenceParser.extractInlineReference(trimmed)
        val selectedRef = if (!selectedBookId.isNullOrBlank() && selectedChapter != null) {
            ParsedScriptureReference(selectedBookId, selectedChapter, selectedVerse, null)
        } else null
        val isReferencingSelected = selectedRef != null && Regex(
            """\b(this\s+verse|this\s+passage|above|cross[\s-]*references?|historical\s+background|context|explain\s+this)\b|ఈ\s*వచనం""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(trimmed)
        val effectiveRef = directRef ?: inlineRef ?: if (isReferencingSelected) selectedRef else null

        // 2. Multi-turn conversations bypass shared Q&A/cache ONLY for contextual follow-ups
        //    that are NOT anchored to a concrete Bible reference.
        val isFollowUpInHistory = hasConversationHistory && effectiveRef == null && isLikelyFollowUp(trimmed)
        if (isFollowUpInHistory) return@withContext null

        // 3. Personalized queries without a concrete Bible reference bypass shared Q&A/cache
        val isPersonalized = OfflineBibleQueryNormalizer.isPersonalizedQuery(trimmed)
        if (isPersonalized && effectiveRef == null) return@withContext null

        // 4. Exact O(log N) SQLite lookup on primary questions & variations
        val normQuery = OfflineBibleQueryNormalizer.normalizeExact(trimmed)
        if (!isPersonalized) {
            val exactMatch = qaStore.findExact(normQuery, approvedOnly = approvedOnly)
            if (exactMatch != null) {
                return@withContext formatQaMatch(exactMatch, useTelugu, start)
            }
        }

        // 5. Direct Scripture reference lookup (from existing biblevault_db — zero duplicated Scripture!)
        if (directRef != null) {
            return@withContext buildScriptureWithOptionalStudyNote(
                ref = directRef,
                translationId = translationId,
                useTelugu = useTelugu,
                approvedOnly = approvedOnly,
                fallbackVerseText = null,
                startMs = start
            )
        }

        // 6. Bounded SQLite FTS4 + reference-index candidate lookup (LIMIT 25 — tiny RAM footprint!)
        val expanded = OfflineBibleQueryNormalizer.expandTokens(trimmed)
        val matchedThemes = OfflineBibleThemes.matchThemes(trimmed, expanded)

        // 6a. Explicit topical verse requests (e.g. "ఓదార్పు నిచ్చే వాక్యములు", "verses about comfort")
        //     immediately return verified thematic Scripture directly from the local Bible DB.
        if (matchedThemes.isNotEmpty() && OfflineBibleThemes.isExplicitVerseRequest(trimmed) && effectiveRef == null && !isPersonalized) {
            buildThematicScriptureResponse(matchedThemes.first(), translationId, useTelugu, start)?.let {
                return@withContext it
            }
        }

        val candidatesMap = LinkedHashMap<String, OfflineQaEntry>()

        if (effectiveRef != null) {
            qaStore.findByReference(
                bookId = effectiveRef.bookId,
                chapter = effectiveRef.chapter,
                verseStart = effectiveRef.verseStart,
                approvedOnly = approvedOnly,
                limit = 8
            ).forEach { candidatesMap.putIfAbsent(it.id, it) }
        }

        if (!isPersonalized) {
            val ftsQuery = OfflineBibleQueryNormalizer.buildFtsMatchQuery(expanded)
            if (ftsQuery.isNotBlank()) {
                qaStore.searchCandidates(ftsQuery, limit = 25, approvedOnly = approvedOnly)
                    .forEach { candidatesMap.putIfAbsent(it.id, it) }
            }
        }

        // If anchored to a specific verse (e.g. "Please explain this verse: Psalms 43:2\n\"...\"" or "Explain this verse" with PSA 43:2 selected),
        // ALWAYS return the actual verse + surrounding context + matching prepared Q&A note (never an age-restriction dead end!).
        if (effectiveRef != null && (selectedRef != null || trimmed.length > 60 || Regex("""\b(explain|meaning|about|summary|context|cross|background|వివరించండి|అర్థం)\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed))) {
            // Prefer exact verse-level Q&A match (e.g. QA_JESUS_003 for JHN 3:16, QA_FAITH_005 for ROM 8:28) when present
            if (candidatesMap.isNotEmpty()) {
                val exactVerseQa = candidatesMap.values.firstOrNull { entry ->
                    effectiveRef.verseStart != null &&
                        !entry.id.startsWith("BOOK_") &&
                        !entry.id.startsWith("CH_") &&
                        entry.references.any { r ->
                            r.bookId == effectiveRef.bookId &&
                                r.chapter == effectiveRef.chapter &&
                                effectiveRef.verseStart in r.verseStart..(r.verseEnd ?: r.verseStart)
                        }
                }
                if (exactVerseQa != null) {
                    return@withContext formatQaMatch(exactVerseQa, useTelugu, start)
                }
            }
            return@withContext buildScriptureWithOptionalStudyNote(
                ref = effectiveRef,
                translationId = translationId,
                useTelugu = useTelugu,
                approvedOnly = approvedOnly,
                fallbackVerseText = if (selectedRef?.bookId == effectiveRef.bookId && selectedRef.chapter == effectiveRef.chapter) selectedVerseText else null,
                startMs = start
            )
        }

        if (candidatesMap.isNotEmpty() && !isPersonalized) {
            when (val route = OfflineBibleAnswerMatcher.scoreCandidates(trimmed, candidatesMap.values.toList(), approvedOnly)) {
                is OfflineRouteResult.QaMatch ->
                    return@withContext formatQaMatch(route.entry, useTelugu, start)

                is OfflineRouteResult.NeedsClarification -> {
                    // Prefer real thematic Scripture over an unnecessary clarification prompt
                    if (matchedThemes.isNotEmpty()) {
                        buildThematicScriptureResponse(matchedThemes.first(), translationId, useTelugu, start)?.let {
                            return@withContext it
                        }
                    }
                    // Also check if direct local Scripture search yields relevant verses
                    findRelatedScriptureFallback(trimmed, preferredLanguage, limit = 5)?.let {
                        return@withContext it
                    }
                    return@withContext ResolvedOfflineAnswer(
                        reply = if (useTelugu) route.messageTe else route.messageEn,
                        references = route.suggestions.flatMap { it.references }.take(3).map { it.toDomain() },
                        source = AnswerSource.CLARIFICATION,
                        latencyMs = System.currentTimeMillis() - start
                    )
                }

                else -> Unit
            }
        }

        // 6b. If no exact Q&A matched a topical query (e.g. "ఓదార్పు", "fear and anxiety"),
        //     serve verified thematic Scripture before falling through.
        if (matchedThemes.isNotEmpty() && effectiveRef == null && !isPersonalized) {
            buildThematicScriptureResponse(matchedThemes.first(), translationId, useTelugu, start)?.let {
                return@withContext it
            }
        }

        // 7. Safe reusable public answer cache (TTL 7 days, non-personalized, single-turn only)
        if (!hasConversationHistory && !isPersonalized && (contextRef.isBlank() || contextRef.length <= 40)) {
            val cacheKey = OfflineQaSqliteStore.buildPublicCacheKey(trimmed, lang, translationId, contextRef)
            val cached = qaStore.getCachedPublicAnswer(cacheKey)
            if (cached != null) {
                return@withContext ResolvedOfflineAnswer(
                    reply = cached.reply,
                    references = cached.references,
                    source = AnswerSource.CACHED_AI,
                    latencyMs = System.currentTimeMillis() - start
                )
            }
        }

        null
    }

    /**
     * Fetches the actual requested Scripture passage (plus brief surrounding context verses
     * for single-verse requests) directly from `biblevault_db`, attaching a matching prepared
     * study note ONLY when genuinely available (never fabricating explanations).
     */
    private suspend fun buildScriptureWithOptionalStudyNote(
        ref: ParsedScriptureReference,
        translationId: String,
        useTelugu: Boolean,
        approvedOnly: Boolean,
        fallbackVerseText: String?,
        startMs: Long
    ): ResolvedOfflineAnswer? {
        val verses: List<VerseEntity> = when {
            ref.verseStart != null && ref.verseEnd != null ->
                bibleDao.getVersesInRange(ref.bookId, ref.chapter, ref.verseStart, ref.verseEnd, translationId)
            ref.verseStart != null -> {
                val startV = (ref.verseStart - 1).coerceAtLeast(1)
                val endV = ref.verseStart + 1
                val around = bibleDao.getVersesInRange(ref.bookId, ref.chapter, startV, endV, translationId)
                if (around.isNotEmpty()) around else listOfNotNull(bibleDao.getVerse(ref.bookId, ref.chapter, ref.verseStart, translationId))
            }
            else ->
                bibleDao.getChapterVersesList(ref.bookId, ref.chapter, translationId).take(12)
        }

        val scriptureText = when {
            verses.isNotEmpty() -> verses.joinToString("\n") { v ->
                if (ref.verseStart != null && v.verseNumber == ref.verseStart && ref.verseEnd == null) {
                    "> **${v.verseNumber}.** ${v.text}"
                } else {
                    "**${v.verseNumber}.** ${v.text}"
                }
            }
            !fallbackVerseText.isNullOrBlank() && ref.verseStart != null -> "**${ref.verseStart}.** $fallbackVerseText"
            else -> return null
        }

        val header = if (ref.verseStart != null && ref.verseEnd != null) {
            "### ${ref.bookId} ${ref.chapter}:${ref.verseStart}–${ref.verseEnd} ($translationId)"
        } else if (ref.verseStart != null) {
            "### ${ref.bookId} ${ref.chapter}:${ref.verseStart} ($translationId)"
        } else {
            "### ${ref.bookId} ${ref.chapter} ($translationId)"
        }

        // Attach a prepared study note ONLY when its Scripture reference genuinely covers this verse.
        // Never attach generic BOOK_*, QA_BOOK_* (e.g. Four Gospels on Matthew 1:12), or unrelated notes.
        val relatedNotes = qaStore.findByReference(
            bookId = ref.bookId,
            chapter = ref.chapter,
            verseStart = ref.verseStart,
            approvedOnly = approvedOnly,
            limit = 5
        )
        val expectedChapterId = "CH_${ref.bookId}_${ref.chapter.toString().padStart(3, '0')}"
        val bestNote = relatedNotes.firstOrNull { entry ->
            !entry.id.startsWith("BOOK_") &&
                !entry.id.startsWith("QA_BOOK_") &&
                ref.verseStart != null &&
                entry.references.any { r ->
                    r.bookId == ref.bookId &&
                        r.chapter == ref.chapter &&
                        ref.verseStart in r.verseStart..(r.verseEnd ?: r.verseStart)
                }
        } ?: if (ref.verseStart == null) {
            relatedNotes.firstOrNull { it.id == expectedChapterId }
        } else {
            null
        }
        val noteSection = if (bestNote != null) {
            val body = if (useTelugu && bestNote.answerTe.isNotBlank()) bestNote.answerTe else bestNote.answerEn
            val label = if (useTelugu) "సంబంధిత బైబిల్ స్టడీ నోట్:" else "Related Study Note:"
            val draftNote = if (bestNote.reviewStatus != OfflineQaEntry.REVIEW_APPROVED) {
                if (useTelugu) "\n(సమీక్ష పెండింగ్‌లో ఉన్న స్టడీ నోట్ — దయచేసి బైబిల్ వచనాలతో సరిపోల్చుకోండి.)"
                else "\n(Unreviewed study draft — please verify with the referenced Scripture.)"
            } else ""
            "\n\n$label\n$body$draftNote"
        } else ""

        val domainRef = BibleReference(
            bookId = ref.bookId,
            chapter = ref.chapter,
            verseStart = ref.verseStart ?: verses.firstOrNull()?.verseNumber ?: 1,
            verseEnd = ref.verseEnd ?: if (ref.verseStart == null && verses.size > 1) verses.last().verseNumber else null
        )

        return ResolvedOfflineAnswer(
            reply = "$header\n\n$scriptureText$noteSection",
            references = listOf(domainRef),
            source = if (bestNote != null) AnswerSource.BIBLE_STUDY_ANSWER else AnswerSource.OFFLINE_BIBLE,
            latencyMs = System.currentTimeMillis() - startMs,
            qaId = bestNote?.id,
            reviewStatus = bestNote?.reviewStatus
        )
    }

    /**
     * Persists a live AI answer in the bounded local public cache ONLY if safe and non-personalized.
     */
    suspend fun cachePublicAnswerIfSafe(
        query: String,
        reply: String,
        references: List<BibleReference>,
        hasConversationHistory: Boolean,
        preferredLanguage: String? = null,
        contextRef: String = ""
    ) = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (hasConversationHistory || trimmed.length !in 5..300) return@withContext
        if (OfflineBibleQueryNormalizer.isPersonalizedQuery(trimmed)) return@withContext
        if (OfflineBibleQueryNormalizer.isCrisisQuery(trimmed)) return@withContext
        val lang = OfflineBibleQueryNormalizer.detectLanguage(trimmed)
        val useTelugu = preferredLanguage.equals("te", ignoreCase = true) || lang == "te"
        val translationId = if (useTelugu) "TELUGU" else "KJV"
        val cacheKey = OfflineQaSqliteStore.buildPublicCacheKey(trimmed, lang, translationId, contextRef)
        qaStore.putCachedPublicAnswer(
            cacheKey = cacheKey,
            normQuery = OfflineBibleQueryNormalizer.normalizeExact(trimmed),
            lang = lang,
            translation = translationId,
            reply = reply,
            references = references
        )
    }

    suspend fun getKnowledgeBaseStats(): OfflineKbStats = withContext(Dispatchers.IO) {
        qaStore.getStats()
    }

    private fun isLikelyFollowUp(query: String): Boolean {
        val lower = query.lowercase().trim()
        if (OfflineBibleReferenceParser.parseDirectReference(query) != null) return false
        if (OfflineBibleReferenceParser.extractInlineReference(query) != null) return false
        if (lower.startsWith("who is ") || lower.startsWith("who was ") || lower.startsWith("what is ") || lower.startsWith("explain ")) {
            if (!Regex("""\b(this|that|it|above|he|she|they)\b""").containsMatchIn(lower)) return false
        }
        val anaphora = Regex("""\b(this|that|it|more|again|above|same|else|further|previous|earlier|elaborate|simpler|shorter|he|she|they|them)\b""")
        if (anaphora.containsMatchIn(lower)) return true
        val words = lower.split(Regex("""\s+""")).filter { it.isNotBlank() }
        return words.size <= 2 && !lower.contains("?")
    }

    private fun formatQaMatch(entry: OfflineQaEntry, useTelugu: Boolean, startMs: Long): ResolvedOfflineAnswer {
        val explanation = if (useTelugu && entry.answerTe.isNotBlank()) entry.answerTe else entry.answerEn
        val draftNote = if (entry.reviewStatus != OfflineQaEntry.REVIEW_APPROVED) {
            if (useTelugu) "\n\n(సమీక్ష పెండింగ్‌లో ఉన్న స్టడీ నోట్ — దయచేసి బైబిల్ వచనాలతో సరిపోల్చుకోండి.)"
            else "\n\n(Unreviewed study draft — please verify with the referenced Scripture.)"
        } else ""
        return ResolvedOfflineAnswer(
            reply = explanation + draftNote,
            references = entry.references.map { it.toDomain() },
            source = AnswerSource.BIBLE_STUDY_ANSWER,
            latencyMs = System.currentTimeMillis() - startMs,
            qaId = entry.id,
            reviewStatus = entry.reviewStatus
        )
    }

    private suspend fun buildThematicScriptureResponse(
        theme: OfflineBibleThemes.BibleTheme,
        translationId: String,
        useTelugu: Boolean,
        startMs: Long
    ): ResolvedOfflineAnswer? {
        val blocks = mutableListOf<String>()
        val refs = mutableListOf<BibleReference>()

        for (item in theme.verses.take(6)) {
            val loaded = if (item.verseEnd != null) {
                bibleDao.getVersesInRange(item.bookId, item.chapter, item.verseStart, item.verseEnd, translationId)
            } else {
                listOfNotNull(bibleDao.getVerse(item.bookId, item.chapter, item.verseStart, translationId))
            }
            if (loaded.isEmpty()) continue
            val refLabel = if (item.verseEnd != null) {
                "${item.bookId} ${item.chapter}:${item.verseStart}–${item.verseEnd}"
            } else {
                "${item.bookId} ${item.chapter}:${item.verseStart}"
            }
            val verseBody = loaded.joinToString(" ") { v ->
                if (loaded.size > 1) "**${v.verseNumber}.** ${v.text}" else v.text
            }
            blocks.add("**$refLabel**\n> $verseBody")
            refs.add(BibleReference(item.bookId, item.chapter, item.verseStart, item.verseEnd))
        }

        if (blocks.isEmpty()) return null

        val heading = if (useTelugu) "### ${theme.titleTe}" else "### ${theme.titleEn}"
        val intro = if (useTelugu) {
            "మీ స్థానిక తెలుగు బైబిల్ నుండి సంబంధిత వాక్యములు:"
        } else {
            "Relevant Scripture passages from your offline Bible:"
        }
        return ResolvedOfflineAnswer(
            reply = "$heading\n\n$intro\n\n${blocks.joinToString("\n\n")}",
            references = refs,
            source = AnswerSource.RELATED_SCRIPTURE,
            latencyMs = System.currentTimeMillis() - startMs
        )
    }

    /**
     * Indexed offline Related Scripture fallback when live AI is unavailable, offline,
     * quota-exhausted, rate-limited, or when a query has low local Q&A confidence.
     */
    suspend fun findRelatedScriptureFallback(
        query: String,
        preferredLanguage: String? = null,
        limit: Int = 5
    ): ResolvedOfflineAnswer? = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val lang = OfflineBibleQueryNormalizer.detectLanguage(query)
        val useTelugu = preferredLanguage.equals("te", ignoreCase = true) || lang == "te"
        val translationId = if (useTelugu) "TELUGU" else "KJV"
        val expanded = OfflineBibleQueryNormalizer.expandTokens(query)

        // Prefer curated verified thematic passages when the query clearly names a Bible theme
        val matchedThemes = OfflineBibleThemes.matchThemes(query, expanded)
        if (matchedThemes.isNotEmpty()) {
            buildThematicScriptureResponse(matchedThemes.first(), translationId, useTelugu, start)?.let {
                return@withContext it
            }
        }

        val verses = searchIndexedVerses(expanded, query, translationId, limit)
        if (verses.isEmpty()) return@withContext null

        val header = if (useTelugu) {
            "### సంబంధిత బైబిల్ వాక్యములు"
        } else {
            "### Related Scripture Passages"
        }
        val body = verses.joinToString("\n\n") { v ->
            "**${v.bookId} ${v.chapterNumber}:${v.verseNumber}**\n> ${v.text}"
        }
        val refs = verses.map { v ->
            BibleReference(v.bookId, v.chapterNumber, v.verseNumber)
        }
        ResolvedOfflineAnswer(
            reply = "$header\n\n$body",
            references = refs,
            source = AnswerSource.RELATED_SCRIPTURE,
            latencyMs = System.currentTimeMillis() - start
        )
    }

    /**
     * Fast indexed Scripture search for the Bible Search screen (remains accessible to
     * under-18, unknown, and signed-out users with zero Ask AI exposure).
     */
    suspend fun searchVersesSmart(
        query: String,
        translationId: String,
        limit: Int = 40
    ): List<VerseEntity> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()

        val direct = OfflineBibleReferenceParser.parseDirectReference(trimmed)
        if (direct != null) {
            val found = when {
                direct.verseStart != null && direct.verseEnd != null ->
                    bibleDao.getVersesInRange(direct.bookId, direct.chapter, direct.verseStart, direct.verseEnd, translationId)
                direct.verseStart != null ->
                    listOfNotNull(bibleDao.getVerse(direct.bookId, direct.chapter, direct.verseStart, translationId))
                else ->
                    bibleDao.getChapterVersesList(direct.bookId, direct.chapter, translationId)
            }
            if (found.isNotEmpty()) return@withContext found
        }

        val expanded = OfflineBibleQueryNormalizer.expandTokens(trimmed)
        searchIndexedVerses(expanded, trimmed, translationId, limit)
    }

    private suspend fun searchIndexedVerses(
        expandedTokens: Set<String>,
        rawQuery: String,
        translationId: String,
        limit: Int
    ): List<VerseEntity> {
        val collected = LinkedHashMap<String, VerseEntity>()

        if (rawQuery.trim().length >= 3) {
            try {
                bibleDao.searchVersesLikeList(rawQuery.trim(), translationId, limit).forEach { v ->
                    collected.putIfAbsent(v.id, v)
                }
            } catch (_: Exception) {}
        }

        if (collected.size < limit) {
            val ftsQuery = OfflineBibleQueryNormalizer.buildFtsMatchQuery(expandedTokens)
            if (ftsQuery.isNotBlank()) {
                try {
                    bibleDao.searchVersesFts(ftsQuery, translationId, limit * 2).forEach { v ->
                        collected.putIfAbsent(v.id, v)
                    }
                } catch (_: Exception) {
                    val fallbackToken = expandedTokens.firstOrNull { it.length >= 3 }
                    if (fallbackToken != null) {
                        try {
                            bibleDao.searchVersesLikeList(fallbackToken, translationId, limit).forEach { v ->
                                collected.putIfAbsent(v.id, v)
                            }
                        } catch (_: Exception) {}
                    }
                }
            }
        }

        if (collected.isEmpty()) return emptyList()

        val normRaw = rawQuery.trim().lowercase()
        return collected.values
            .map { verse ->
                val textLower = verse.text.lowercase()
                var score = 0
                if (normRaw.length >= 3 && textLower.contains(normRaw)) score += 10
                for (tok in expandedTokens) {
                    if (tok.length >= 2 && textLower.contains(tok)) score += 2
                }
                verse to score
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }
}

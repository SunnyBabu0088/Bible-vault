package com.biblevault.app.core.stories

import com.biblevault.app.core.offline.OfflineBibleQueryNormalizer

/**
 * Pure-JVM deterministic Bible Story intent detector & multilingual retrieval router.
 *
 * Strictly separates ordinary Bible Q&A ("Who is David?") from Story requests
 * ("Tell me the complete story of David", "David story cheppu", "Noah story with four narrators").
 */
object StoryMatcher {

    private val STORY_INTENT_REGEX = Regex(
        """(\b(story|stories|drama|skit|script|sunday\s+school|narrator|narrators|moral\s+of|quiz\s+(?:questions?\s+)?(?:on|about|for)|prayer\s+based\s+on|short\s+story|complete\s+story|full\s+story|character\s+dialogues?|bedtime|for\s+children|create\s+chey|create\s+chesaru)\b|కథ|నాటకం|క్విజ్|నీతి\s+కథ|చెప్పు|\bkatha\b|\bcheppu\b|\bdrama\s+format\b)""",
        RegexOption.IGNORE_CASE
    )

    private val FOLLOW_UP_REGEX = Regex(
        """^(make\s+it\s+shorter|shorter|short\s+version|full\s+version|give\s+it\s+in\s+telugu|in\s+telugu|telugu\s+lo|english\s+lo|in\s+english|add\s+\w+\s+narrators?|\d+\s+narrators?|give\s+me\s+the\s+moral|what\s+is\s+the\s+moral|moral|give\s+me\s+(?:\w+\s+)?quiz(?:\s+questions?)?|quiz|convert\s+(?:this\s+)?(?:into\s+)?(?:a\s+)?drama(?:\s+script)?|drama\s+script|read\s+(?:this\s+)?(?:story\s+)?aloud|listen|give\s+me\s+(?:a\s+)?prayer|prayer)\s*[?.!]*$""",
        RegexOption.IGNORE_CASE
    )

    private val NUMBER_WORDS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "ఒక" to 1, "రెండు" to 2, "మూడు" to 3, "నాలుగు" to 4, "ఐదు" to 5
    )

    private val NARRATOR_COUNT_REGEX = Regex(
        """(\d{1,2}|one|two|three|four|five|six|seven|eight|nine|ten|ఒక|రెండు|మూడు|నాలుగు|ఐదు)\s*(?:narrators?|మంది\s*వ్యాఖ్యాతలు|వ్యాఖ్యాతలు)""",
        RegexOption.IGNORE_CASE
    )

    fun extractNarratorCount(query: String): Int? {
        val m = NARRATOR_COUNT_REGEX.find(query) ?: return null
        val raw = m.groupValues[1].lowercase()
        val parsed = raw.toIntOrNull() ?: NUMBER_WORDS[raw]
        return parsed?.coerceIn(1, 10)
    }

    fun detectFormat(query: String): StoryOutputFormat {
        val lower = query.lowercase()
        return when {
            lower.contains("drama") || lower.contains("script") || lower.contains("dialogue") || lower.contains("నాటకం") -> StoryOutputFormat.DRAMA
            lower.contains("quiz") || lower.contains("క్విజ్") -> StoryOutputFormat.QUIZ
            lower.contains("moral") || lower.contains("నీతి") -> StoryOutputFormat.MORAL
            lower.contains("prayer") || lower.contains("ప్రార్థన") -> StoryOutputFormat.PRAYER
            lower.contains("read") && lower.contains("aloud") || lower.contains("listen") -> StoryOutputFormat.LISTEN
            lower.contains("narrator") || lower.contains("వ్యాఖ్యాత") -> StoryOutputFormat.NARRATOR
            lower.contains("short") || lower.contains("shorter") -> StoryOutputFormat.SHORT
            else -> StoryOutputFormat.FULL
        }
    }

    fun detectLanguage(query: String, fallbackLang: String): String {
        val lower = query.lowercase()
        return when {
            lower.contains("in telugu") || lower.contains("telugu lo") || query.any { it in '\u0C00'..'\u0C7F' } -> "te"
            lower.contains("in english") || lower.contains("english lo") -> "en"
            else -> fallbackLang
        }
    }

    fun isStoryIntent(query: String, hasActiveStory: Boolean): Boolean {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return false
        if (hasActiveStory && FOLLOW_UP_REGEX.matches(trimmed)) return true
        // Explicit "Who is X?" stays normal Bible Q&A!
        if (Regex("""^\s*who\s+(is|was)\s+""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) && !trimmed.contains("story", ignoreCase = true)) {
            return false
        }
        return STORY_INTENT_REGEX.containsMatchIn(trimmed)
    }

    fun route(
        query: String,
        stories: List<StoryEntry>,
        activeStoryId: String? = null,
        preferredLanguage: String = "en"
    ): StoryRouteResult {
        val trimmed = query.trim()
        val hasActive = !activeStoryId.isNullOrBlank()
        if (!isStoryIntent(trimmed, hasActive)) {
            return StoryRouteResult.NotAStoryRequest
        }

        val lang = detectLanguage(trimmed, preferredLanguage)
        val format = detectFormat(trimmed)
        val narratorCount = extractNarratorCount(trimmed)

        // Contextual follow-up on the active Story (zero extra ad/quota!)
        if (hasActive && FOLLOW_UP_REGEX.matches(trimmed)) {
            val active = stories.firstOrNull { it.id == activeStoryId }
            if (active != null) {
                return StoryRouteResult.Matched(
                    story = active,
                    spec = StoryRequestSpec(language = lang, format = format, narratorCount = narratorCount, isFollowUp = true),
                    confidence = 1.0
                )
            }
        }

        val spec = StoryRequestSpec(language = lang, format = format, narratorCount = narratorCount, isFollowUp = false)
        if (stories.isEmpty()) {
            return StoryRouteResult.NoStoryFound(emptyList(), spec)
        }

        val normQ = OfflineBibleQueryNormalizer.normalizeExact(trimmed)
        val queryTokens = OfflineBibleQueryNormalizer.expandTokens(trimmed)
            .filterNot { it in STORY_GENERIC_WORDS }
            .toSet()

        if (queryTokens.isEmpty()) {
            return StoryRouteResult.ClarificationNeeded(stories.take(4), spec)
        }

        val scored = stories.mapNotNull { s ->
            val score = scoreStory(s, normQ, queryTokens)
            if (score > 0.0) s to score else null
        }.sortedByDescending { it.second }

        if (scored.isEmpty()) {
            return StoryRouteResult.NoStoryFound(stories.take(4), spec)
        }

        val (best, bestScore) = scored[0]
        val secondScore = if (scored.size > 1) scored[1].second else 0.0

        if (bestScore >= 0.72 || (bestScore >= 0.50 && (bestScore - secondScore) >= 0.14)) {
            return StoryRouteResult.Matched(best, spec, bestScore.coerceAtMost(0.99))
        }

        return StoryRouteResult.ClarificationNeeded(
            options = scored.take(3).map { it.first },
            spec = spec
        )
    }

    private fun scoreStory(story: StoryEntry, normQ: String, queryTokens: Set<String>): Double {
        var score = 0.0
        val allAliases = (story.aliasesEn + story.aliasesTe + story.aliasesRom + listOf(story.en.title, story.te.title))
            .map { OfflineBibleQueryNormalizer.normalizeExact(it) }
            .filter { it.isNotEmpty() }

        if (allAliases.any { it.length >= 5 && OfflineBibleQueryNormalizer.containsWholePhrase(normQ, it) }) {
            score += 0.65
        }

        val entryTokens = (
            OfflineBibleQueryNormalizer.expandTokens(story.en.title) +
                OfflineBibleQueryNormalizer.tokenize(story.te.title) +
                story.characters.flatMap { OfflineBibleQueryNormalizer.expandTokens(it) } +
                story.keywords.flatMap { OfflineBibleQueryNormalizer.expandTokens(it) } +
                story.aliasesRom.flatMap { OfflineBibleQueryNormalizer.expandTokens(it) } +
                OfflineBibleQueryNormalizer.expandTokens(story.bookNameEn)
            ).filterNot { it in STORY_GENERIC_WORDS }.toSet()

        val hits = queryTokens.intersect(entryTokens).size
        if (hits == 0 && score == 0.0) return 0.0
        val coverage = hits.toDouble() / queryTokens.size.coerceAtLeast(1).toDouble()
        score += coverage * 0.55 + minOf(hits * 0.12, 0.30)
        return score.coerceAtMost(0.99)
    }

    private val STORY_GENERIC_WORDS = setOf(
        "story", "stories", "drama", "script", "narrator", "narrators", "quiz", "questions",
        "moral", "prayer", "short", "full", "complete", "children", "sunday", "school",
        "telugu", "english", "format", "kavali", "lo", "cheppu", "give", "based", "character",
        "dialogues", "dialogue", "prepare", "కథ", "నాటకం", "క్విజ్", "నీతి"
    )
}

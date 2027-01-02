package com.biblevault.app.core.stories

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class StoryReadingMode(val label: String) {
    SIMPLE("Simple Story"),
    NARRATOR("Narrator Mode"),
    DRAMA("Drama Script"),
    LISTEN("Listen Mode"),
    QUIZ("Quiz Mode")
}

object StoryReviewStatus {
    const val UNREVIEWED_DRAFT = "UNREVIEWED_DRAFT"
    const val IN_REVIEW = "IN_REVIEW"
    const val APPROVED = "APPROVED"
}

data class StoryDialogue(
    val speaker: String = "",
    val line: String = "",
    val isDramatized: Boolean = true
)

data class StoryScene(
    val sceneNumber: Int = 1,
    val title: String = "",
    val stageDirection: String = "",
    val narration: String = "",
    val dialogues: List<StoryDialogue> = emptyList()
)

data class StoryQuizQuestion(
    val question: String = "",
    val options: List<String> = emptyList(),
    val correctIndex: Int = 0,
    val explanation: String = ""
)

data class StoryLanguageContent(
    val title: String = "",
    val intro: String = "",
    val narratorParagraphs: List<String> = emptyList(),
    val scenes: List<StoryScene> = emptyList(),
    val shortStory: String = "",
    val fullStory: String = "",
    val explanation: String = "",
    val moral: String = "",
    val lifeApplication: String = "",
    val memoryVerseRef: String = "",
    val memoryVerseText: String = "",
    val prayer: String = "",
    val quiz: List<StoryQuizQuestion> = emptyList()
)

data class StoryEntry(
    val id: String = "",
    val bookId: String = "",
    val bookNameEn: String = "",
    val bookNameTe: String = "",
    val testament: String = "OT",
    val chapter: Int = 1,
    val verseStart: Int = 1,
    val verseEnd: Int = 1,
    val referenceLabelEn: String = "",
    val referenceLabelTe: String = "",
    val category: String = "",
    val estimatedMinutes: Int = 3,
    val characters: List<String> = emptyList(),
    val relatedStoryIds: List<String> = emptyList(),
    val keywords: List<String> = emptyList(),
    val aliasesEn: List<String> = emptyList(),
    val aliasesTe: List<String> = emptyList(),
    val aliasesRom: List<String> = emptyList(),
    val reviewStatus: String = StoryReviewStatus.UNREVIEWED_DRAFT,
    val contentVersion: Int = 1,
    val en: StoryLanguageContent = StoryLanguageContent(),
    val te: StoryLanguageContent = StoryLanguageContent()
) {
    fun localized(language: String): StoryLanguageContent = if (language.equals("te", ignoreCase = true)) te else en
    fun referenceLabel(language: String): String = if (language.equals("te", ignoreCase = true)) referenceLabelTe else referenceLabelEn

    /**
     * Distributes existing narration paragraphs across `1..min(requested, paragraphs.size)` narrators
     * strictly in chronological order without inventing or repeating any text.
     */
    fun distributeNarrators(language: String, requestedCount: Int): List<Pair<Int, String>> {
        val paragraphs = localized(language).narratorParagraphs.filter { it.isNotBlank() }
        if (paragraphs.isEmpty()) return emptyList()
        val effectiveCount = requestedCount.coerceIn(1, paragraphs.size.coerceAtMost(10))
        return paragraphs.mapIndexed { idx, text ->
            val narratorNumber = (idx % effectiveCount) + 1
            narratorNumber to text
        }
    }

    fun maxSupportedNarrators(language: String): Int {
        return localized(language).narratorParagraphs.count { it.isNotBlank() }.coerceIn(1, 10)
    }
}

data class StoryBatchMeta(
    val path: String = "",
    val stories: Int = 0,
    val bytes: Long = 0
)

data class StoryManifest(
    val schemaVersion: Int = 1,
    val contentVersion: Int = 1,
    val totalStories: Int = 0,
    val otStories: Int = 0,
    val ntStories: Int = 0,
    val coveredBooks: Int = 0,
    val approvedCount: Int = 0,
    val unreviewedDraftCount: Int = 0,
    val batches: List<StoryBatchMeta> = emptyList()
)

data class StoryProgress(
    val storyId: String,
    val lastMode: String = StoryReadingMode.SIMPLE.name,
    val paragraphIndex: Int = 0,
    val lastReadAtMs: Long = 0L,
    val completed: Boolean = false
)

data class StoryQuotaStatus(
    val isPro: Boolean = false,
    val unlimited: Boolean = false,
    val dailyLimit: Int = 3,
    val used: Int = 0,
    val reserved: Int = 0,
    val remaining: Int = 3,
    val resetAtMillis: Long = nextUtcMidnightMs(),
    val unlockedStoryCount: Int = 0
) {
    fun displayLabel(): String = when {
        unlimited || isPro -> "Unlimited Bible Stories"
        remaining <= 0 -> "Daily story limit reached"
        else -> "$remaining of $dailyLimit story unlocks left today"
    }

    fun formattedResetTime(): String {
        val sdf = SimpleDateFormat("h:mm a", Locale.getDefault()).apply {
            timeZone = TimeZone.getDefault()
        }
        return sdf.format(Date(resetAtMillis))
    }

    companion object {
        fun nextUtcMidnightMs(nowMs: Long = System.currentTimeMillis()): Long {
            val dayMs = 86_400_000L
            return ((nowMs / dayMs) + 1L) * dayMs
        }

        fun defaultForTier(isPro: Boolean): StoryQuotaStatus = if (isPro) {
            StoryQuotaStatus(isPro = true, unlimited = true, dailyLimit = 0, remaining = 0)
        } else {
            StoryQuotaStatus(isPro = false, unlimited = false, dailyLimit = 3, remaining = 3)
        }
    }
}

enum class StoryOutputFormat {
    FULL, SHORT, NARRATOR, DRAMA, MORAL, PRAYER, QUIZ, LISTEN
}

data class StoryRequestSpec(
    val language: String = "en",
    val format: StoryOutputFormat = StoryOutputFormat.FULL,
    val narratorCount: Int? = null,
    val isFollowUp: Boolean = false
)

sealed interface StoryRouteResult {
    object NotAStoryRequest : StoryRouteResult

    data class Matched(
        val story: StoryEntry,
        val spec: StoryRequestSpec,
        val confidence: Double
    ) : StoryRouteResult

    data class ClarificationNeeded(
        val options: List<StoryEntry>,
        val spec: StoryRequestSpec
    ) : StoryRouteResult

    data class NoStoryFound(
        val suggestedStories: List<StoryEntry>,
        val spec: StoryRequestSpec
    ) : StoryRouteResult
}

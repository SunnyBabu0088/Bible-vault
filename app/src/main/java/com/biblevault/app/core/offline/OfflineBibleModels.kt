package com.biblevault.app.core.offline

import com.biblevault.app.domain.model.BibleReference

object AnswerSource {
    const val OFFLINE_BIBLE = "OFFLINE_BIBLE"
    const val BIBLE_STUDY_ANSWER = "BIBLE_STUDY_ANSWER"
    const val BIBLE_STORY = "BIBLE_STORY"
    const val RELATED_SCRIPTURE = "RELATED_SCRIPTURE"
    const val CACHED_AI = "CACHED_AI"
    const val CLARIFICATION = "CLARIFICATION"
    const val AI_GENERATED = "AI_GENERATED"

    fun displayLabel(source: String?): String = when (source) {
        OFFLINE_BIBLE -> "Scripture"
        BIBLE_STUDY_ANSWER -> "Bible Study Answer"
        BIBLE_STORY -> "Bible Story"
        RELATED_SCRIPTURE -> "Scripture"
        CACHED_AI -> "AI Generated"
        CLARIFICATION -> "Clarification"
        else -> "AI Generated"
    }
}

data class OfflineQaReference(
    val bookId: String,
    val chapter: Int,
    val verseStart: Int,
    val verseEnd: Int? = null
) {
    fun toDomain(): BibleReference = BibleReference(
        bookId = bookId,
        chapter = chapter,
        verseStart = verseStart,
        verseEnd = verseEnd
    )
}

data class OfflineQaEntry(
    val id: String,
    val topic: String,
    val questionEn: String,
    val questionTe: String,
    val romanizedAliases: List<String> = emptyList(),
    val answerEn: String,
    val answerTe: String,
    val references: List<OfflineQaReference> = emptyList(),
    val keywords: List<String> = emptyList(),
    val reviewStatus: String = REVIEW_UNREVIEWED_DRAFT,
    val variations: List<String> = emptyList()
) {
    companion object {
        const val REVIEW_APPROVED = "APPROVED"
        const val REVIEW_UNREVIEWED_DRAFT = "UNREVIEWED_DRAFT"
    }
}

data class OfflineQaBatchMeta(
    val path: String,
    val entries: Int = 0,
    val bytes: Long = 0,
    val reviewStatus: String = OfflineQaEntry.REVIEW_UNREVIEWED_DRAFT
)

data class OfflineQaManifest(
    val schemaVersion: Int = 1,
    val kbVersion: Int = 1,
    val totalEntries: Int = 0,
    val totalUniqueVariations: Int = 0,
    val totalScriptureRefsValidated: Int = 0,
    val coveredBooks: Int = 0,
    val approvedCount: Int = 0,
    val unreviewedDraftCount: Int = 0,
    val batches: List<OfflineQaBatchMeta> = emptyList()
)

data class ParsedScriptureReference(
    val bookId: String,
    val chapter: Int,
    val verseStart: Int? = null,
    val verseEnd: Int? = null
)

sealed interface OfflineRouteResult {
    data class QaMatch(
        val entry: OfflineQaEntry,
        val confidence: Double,
        val exactMatch: Boolean,
        val detectedLanguage: String
    ) : OfflineRouteResult

    data class DirectScripture(
        val reference: ParsedScriptureReference,
        val detectedLanguage: String
    ) : OfflineRouteResult

    data class CrisisResponse(
        val reply: String,
        val detectedLanguage: String
    ) : OfflineRouteResult

    data class NeedsClarification(
        val suggestions: List<OfflineQaEntry>,
        val messageEn: String,
        val messageTe: String,
        val detectedLanguage: String
    ) : OfflineRouteResult

    data class NeedsLiveAi(
        val reason: String,
        val detectedLanguage: String,
        val ftsKeywords: List<String>
    ) : OfflineRouteResult
}

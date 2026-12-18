package com.biblevault.app.feature.bible.voice

/**
 * State representing active Text-to-Speech continuous voice reading for Bible verses.
 */
data class VoiceReadingState(
    val isSpeaking: Boolean = false,
    val isPaused: Boolean = false,
    val currentVerseNumber: Int? = null,
    val currentBookId: String? = null,
    val currentChapterNumber: Int? = null,
    val bookDisplayName: String? = null,
    val currentVerseText: String? = null,
    val language: String = "en", // "en" for English, "te" for Telugu
    val translationId: String = "KJV",
    val totalVersesInChapter: Int = 1,
    val hasPreviousVerse: Boolean = false,
    val hasNextVerse: Boolean = false,
    val isLanguageMissing: Boolean = false,
    val errorMessage: String? = null
) {
    val isActive: Boolean
        get() = isSpeaking || isPaused

    val progress: Float
        get() = if (totalVersesInChapter > 0 && currentVerseNumber != null) {
            (currentVerseNumber.toFloat() / totalVersesInChapter.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

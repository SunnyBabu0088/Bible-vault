package com.biblevault.app.domain.model

/**
 * Encapsulates the verse, localized metadata, and pre-populated prompt
 * when navigating to the Ask AI feature from the Bible reader or actions sheet.
 */
data class AskVerseContext(
    val verse: Verse,
    val bookDisplayName: String,
    val language: String, // "te" or "en"
    val prompt: String
)

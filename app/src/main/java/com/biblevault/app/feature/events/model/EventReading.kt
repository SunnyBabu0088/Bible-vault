package com.biblevault.app.feature.events.model

/**
 * Represents a curated scripture reading for a seasonal event.
 */
data class EventReading(
    val title: String,
    val teluguTitle: String,
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int = 1,
    val referenceText: String,
    val keyVerseSnippet: String,
    val teluguKeyVerseSnippet: String,
    val description: String,
    val teluguDescription: String
)

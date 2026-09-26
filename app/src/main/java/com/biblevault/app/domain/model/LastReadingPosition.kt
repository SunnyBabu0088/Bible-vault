package com.biblevault.app.domain.model

data class LastReadingPosition(
    val bookId: String,
    val bookName: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val readingMode: String = "BILINGUAL",
    val scrollOffset: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

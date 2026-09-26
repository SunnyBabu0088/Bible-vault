package com.biblevault.app.domain.model

data class Highlight(
    val id: Long = 0,
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val timestamp: Long = System.currentTimeMillis()
)

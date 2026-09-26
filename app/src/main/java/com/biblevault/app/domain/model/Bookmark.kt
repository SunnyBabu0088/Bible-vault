package com.biblevault.app.domain.model

data class Bookmark(
    val id: Long = 0,
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val translationId: String,
    val createdAt: Long = System.currentTimeMillis()
)

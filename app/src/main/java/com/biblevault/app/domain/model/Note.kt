package com.biblevault.app.domain.model

data class Note(
    val id: Long = 0,
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val translationId: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

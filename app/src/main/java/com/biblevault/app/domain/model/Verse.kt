package com.biblevault.app.domain.model

data class Verse(
    val id: String,
    val bookId: String,
    val chapterId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val text: String,
    val translationId: String
)

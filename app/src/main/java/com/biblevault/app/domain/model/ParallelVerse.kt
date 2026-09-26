package com.biblevault.app.domain.model

data class ParallelVerse(
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val teluguText: String?,
    val englishText: String?
)

package com.biblevault.app.domain.model

data class Book(
    val id: String,
    val englishName: String,
    val teluguName: String,
    val testament: String,
    val order: Int,
    val chapterCount: Int
)

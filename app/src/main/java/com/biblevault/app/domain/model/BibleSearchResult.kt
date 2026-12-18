package com.biblevault.app.domain.model

data class BibleSearchResult(
    val verse: Verse,
    val bookName: String,
    val referenceText: String,
    val testament: String,
    val translationId: String
)

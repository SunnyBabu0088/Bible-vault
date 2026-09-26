package com.biblevault.app.domain.model

data class BibleTranslation(
    val id: String,
    val name: String,
    val language: String,
    val abbreviation: String,
    val license: String
)

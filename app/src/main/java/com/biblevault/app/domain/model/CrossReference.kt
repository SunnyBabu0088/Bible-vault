package com.biblevault.app.domain.model

data class CrossReference(
    val id: Int,
    val sourceVerseId: String,
    val targetVerseId: String,
    val type: String
)

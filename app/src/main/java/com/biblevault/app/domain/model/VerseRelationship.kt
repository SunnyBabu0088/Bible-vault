package com.biblevault.app.domain.model

data class VerseRelationship(
    val id: Int,
    val verseId: String,
    val relatedEntityId: String,
    val entityType: String,
    val confidence: String
)

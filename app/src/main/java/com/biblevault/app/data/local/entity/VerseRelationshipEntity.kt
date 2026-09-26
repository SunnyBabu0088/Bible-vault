package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "verse_relationships")
data class VerseRelationshipEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val verseId: String,
    val relatedEntityId: String,
    val entityType: String,
    val confidence: String
)

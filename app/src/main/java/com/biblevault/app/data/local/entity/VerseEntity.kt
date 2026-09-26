package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "verses", primaryKeys = ["id", "translationId"])
data class VerseEntity(
    val id: String,
    val translationId: String,
    val bookId: String,
    val chapterId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val text: String
)

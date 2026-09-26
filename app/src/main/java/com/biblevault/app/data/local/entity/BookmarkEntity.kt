package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Index

@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["bookId", "chapterNumber", "verseNumber", "translationId"], unique = true)]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val translationId: String,
    val createdAt: Long = System.currentTimeMillis()
)

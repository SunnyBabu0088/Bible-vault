package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val englishName: String,
    val teluguName: String,
    val testament: String,
    val bookOrder: Int,
    val chapterCount: Int
)

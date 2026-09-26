package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "translations")
data class BibleTranslationEntity(
    @PrimaryKey val id: String,
    val name: String,
    val language: String,
    val abbreviation: String,
    val license: String
)

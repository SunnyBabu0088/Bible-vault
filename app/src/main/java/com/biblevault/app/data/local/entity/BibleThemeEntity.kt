package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "themes")
data class BibleThemeEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String
)

package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "cross_references")
data class CrossReferenceEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val sourceVerseId: String,
    val targetVerseId: String,
    val type: String
)

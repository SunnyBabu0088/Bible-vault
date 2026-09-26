package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "places")
data class BiblePlaceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String
)

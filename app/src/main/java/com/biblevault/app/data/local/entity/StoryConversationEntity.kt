package com.biblevault.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Account-scoped Bible Stories chat session stored separately from Ask AI (`ai_conversations`).
 */
@Entity(
    tableName = "story_conversations",
    indices = [Index(value = ["ownerUid"])]
)
data class StoryConversationEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(defaultValue = "")
    val ownerUid: String = "",
    val title: String,
    val language: String = "en",
    val narratorCount: Int = 2,
    val activeStoryId: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

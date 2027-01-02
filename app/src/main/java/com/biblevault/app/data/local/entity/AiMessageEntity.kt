package com.biblevault.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "ai_messages")
data class AiMessageEntity(
    @PrimaryKey
    val id: String,
    val conversationId: String,
    val role: String, // "user", "assistant"
    val content: String,
    val referencesJson: String, // Storing as JSON string for simplicity
    val createdAt: Long,
    @ColumnInfo(defaultValue = "AI_GENERATED")
    val source: String = "AI_GENERATED"
)

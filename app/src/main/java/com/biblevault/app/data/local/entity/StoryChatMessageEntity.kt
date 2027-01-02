package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Individual message inside a Bible Stories chat session.
 * Persists Story ID, illustration asset reference, format, language, narrator count,
 * and unlock flag so reopening history never requires another rewarded ad.
 */
@Entity(
    tableName = "story_chat_messages",
    indices = [Index(value = ["conversationId"])]
)
data class StoryChatMessageEntity(
    @PrimaryKey
    val id: String,
    val conversationId: String,
    val role: String,
    val text: String,
    val storyId: String? = null,
    val illustrationAsset: String? = null,
    val format: String = "FULL",
    val language: String = "en",
    val narratorCount: Int? = null,
    val isUnlocked: Boolean = false,
    val sourceLabel: String = "Bible Story",
    val clarificationIdsJson: String = "[]",
    val createdAt: Long
)

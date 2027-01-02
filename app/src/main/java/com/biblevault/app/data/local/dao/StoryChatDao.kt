package com.biblevault.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.biblevault.app.data.local.entity.StoryChatMessageEntity
import com.biblevault.app.data.local.entity.StoryConversationEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StoryChatDao {
    @Query("SELECT * FROM story_conversations WHERE ownerUid = :ownerUid ORDER BY updatedAt DESC")
    fun getConversationsForUser(ownerUid: String): Flow<List<StoryConversationEntity>>

    @Query("SELECT * FROM story_conversations WHERE id = :id AND ownerUid = :ownerUid LIMIT 1")
    suspend fun getConversationByIdForUser(id: String, ownerUid: String): StoryConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: StoryConversationEntity)

    @Query("UPDATE story_conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id AND ownerUid = :ownerUid")
    suspend fun renameConversation(id: String, ownerUid: String, title: String, updatedAt: Long)

    @Query(
        "UPDATE story_conversations SET language = :language, narratorCount = :narratorCount, " +
            "activeStoryId = :activeStoryId, updatedAt = :updatedAt " +
            "WHERE id = :id AND ownerUid = :ownerUid"
    )
    suspend fun updateConversationMeta(
        id: String,
        ownerUid: String,
        language: String,
        narratorCount: Int,
        activeStoryId: String?,
        updatedAt: Long
    )

    @Query("DELETE FROM story_conversations WHERE id = :id AND ownerUid = :ownerUid")
    suspend fun deleteConversationForUser(id: String, ownerUid: String)

    @Query(
        "SELECT m.* FROM story_chat_messages m " +
            "INNER JOIN story_conversations c ON m.conversationId = c.id " +
            "WHERE m.conversationId = :conversationId AND c.ownerUid = :ownerUid " +
            "ORDER BY m.createdAt ASC"
    )
    suspend fun getMessagesForConversationForUser(
        conversationId: String,
        ownerUid: String
    ): List<StoryChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: StoryChatMessageEntity)

    @Query(
        "UPDATE story_chat_messages SET isUnlocked = 1 " +
            "WHERE storyId = :storyId AND conversationId IN " +
            "(SELECT id FROM story_conversations WHERE ownerUid = :ownerUid)"
    )
    suspend fun markStoryUnlockedForUser(ownerUid: String, storyId: String)

    @Query(
        "DELETE FROM story_chat_messages WHERE conversationId = :conversationId " +
            "AND EXISTS (SELECT 1 FROM story_conversations c WHERE c.id = :conversationId AND c.ownerUid = :ownerUid)"
    )
    suspend fun deleteMessagesForConversationForUser(conversationId: String, ownerUid: String)

    @Query(
        "DELETE FROM story_chat_messages WHERE conversationId IN " +
            "(SELECT id FROM story_conversations WHERE ownerUid = :ownerUid)"
    )
    suspend fun deleteMessagesForUser(ownerUid: String)

    @Query("DELETE FROM story_conversations WHERE ownerUid = :ownerUid")
    suspend fun deleteConversationsForUser(ownerUid: String)
}

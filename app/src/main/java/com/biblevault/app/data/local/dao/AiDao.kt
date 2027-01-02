package com.biblevault.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.biblevault.app.data.local.entity.AiConversationEntity
import com.biblevault.app.data.local.entity.AiMessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AiDao {
    @Query("SELECT * FROM ai_conversations ORDER BY updatedAt DESC")
    fun getAllConversations(): Flow<List<AiConversationEntity>>

    @Query("SELECT * FROM ai_conversations WHERE ownerUid = :ownerUid ORDER BY updatedAt DESC")
    fun getConversationsForUser(ownerUid: String): Flow<List<AiConversationEntity>>

    @Query("SELECT * FROM ai_conversations WHERE id = :id AND ownerUid = :ownerUid LIMIT 1")
    suspend fun getConversationByIdForUser(id: String, ownerUid: String): AiConversationEntity?

    @Query("UPDATE ai_conversations SET updatedAt = :updatedAt WHERE id = :id AND ownerUid = :ownerUid")
    suspend fun updateConversationUpdatedAt(id: String, ownerUid: String, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: AiConversationEntity)

    @Query("DELETE FROM ai_conversations WHERE id = :id")
    suspend fun deleteConversation(id: String)

    @Query("DELETE FROM ai_conversations WHERE id = :id AND ownerUid = :ownerUid")
    suspend fun deleteConversationForUser(id: String, ownerUid: String)

    @Query("DELETE FROM ai_conversations WHERE ownerUid = :ownerUid")
    suspend fun deleteConversationsForUser(ownerUid: String)

    @Query("SELECT * FROM ai_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun getMessagesForConversation(conversationId: String): Flow<List<AiMessageEntity>>

    @Query(
        "SELECT m.* FROM ai_messages m " +
            "INNER JOIN ai_conversations c ON m.conversationId = c.id " +
            "WHERE m.conversationId = :conversationId AND c.ownerUid = :ownerUid " +
            "ORDER BY m.createdAt ASC"
    )
    fun getMessagesForConversationForUser(
        conversationId: String,
        ownerUid: String
    ): Flow<List<AiMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: AiMessageEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageIgnore(message: AiMessageEntity): Long
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<AiMessageEntity>)

    @Query("SELECT * FROM ai_messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: String): AiMessageEntity?

    @Query("SELECT * FROM ai_messages WHERE conversationId = :conversationId AND role = 'user' ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLastUserMessage(conversationId: String): AiMessageEntity?

    @Query(
        "SELECT m.* FROM ai_messages m " +
            "INNER JOIN ai_conversations c ON m.conversationId = c.id " +
            "WHERE m.conversationId = :conversationId AND c.ownerUid = :ownerUid AND m.role = 'user' " +
            "ORDER BY m.createdAt DESC LIMIT 1"
    )
    suspend fun getLastUserMessageForUser(conversationId: String, ownerUid: String): AiMessageEntity?

    @Query("SELECT * FROM ai_messages WHERE conversationId = :conversationId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentMessages(conversationId: String, limit: Int = 10): List<AiMessageEntity>

    @Query(
        "SELECT m.* FROM ai_messages m " +
            "INNER JOIN ai_conversations c ON m.conversationId = c.id " +
            "WHERE m.conversationId = :conversationId AND c.ownerUid = :ownerUid " +
            "ORDER BY m.createdAt DESC LIMIT :limit"
    )
    suspend fun getRecentMessagesForUser(
        conversationId: String,
        ownerUid: String,
        limit: Int = 10
    ): List<AiMessageEntity>

    @Query("DELETE FROM ai_messages WHERE conversationId = :conversationId")
    suspend fun deleteMessagesForConversation(conversationId: String)

    @Query(
        "DELETE FROM ai_messages WHERE conversationId = :conversationId " +
            "AND EXISTS (SELECT 1 FROM ai_conversations c WHERE c.id = :conversationId AND c.ownerUid = :ownerUid)"
    )
    suspend fun deleteMessagesForConversationForUser(conversationId: String, ownerUid: String)

    @Query(
        "DELETE FROM ai_messages WHERE conversationId IN " +
            "(SELECT id FROM ai_conversations WHERE ownerUid = :ownerUid)"
    )
    suspend fun deleteMessagesForUser(ownerUid: String)

    @Query("DELETE FROM ai_messages")
    suspend fun deleteAllMessages()

    @Query("DELETE FROM ai_conversations")
    suspend fun deleteAllConversations()
}

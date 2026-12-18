package com.biblevault.app.domain.repository

import com.biblevault.app.domain.model.AiConversation
import com.biblevault.app.domain.model.AiMessage
import kotlinx.coroutines.flow.Flow

interface AiRepository {
    fun getConversations(): Flow<List<AiConversation>>
    fun getMessages(conversationId: String): Flow<List<AiMessage>>
    suspend fun createConversation(title: String): AiConversation
    suspend fun deleteConversation(conversationId: String)
    suspend fun sendMessage(
        conversationId: String,
        content: String,
        clientMessageId: String? = null,
        contextBookId: String? = null,
        contextChapter: Int? = null,
        contextVerse: Int? = null,
        contextTranslation: String? = null,
        contextVerseText: String? = null,
        language: String? = null
    ): Flow<AiMessage>
    suspend fun retryMessage(conversationId: String): Flow<AiMessage>
}

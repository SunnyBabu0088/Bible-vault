package com.biblevault.app.domain.repository

import com.biblevault.app.domain.model.AiConversation
import com.biblevault.app.domain.model.AiMessage
import com.biblevault.app.feature.ask.DailyQuotaStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class RewardIntent(
    val rewardNonce: String,
    val userId: String,
    val clientMessageId: String,
    val expiresAtMillis: Long
)

data class RewardVerificationStatus(
    val found: Boolean,
    val status: String,
    val verified: Boolean
)

interface AiRepository {
    val dailyQuota: StateFlow<DailyQuotaStatus?>
    fun getConversations(): Flow<List<AiConversation>>
    fun getMessages(conversationId: String): Flow<List<AiMessage>>
    suspend fun createConversation(title: String): AiConversation
    suspend fun deleteConversation(conversationId: String)
    suspend fun fetchDailyQuota(): DailyQuotaStatus?
    suspend fun createRewardIntent(clientMessageId: String, message: String): RewardIntent
    suspend fun getRewardVerificationStatus(rewardNonce: String): RewardVerificationStatus
    suspend fun sendMessage(
        conversationId: String,
        content: String,
        clientMessageId: String? = null,
        contextBookId: String? = null,
        contextChapter: Int? = null,
        contextVerse: Int? = null,
        contextTranslation: String? = null,
        contextVerseText: String? = null,
        language: String? = null,
        rewardNonce: String? = null
    ): Flow<AiMessage>
    suspend fun retryMessage(conversationId: String, rewardNonce: String? = null): Flow<AiMessage>
    suspend fun submitAiReport(
        messageId: String,
        reason: String,
        details: String,
        query: String,
        responseSnippet: String
    ): Result<String>

    suspend fun saveOfflineExchange(
        conversationId: String,
        userPrompt: String,
        assistantReply: String,
        references: List<com.biblevault.app.domain.model.BibleReference>,
        source: String
    ): AiMessage? = null
}

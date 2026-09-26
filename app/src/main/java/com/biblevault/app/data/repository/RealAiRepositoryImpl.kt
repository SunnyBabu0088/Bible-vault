package com.biblevault.app.data.repository

import com.biblevault.app.BuildConfig
import com.biblevault.app.core.network.ApiConfiguration
import com.biblevault.app.core.network.NetworkHelper
import com.biblevault.app.data.local.dao.AiDao
import com.biblevault.app.data.local.entity.AiConversationEntity
import com.biblevault.app.data.local.entity.AiMessageEntity
import com.biblevault.app.data.remote.AiApiService
import com.biblevault.app.data.remote.AiChatRequestDto
import com.biblevault.app.data.remote.AiHistoryItemDto
import com.biblevault.app.data.remote.BibleContextDto
import com.biblevault.app.domain.model.AiAppCheckException
import com.biblevault.app.domain.model.AiAuthenticationException
import com.biblevault.app.domain.model.AiBackendDnsException
import com.biblevault.app.domain.model.AiBackendNotConfiguredException
import com.biblevault.app.domain.model.AiBackendUnreachableException
import com.biblevault.app.domain.model.AiConfigurationException
import com.biblevault.app.domain.model.AiConversation
import com.biblevault.app.domain.model.AiMessage
import com.biblevault.app.domain.model.AiModelException
import com.biblevault.app.domain.model.AiOfflineException
import com.biblevault.app.domain.model.AiPermissionException
import com.biblevault.app.domain.model.AiProviderException
import com.biblevault.app.domain.model.AiRateLimitException
import com.biblevault.app.domain.model.AiResponseException
import com.biblevault.app.domain.model.AiSafetyBlockedException
import com.biblevault.app.domain.model.AiServerException
import com.biblevault.app.domain.model.AiTimeoutException
import com.biblevault.app.domain.model.BibleReference
import com.biblevault.app.domain.repository.AiRepository
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RealAiRepositoryImpl @Inject constructor(
    private val aiApiService: AiApiService,
    private val aiDao: AiDao,
    private val networkHelper: NetworkHelper,
    private val apiConfiguration: ApiConfiguration,
    private val gson: Gson
) : AiRepository {

    override fun getConversations(): Flow<List<AiConversation>> {
        return aiDao.getAllConversations().map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override fun getMessages(conversationId: String): Flow<List<AiMessage>> {
        return aiDao.getMessagesForConversation(conversationId).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override suspend fun createConversation(title: String): AiConversation {
        val conv = AiConversationEntity(
            id = UUID.randomUUID().toString(),
            title = title,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        aiDao.insertConversation(conv)
        return conv.toDomain()
    }

    override suspend fun deleteConversation(conversationId: String) {
        aiDao.deleteMessagesForConversation(conversationId)
        aiDao.deleteConversation(conversationId)
    }

    override suspend fun sendMessage(
        conversationId: String,
        content: String,
        clientMessageId: String?,
        contextBookId: String?,
        contextChapter: Int?,
        contextVerse: Int?,
        contextTranslation: String?,
        contextVerseText: String?
    ): Flow<AiMessage> = flow {
        // 1. Save user message locally first for conversation history
        val msgId = clientMessageId ?: UUID.randomUUID().toString()
        val existingMsg = aiDao.getLastUserMessage(conversationId)
        if (existingMsg?.content != content) {
            val userMsg = AiMessageEntity(
                id = msgId,
                conversationId = conversationId,
                role = "user",
                content = content,
                referencesJson = "[]",
                createdAt = System.currentTimeMillis()
            )
            aiDao.insertMessage(userMsg)
        }

        // 2. Genuine device offline check
        if (!networkHelper.isOnline()) {
            throw AiOfflineException("Check your internet connection and try again.")
        }

        // 3. Fetch recent conversation history
        val recentEntities = aiDao.getRecentMessages(conversationId, limit = 8).reversed()
        val historyList = recentEntities.map { entity ->
            AiHistoryItemDto(
                role = entity.role,
                content = entity.content
            )
        }

        val bibleContext = if (contextBookId != null) {
            BibleContextDto(
                bookId = contextBookId,
                chapterNumber = contextChapter,
                verseNumber = contextVerse,
                translation = contextTranslation,
                verseText = contextVerseText
            )
        } else null

        val request = AiChatRequestDto(
            conversationId = conversationId,
            message = content,
            bibleContext = bibleContext,
            history = historyList
        )

        // 4. Send request to backend
        executeAiRequestAndSave(conversationId, request).collect {
            emit(it)
        }
    }

    override suspend fun retryMessage(conversationId: String): Flow<AiMessage> = flow {
        // Find the last user message for this conversation
        val lastUserMsg = aiDao.getLastUserMessage(conversationId)
            ?: throw AiResponseException("No previous message to retry.")

        // Genuine device offline check
        if (!networkHelper.isOnline()) {
            throw AiOfflineException("Check your internet connection and try again.")
        }

        val recentEntities = aiDao.getRecentMessages(conversationId, limit = 8).reversed()
        val historyList = recentEntities.map { entity ->
            AiHistoryItemDto(
                role = entity.role,
                content = entity.content
            )
        }

        val request = AiChatRequestDto(
            conversationId = conversationId,
            message = lastUserMsg.content,
            bibleContext = null,
            history = historyList
        )

        // Do NOT create another user message row on retry!
        executeAiRequestAndSave(conversationId, request).collect {
            emit(it)
        }
    }

    private suspend fun executeAiRequestAndSave(
        conversationId: String,
        request: AiChatRequestDto
    ): Flow<AiMessage> = flow {
        val startTime = System.currentTimeMillis()

        // Verify configuration safety
        if (!apiConfiguration.isConfigured) {
            if (BuildConfig.DEBUG) {
                android.util.Log.e("BibleVaultNetDiag", "Backend URL is not configured or fails security validation.")
            }
            throw AiBackendNotConfiguredException()
        }

        if (BuildConfig.DEBUG) {
            val host = apiConfiguration.host
            val dnsResolved = try { java.net.InetAddress.getByName(host) != null } catch (_: Exception) { false }
            android.util.Log.d("BibleVaultNetDiag", "Backend URL configured: true, host: $host")
            android.util.Log.d("BibleVaultNetDiag", "Backend DNS resolved: $dnsResolved")
        }

        val response = try {
            aiApiService.sendMessage(request)
        } catch (e: ConnectException) {
            val latency = System.currentTimeMillis() - startTime
            if (BuildConfig.DEBUG) {
                android.util.Log.w("BibleVaultNetDiag", "Backend reachable: false, Response latency: ${latency}ms")
            }
            throw AiBackendUnreachableException(
                "BibleVault AI is temporarily unavailable. Please try again.",
                cause = e
            )
        } catch (e: SocketTimeoutException) {
            val latency = System.currentTimeMillis() - startTime
            if (e.message?.contains("failed to connect", ignoreCase = true) == true) {
                if (BuildConfig.DEBUG) {
                    android.util.Log.w("BibleVaultNetDiag", "Backend reachable: false, Response latency: ${latency}ms")
                }
                throw AiBackendUnreachableException(
                    "BibleVault AI is temporarily unavailable. Please try again.",
                    cause = e
                )
            } else {
                if (BuildConfig.DEBUG) {
                    android.util.Log.w("BibleVaultNetDiag", "Backend reachable: true, Response latency: ${latency}ms")
                }
                throw AiTimeoutException("The BibleVault server is taking too long to respond.")
            }
        } catch (e: UnknownHostException) {
            val latency = System.currentTimeMillis() - startTime
            if (!networkHelper.isOnline()) {
                throw AiOfflineException("Check your internet connection and try again.")
            } else {
                if (BuildConfig.DEBUG) {
                    android.util.Log.w("BibleVaultNetDiag", "Backend DNS resolved: false, Backend reachable: false, Response latency: ${latency}ms")
                }
                throw AiBackendDnsException("BibleVault AI is temporarily unavailable. Please try again.", cause = e)
            }
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - startTime
            if (!networkHelper.isOnline()) {
                throw AiOfflineException("Check your internet connection and try again.")
            } else {
                if (BuildConfig.DEBUG) {
                    android.util.Log.w("BibleVaultNetDiag", "Backend reachable: false, Response latency: ${latency}ms")
                }
                throw AiBackendUnreachableException("BibleVault AI is temporarily unavailable. Please try again.", cause = e)
            }
        }

        val latency = System.currentTimeMillis() - startTime
        if (BuildConfig.DEBUG) {
            android.util.Log.d("BibleVaultNetDiag", "Backend reachable: true, Health status: ${response.code()}, Response latency: ${latency}ms")
        }

        if (!response.isSuccessful || response.body() == null) {
            val errorBody = response.errorBody()?.string()
            throwMappedException(response.code(), errorBody)
        }

        val body = response.body()!!
        val domainRefs = body.references?.map {
            BibleReference(
                bookId = it.bookId,
                chapter = it.chapter,
                verseStart = it.verseStart,
                verseEnd = it.verseEnd
            )
        } ?: emptyList()

        val aiMsg = AiMessageEntity(
            id = body.id ?: UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = "assistant",
            content = body.reply,
            referencesJson = gson.toJson(domainRefs),
            createdAt = System.currentTimeMillis()
        )
        aiDao.insertMessage(aiMsg)

        emit(aiMsg.toDomain())
    }

    private fun AiConversationEntity.toDomain() = AiConversation(id, title, createdAt, updatedAt)

    private fun throwMappedException(httpCode: Int, errorBody: String?): Nothing {
        var errorCode = "UNKNOWN_ERROR"
        var errorMessage = ""

        if (!errorBody.isNullOrBlank()) {
            try {
                val json = JSONObject(errorBody)
                errorCode = json.optString("errorCode", "")
                if (errorCode.isBlank()) {
                    errorCode = json.optString("errorStatus", "UNKNOWN_ERROR")
                }
                errorMessage = json.optString("message", "")
                if (errorMessage.isBlank()) {
                    errorMessage = json.optString("error", "")
                }
            } catch (_: Exception) {
                // Not JSON, infer from HTTP code
            }
        }

        throw when {
            httpCode == 401 || errorCode == "AI_AUTH_ERROR" || errorCode == "AI_AUTHENTICATION" ->
                AiAuthenticationException(errorMessage.ifBlank { "Please sign in again." })
            errorCode == "APP_CHECK_REQUIRED" || errorCode == "APP_CHECK_INVALID" || errorCode == "APP_CHECK_UNAVAILABLE" ->
                AiAppCheckException(errorMessage.ifBlank { "App integrity verification failed." })
            httpCode == 403 || errorCode == "PERMISSION_ERROR" ->
                AiPermissionException(errorMessage.ifBlank { "You don't have permission to use this feature." })
            httpCode == 404 || errorCode == "MODEL_ERROR" ->
                AiModelException(errorMessage.ifBlank { "Configured AI model is unavailable." })
            httpCode == 429 || errorCode == "AI_RATE_LIMIT" || errorCode == "RATE_LIMIT_ERROR" ->
                AiRateLimitException(errorMessage.ifBlank { "Please wait a moment and try again." })
            httpCode == 408 || httpCode == 504 || errorCode == "BACKEND_TIMEOUT" || errorCode == "TIMEOUT" ->
                AiTimeoutException(errorMessage.ifBlank { "The BibleVault server is taking too long to respond." })
            httpCode == 500 || errorCode == "INTERNAL_SERVER_ERROR" ->
                AiServerException(errorMessage.ifBlank { "BibleVault AI is temporarily unavailable." })
            httpCode == 503 || errorCode == "AI_PROVIDER_ERROR" || errorCode == "AI_PROVIDER_BUSY" || errorCode == "AI_SERVICE_ERROR" ->
                AiProviderException(errorMessage.ifBlank { "BibleVault AI is temporarily unavailable." })
            errorCode == "SAFETY_BLOCKED" ->
                AiSafetyBlockedException(errorMessage.ifBlank { "This question was filtered by safety policies. Please try rephrasing." })
            errorCode == "AI_CONFIGURATION_ERROR" ->
                AiConfigurationException(errorMessage.ifBlank { "Bible AI configuration is incomplete." })
            else ->
                AiResponseException(errorMessage.ifBlank { "Bible AI returned an unexpected response." })
        }
    }

    private fun AiMessageEntity.toDomain(): AiMessage {
        val type = object : TypeToken<List<BibleReference>>() {}.type
        val refs: List<BibleReference> = try {
            gson.fromJson(referencesJson, type) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        return AiMessage(id, conversationId, role, content, refs, createdAt)
    }
}

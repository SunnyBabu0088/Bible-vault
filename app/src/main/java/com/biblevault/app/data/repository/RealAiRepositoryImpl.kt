package com.biblevault.app.data.repository

import com.biblevault.app.BuildConfig
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.core.auth.AuthState
import com.biblevault.app.core.billing.SubscriptionEntitlementManager
import com.biblevault.app.core.privacy.AgePolicyState
import com.biblevault.app.core.network.ApiConfiguration
import com.biblevault.app.core.network.NetworkHelper
import com.biblevault.app.data.local.dao.AiDao
import com.biblevault.app.data.local.entity.AiConversationEntity
import com.biblevault.app.data.local.entity.AiMessageEntity
import com.biblevault.app.data.remote.AiApiService
import com.biblevault.app.data.remote.AiChatRequestDto
import com.biblevault.app.data.remote.AiHistoryItemDto
import com.biblevault.app.data.remote.AiQuotaDto
import com.biblevault.app.data.remote.AiQuotaRequestDto
import com.biblevault.app.data.remote.BibleContextDto
import com.biblevault.app.data.remote.RewardIntentRequestDto
import com.biblevault.app.domain.model.AiAppCheckException
import com.biblevault.app.domain.model.AiAuthenticationException
import com.biblevault.app.domain.model.AiBackendDnsException
import com.biblevault.app.domain.model.AiBackendNotConfiguredException
import com.biblevault.app.domain.model.AiBackendUnreachableException
import com.biblevault.app.domain.model.AiConfigurationException
import com.biblevault.app.domain.model.AiConversation
import com.biblevault.app.domain.model.AiDailyLimitException
import com.biblevault.app.domain.model.AiMessage
import com.biblevault.app.domain.model.AiModelException
import com.biblevault.app.domain.model.AiOfflineException
import com.biblevault.app.domain.model.AiPermissionException
import com.biblevault.app.domain.model.AiProviderException
import com.biblevault.app.domain.model.AiProviderQuotaException
import com.biblevault.app.domain.model.AiRateLimitException
import com.biblevault.app.domain.model.AiResponseException
import com.biblevault.app.domain.model.AiRewardVerificationException
import com.biblevault.app.domain.model.AiSafetyBlockedException
import com.biblevault.app.domain.model.AiServerException
import com.biblevault.app.domain.model.AiTimeoutException
import com.biblevault.app.domain.model.BibleReference
import com.biblevault.app.domain.repository.AiRepository
import com.biblevault.app.domain.repository.RewardIntent
import com.biblevault.app.domain.repository.RewardVerificationStatus
import com.biblevault.app.feature.ask.DailyQuotaStatus
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class RealAiRepositoryImpl @Inject constructor(
    private val aiApiService: AiApiService,
    private val aiDao: AiDao,
    private val networkHelper: NetworkHelper,
    private val apiConfiguration: ApiConfiguration,
    private val gson: Gson,
    private val entitlementManager: SubscriptionEntitlementManager,
    private val authRepository: AuthRepository
) : AiRepository {

    private val _dailyQuota = MutableStateFlow<DailyQuotaStatus?>(null)
    override val dailyQuota: StateFlow<DailyQuotaStatus?> = _dailyQuota.asStateFlow()

    private fun requireAuthenticatedUid(): String {
        val uid = authRepository.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw AiAuthenticationException("Please sign in again.")
        }
        return uid
    }

    override fun getConversations(): Flow<List<AiConversation>> {
        return authRepository.authState
            .map { (it as? AuthState.Authenticated)?.user?.uid }
            .distinctUntilChanged()
            .flatMapLatest { uid ->
                if (uid.isNullOrBlank()) {
                    flowOf(emptyList())
                } else {
                    aiDao.getConversationsForUser(uid).map { entities ->
                        entities.map { it.toDomain() }
                    }
                }
            }
    }

    override fun getMessages(conversationId: String): Flow<List<AiMessage>> {
        return authRepository.authState
            .map { (it as? AuthState.Authenticated)?.user?.uid }
            .distinctUntilChanged()
            .flatMapLatest { uid ->
                if (uid.isNullOrBlank()) {
                    flowOf(emptyList())
                } else {
                    aiDao.getMessagesForConversationForUser(conversationId, uid).map { entities ->
                        entities.map { it.toDomain() }
                    }
                }
            }
    }

    override suspend fun createConversation(title: String): AiConversation {
        val uid = requireAuthenticatedUid()
        val now = System.currentTimeMillis()
        val conv = AiConversationEntity(
            id = UUID.randomUUID().toString(),
            title = title,
            createdAt = now,
            updatedAt = now,
            ownerUid = uid
        )
        aiDao.insertConversation(conv)
        return conv.toDomain()
    }

    override suspend fun deleteConversation(conversationId: String) {
        val uid = authRepository.currentUser?.uid
        if (uid.isNullOrBlank()) return
        aiDao.deleteMessagesForConversationForUser(conversationId, uid)
        aiDao.deleteConversationForUser(conversationId, uid)
    }

    override suspend fun fetchDailyQuota(): DailyQuotaStatus? {
        if (!apiConfiguration.isConfigured || !networkHelper.isOnline()) return _dailyQuota.value
        return try {
            val priorityCreds = entitlementManager.getActivePriorityCredentials()
            val response = aiApiService.fetchDailyQuota(
                AiQuotaRequestDto(
                    proPurchaseToken = priorityCreds?.first,
                    proProductId = priorityCreds?.second,
                    ageBand = null // Server resolves age eligibility strictly from verified Firebase UID
                )
            )
            val dto = response.body()?.quota
            if (response.isSuccessful && dto != null) {
                val status = dto.toDomain()
                syncServerReviewerEntitlement(status)
                // Keep AgePolicyState synced with authoritative server quota response so approvals/pending states
                // take effect immediately without reinstall. NEVER clobber state when the database is unavailable.
                if (dto.agePolicyStoreUnavailable || dto.aiAccessReason == "database_unavailable") {
                    com.biblevault.app.core.privacy.AgePolicyState.setBackendSyncIssue(
                        "Age verification database is temporarily unavailable. No ad or quota is required."
                    )
                } else if (!dto.ageVerificationStatus.isNullOrBlank()) {
                    val vStatus = com.biblevault.app.core.privacy.AgeVerificationStatus.fromStored(dto.ageVerificationStatus)
                    val verifiedBand = if (dto.isAgeVerified && vStatus == com.biblevault.app.core.privacy.AgeVerificationStatus.VERIFIED) {
                        com.biblevault.app.core.privacy.AgeBand.fromStored(dto.effectiveEligibilityBand)
                            .takeIf { it != com.biblevault.app.core.privacy.AgeBand.UNKNOWN }
                    } else {
                        null
                    }
                    val existingPolicy = com.biblevault.app.core.privacy.AgePolicyState.currentPolicy
                    val resolvedSource = when {
                        !dto.verificationSource.isNullOrBlank() -> dto.verificationSource
                        verifiedBand != null -> existingPolicy.ageBand.takeIf { it == com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS }
                            ?.let { com.biblevault.app.core.privacy.AgePolicyState.currentVerificationSource() } ?: "NONE"
                        else -> "NONE"
                    }
                    val fromPlaySignals = resolvedSource.equals("PLAY_AGE_SIGNALS", ignoreCase = true)
                    val declaredBand = com.biblevault.app.core.privacy.AgeBand.fromStored(dto.declaredAgeBand)
                    val basis = dto.aiEligibilityBasis ?: "none"
                    val closedTestEligible =
                        basis.equals("closed_adult_test", ignoreCase = true) &&
                            dto.aiEligible &&
                            declaredBand == com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS &&
                            (vStatus == com.biblevault.app.core.privacy.AgeVerificationStatus.UNVERIFIED ||
                                verifiedBand == com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS)
                    com.biblevault.app.core.privacy.AgePolicyState.setBackendSyncIssue(null)
                    com.biblevault.app.core.privacy.AgePolicyState.updateFromServer(
                        com.biblevault.app.core.privacy.ServerAgePolicy(
                            declaredAgeBand = declaredBand,
                            verifiedAgeBand = verifiedBand,
                            effectiveEligibilityBand = com.biblevault.app.core.privacy.AgeBand.fromStored(dto.effectiveEligibilityBand),
                            verificationStatus = vStatus,
                            verificationSource = resolvedSource,
                            isAgeVerified = verifiedBand != null,
                            requiresAgeVerification = verifiedBand == null,
                            aiEligibilityBasis = basis,
                            aiAgeEligible = (verifiedBand == com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS || closedTestEligible) && dto.aiEligible,
                            adAgeEligible = (verifiedBand == com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS || closedTestEligible) && !fromPlaySignals && dto.adAgeEligible,
                            analyticsAgeEligible = verifiedBand == com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS && !fromPlaySignals && dto.analyticsAgeEligible,
                            personalizationAllowed = verifiedBand == com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS && !fromPlaySignals && dto.adAgeEligible && dto.personalizationAllowed
                        )
                    )
                }
                _dailyQuota.value = status
                status
            } else {
                if (response.code() == 401) {
                    entitlementManager.clearReviewerAccessIfActive()
                }
                _dailyQuota.value
            }
        } catch (_: Exception) {
            _dailyQuota.value
        }
    }

    override suspend fun createRewardIntent(clientMessageId: String, message: String): RewardIntent {
        if (!com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
            throw AiProviderException("Live AI explanations are temporarily unavailable in this release.")
        }
        if (!AgePolicyState.currentPolicy.allowAiAccess) {
            throw AiPermissionException(AgePolicyState.restrictionMessage())
        }
        if (!AgePolicyState.currentPolicy.allowAdsAtAll) {
            throw AiPermissionException("Free ad-supported AI answers require advertising eligibility on this account. Upgrade to Pro for ad-free Ask AI.")
        }
        if (!networkHelper.isOnline()) {
            throw AiOfflineException("Check your internet connection and try again.")
        }
        val response = aiApiService.createRewardIntent(
            RewardIntentRequestDto(
                clientMessageId = clientMessageId,
                message = message,
                ageBand = null // Server resolves age eligibility strictly from verified Firebase UID
            )
        )
        val body = response.body()
        if (!response.isSuccessful || body == null || !body.success || body.rewardNonce.isNullOrBlank()) {
            val errorBody = response.errorBody()?.string()
            throwMappedException(response.code(), errorBody)
        }
        body.quota?.let {
            val status = it.toDomain()
            syncServerReviewerEntitlement(status)
            _dailyQuota.value = status
        }
        return RewardIntent(
            rewardNonce = body.rewardNonce,
            userId = body.userId ?: "",
            clientMessageId = body.clientMessageId ?: clientMessageId,
            expiresAtMillis = body.expiresAtMillis ?: (System.currentTimeMillis() + 15 * 60_000L)
        )
    }

    override suspend fun getRewardVerificationStatus(rewardNonce: String): RewardVerificationStatus {
        if (!networkHelper.isOnline()) {
            throw AiOfflineException("Check your internet connection and try again.")
        }
        val response = aiApiService.getRewardStatus(rewardNonce)
        val body = response.body()
        if (!response.isSuccessful || body == null) {
            return RewardVerificationStatus(found = false, status = "pending", verified = false)
        }
        return RewardVerificationStatus(
            found = body.found,
            status = body.status ?: "pending",
            verified = body.verified
        )
    }

    override suspend fun sendMessage(
        conversationId: String,
        content: String,
        clientMessageId: String?,
        contextBookId: String?,
        contextChapter: Int?,
        contextVerse: Int?,
        contextTranslation: String?,
        contextVerseText: String?,
        language: String?,
        rewardNonce: String?
    ): Flow<AiMessage> = flow {
        if (!com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
            throw AiProviderException("Live AI explanations are temporarily unavailable in this release.")
        }
        if (!AgePolicyState.currentPolicy.allowAiAccess) {
            throw AiPermissionException(AgePolicyState.restrictionMessage())
        }
        val uid = requireAuthenticatedUid()
        if (aiDao.getConversationByIdForUser(conversationId, uid) == null) {
            throw AiAuthenticationException("Conversation is not accessible for the signed-in account.")
        }

        // 1. Save user message locally first for conversation history
        val msgId = clientMessageId ?: UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val existingMsg = aiDao.getLastUserMessageForUser(conversationId, uid)
        if (existingMsg?.id != msgId) {
            val userMsg = AiMessageEntity(
                id = msgId,
                conversationId = conversationId,
                role = "user",
                content = content,
                referencesJson = "[]",
                createdAt = now
            )
            aiDao.insertMessage(userMsg)
        }
        aiDao.updateConversationUpdatedAt(conversationId, uid, now)

        // 2. Genuine device offline check
        if (!networkHelper.isOnline()) {
            throw AiOfflineException("Check your internet connection and try again.")
        }

        // 3. Fetch recent conversation history
        val recentEntities = aiDao.getRecentMessagesForUser(conversationId, uid, limit = 8).reversed()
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
                verseText = contextVerseText,
                language = language
            )
        } else null

        val priorityCreds = entitlementManager.getActivePriorityCredentials()
        val request = AiChatRequestDto(
            conversationId = conversationId,
            message = content,
            clientMessageId = msgId,
            bibleContext = bibleContext,
            history = historyList,
            language = language,
            proPurchaseToken = priorityCreds?.first,
            proProductId = priorityCreds?.second,
            rewardNonce = rewardNonce,
            ageBand = null // Server resolves age eligibility strictly from verified Firebase UID
        )

        // 4. Send request to backend
        executeAiRequestAndSave(conversationId, uid, request).collect {
            emit(it)
        }
    }

    override suspend fun retryMessage(conversationId: String, rewardNonce: String?): Flow<AiMessage> = flow {
        if (!com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
            throw AiProviderException("Live AI explanations are temporarily unavailable in this release.")
        }
        if (!AgePolicyState.currentPolicy.allowAiAccess) {
            throw AiPermissionException(AgePolicyState.restrictionMessage())
        }
        val uid = requireAuthenticatedUid()
        if (aiDao.getConversationByIdForUser(conversationId, uid) == null) {
            throw AiAuthenticationException("Conversation is not accessible for the signed-in account.")
        }

        // Find the last user message for this conversation
        val lastUserMsg = aiDao.getLastUserMessageForUser(conversationId, uid)
            ?: throw AiResponseException("No previous message to retry.")

        // Genuine device offline check
        if (!networkHelper.isOnline()) {
            throw AiOfflineException("Check your internet connection and try again.")
        }

        val recentEntities = aiDao.getRecentMessagesForUser(conversationId, uid, limit = 8).reversed()
        val historyList = recentEntities.map { entity ->
            AiHistoryItemDto(
                role = entity.role,
                content = entity.content
            )
        }

        val priorityCreds = entitlementManager.getActivePriorityCredentials()
        val request = AiChatRequestDto(
            conversationId = conversationId,
            message = lastUserMsg.content,
            clientMessageId = lastUserMsg.id,
            bibleContext = null,
            history = historyList,
            proPurchaseToken = priorityCreds?.first,
            proProductId = priorityCreds?.second,
            rewardNonce = rewardNonce,
            ageBand = null // Server resolves age eligibility strictly from verified Firebase UID
        )

        // Do NOT create another user message row on retry!
        executeAiRequestAndSave(conversationId, uid, request).collect {
            emit(it)
        }
    }

    private suspend fun executeAiRequestAndSave(
        conversationId: String,
        ownerUid: String,
        request: AiChatRequestDto
    ): Flow<AiMessage> = flow {
        val startTime = System.currentTimeMillis()

        // Verify configuration safety
        if (!apiConfiguration.isConfigured) {
            if (BuildConfig.DEBUG) {
                android.util.Log.e("BibleVaultNetDiag", "Backend URL is not configured or fails security validation.")
            }
            throw AiBackendNotConfiguredException("Production backend URL is not configured.")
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
            android.util.Log.w("BibleVaultNetDiag", "[AI] Host: ${apiConfiguration.host} | ConnectException (${latency}ms): ${e.message}")
            throw AiBackendUnreachableException(
                "Unable to reach server (${apiConfiguration.host}). The server may be waking up. Please tap Retry.",
                cause = e
            )
        } catch (e: SocketTimeoutException) {
            val latency = System.currentTimeMillis() - startTime
            if (e.message?.contains("failed to connect", ignoreCase = true) == true) {
                android.util.Log.w("BibleVaultNetDiag", "[AI] Host: ${apiConfiguration.host} | Connection timeout (${latency}ms)")
                throw AiBackendUnreachableException(
                    "Connection timed out (${latency}ms). The server may be warming up. Please tap Retry.",
                    cause = e
                )
            } else {
                android.util.Log.w("BibleVaultNetDiag", "[AI] Host: ${apiConfiguration.host} | Read timeout (${latency}ms)")
                throw AiTimeoutException("Server response timeout (${latency}ms). Please tap Retry.")
            }
        } catch (e: javax.net.ssl.SSLException) {
            val latency = System.currentTimeMillis() - startTime
            android.util.Log.w("BibleVaultNetDiag", "[AI] Host: ${apiConfiguration.host} | TLS Handshake Failure (${latency}ms): ${e.message}")
            throw com.biblevault.app.domain.model.AiTlsException(
                "Secure HTTPS connection could not be established. Please check system date/time or network.",
                cause = e
            )
        } catch (e: UnknownHostException) {
            val latency = System.currentTimeMillis() - startTime
            if (!networkHelper.isOnline()) {
                throw AiOfflineException("No internet connection.")
            } else {
                android.util.Log.w("BibleVaultNetDiag", "[AI] Host: ${apiConfiguration.host} | DNS Resolution Failed (${latency}ms)")
                throw AiBackendDnsException("DNS failed: can't resolve ${apiConfiguration.host}", cause = e)
            }
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - startTime
            if (!networkHelper.isOnline()) {
                throw AiOfflineException("No internet connection.")
            } else {
                android.util.Log.w("BibleVaultNetDiag", "[AI] Host: ${apiConfiguration.host} | Network Error (${latency}ms): ${e.javaClass.simpleName} - ${e.message}")
                throw AiBackendUnreachableException("Network error: ${e.javaClass.simpleName} (${latency}ms)", cause = e)
            }
        }

        val latency = System.currentTimeMillis() - startTime
        val body = response.body()

        // Safe debug logging (no secrets or sensitive message bodies)
        android.util.Log.d(
            "BibleVaultAI",
            "[AI] Production API host: ${apiConfiguration.host} | Endpoint: /api/ai/chat | HTTP status: ${response.code()} | Provider: ${body?.provider ?: "unknown"} | Latency: ${latency}ms"
        )

        if (!response.isSuccessful || body == null) {
            val errorBody = response.errorBody()?.string()
            throwMappedException(response.code(), errorBody)
        }

        body.quota?.let {
            val status = it.toDomain()
            syncServerReviewerEntitlement(status)
            _dailyQuota.value = status
        }

        val replyText = body.resolvedText.ifBlank {
            throw AiResponseException("Bible AI returned an empty response.")
        }

        val domainRefs = body.references?.map {
            BibleReference(
                bookId = it.bookId,
                chapter = it.chapter,
                verseStart = it.verseStart,
                verseEnd = it.verseEnd
            )
        } ?: emptyList()

        val savedAt = System.currentTimeMillis()
        val aiMsg = AiMessageEntity(
            id = body.id ?: UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = "assistant",
            content = replyText,
            referencesJson = gson.toJson(domainRefs),
            createdAt = savedAt
        )
        aiDao.insertMessage(aiMsg)
        aiDao.updateConversationUpdatedAt(conversationId, ownerUid, savedAt)

        emit(aiMsg.toDomain())
    }

    private fun AiConversationEntity.toDomain() = AiConversation(id, title, createdAt, updatedAt, ownerUid)

    private fun throwMappedException(httpCode: Int, errorBody: String?): Nothing {
        var errorCode = "UNKNOWN_ERROR"
        var errorMessage = ""
        var parsedQuota: DailyQuotaStatus? = null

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
                json.optJSONObject("quota")?.let { q ->
                    parsedQuota = DailyQuotaStatus(
                        tier = q.optString("tier", "FREE"),
                        limit = q.optInt("limit", DailyQuotaStatus.FREE_DAILY_LIMIT),
                        used = q.optInt("used", 0),
                        reserved = q.optInt("reserved", 0),
                        remaining = q.optInt("remaining", 0),
                        dateKey = q.optString("dateKey", ""),
                        resetAtMillis = q.optLong("resetAtMillis", DailyQuotaStatus.computeNextUtcMidnightMillis()),
                        resetAtIso = q.optString("resetAtIso", ""),
                        requiresRewardedAd = q.optBoolean("requiresRewardedAd", true),
                        ssvConfigured = q.optBoolean("ssvConfigured", false),
                        providerAvailable = q.optBoolean("providerAvailable", true)
                    )
                    _dailyQuota.value = parsedQuota
                }
            } catch (_: Exception) {
                // Not JSON, infer from HTTP code
            }
        }

        throw when {
            errorCode == "AI_DAILY_LIMIT_REACHED" ->
                AiDailyLimitException(
                    message = errorMessage.ifBlank { "You have reached your daily AI answer limit." },
                    resetAtMillis = parsedQuota?.resetAtMillis,
                    tier = parsedQuota?.tier,
                    limit = parsedQuota?.limit,
                    used = parsedQuota?.used,
                    remaining = parsedQuota?.remaining
                )
            errorCode == "AI_PROVIDER_QUOTA_EXHAUSTED" ->
                AiProviderQuotaException(
                    message = errorMessage.ifBlank { "BibleNova AI is temporarily at capacity. Your daily quota was not charged — please try again shortly." }
                )
            errorCode == "REWARD_REQUIRED" ||
                errorCode == "REWARD_VERIFICATION_PENDING" ||
                errorCode == "REWARD_VERIFICATION_UNAVAILABLE" ||
                errorCode == "REWARD_INVALID" ||
                errorCode == "REWARD_ALREADY_USED" ||
                errorCode == "REWARD_EXPIRED" ||
                errorCode == "REWARD_REQUEST_MISMATCH" ->
                AiRewardVerificationException(
                    message = errorMessage.ifBlank { "Ad reward verification is required before generating this answer." },
                    errorCode = errorCode
                )
            httpCode == 401 || errorCode == "AI_AUTH_ERROR" || errorCode == "AI_AUTHENTICATION" ->
                AiAuthenticationException(errorMessage.ifBlank { "Please sign in again." })
            errorCode == "APP_CHECK_REQUIRED" || errorCode == "APP_CHECK_INVALID" || errorCode == "APP_CHECK_UNAVAILABLE" ->
                AiAppCheckException(errorMessage.ifBlank { "App integrity verification failed." })
            errorCode == "AGE_VERIFICATION_PENDING" ->
                AiPermissionException(errorMessage.ifBlank { "Your 18+ verification request is pending manual review. Local Scripture, Bible Q&A, and Stories remain available." })
            errorCode == "AGE_VERIFICATION_REJECTED" ->
                AiPermissionException(errorMessage.ifBlank { "Your previous 18+ verification request was not approved. Submit a new request for review." })
            errorCode == "AGE_VERIFICATION_REVOKED" ->
                AiPermissionException(errorMessage.ifBlank { "Age verification was revoked for this account. Local Scripture, Bible Q&A, and Stories remain available." })
            errorCode == "AGE_POLICY_STORE_UNAVAILABLE" ->
                AiProviderException(errorMessage.ifBlank { "Age verification database is temporarily unavailable. No ad or quota is required." })
            errorCode == "LIVE_AI_DISABLED" ->
                AiProviderException(errorMessage.ifBlank { "Live Gemini AI is currently disabled on the server. No ad or quota is required." })
            httpCode == 403 || errorCode == "PERMISSION_ERROR" || errorCode == "AD_ELIGIBILITY_REQUIRED" || errorCode == "AI_AGE_RESTRICTED" ->
                AiPermissionException(errorMessage.ifBlank { "You don't have permission to use this feature." })
            httpCode == 404 || errorCode == "MODEL_ERROR" ->
                AiModelException(errorMessage.ifBlank { "Configured AI model is unavailable." })
            httpCode == 429 || errorCode == "AI_RATE_LIMIT" || errorCode == "RATE_LIMIT_ERROR" ->
                AiRateLimitException(errorMessage.ifBlank { "Please wait a moment and try again." })
            httpCode == 408 || httpCode == 504 || errorCode == "BACKEND_TIMEOUT" || errorCode == "TIMEOUT" ->
                AiTimeoutException(errorMessage.ifBlank { "Server timeout (HTTP $httpCode)." })
            httpCode == 500 || errorCode == "INTERNAL_SERVER_ERROR" ->
                AiServerException(errorMessage.ifBlank { "Server error (HTTP 500)." })
            httpCode == 502 ->
                AiBackendUnreachableException(errorMessage.ifBlank { "The BibleNova AI server is warming up (HTTP 502). Please tap Retry." })
            httpCode == 503 || errorCode == "AI_PROVIDER_ERROR" || errorCode == "AI_PROVIDER_BUSY" || errorCode == "AI_SERVICE_ERROR" ->
                AiProviderException(errorMessage.ifBlank { "AI provider error (HTTP 503). Keys may be overloaded." })
            errorCode == "SAFETY_BLOCKED" ->
                AiSafetyBlockedException(errorMessage.ifBlank { "This question was filtered by safety policies. Please try rephrasing." })
            errorCode == "AI_CONFIGURATION_ERROR" ->
                AiConfigurationException(errorMessage.ifBlank { "Bible AI configuration is incomplete." })
            else ->
                AiResponseException(errorMessage.ifBlank { "Bible AI returned an unexpected response." })
        }
    }

    override suspend fun submitAiReport(
        messageId: String,
        reason: String,
        details: String,
        query: String,
        responseSnippet: String
    ): Result<String> {
        if (!networkHelper.isOnline()) {
            return Result.failure(AiOfflineException("You're offline. Please connect to the internet and try again."))
        }
        return try {
            val response = aiApiService.submitAiReport(
                com.biblevault.app.data.remote.AiReportRequestDto(
                    messageId = messageId.take(128),
                    reason = reason.take(80),
                    details = details.take(500),
                    query = query.take(500),
                    responseSnippet = responseSnippet.take(1000)
                )
            )
            val body = response.body()
            if (response.isSuccessful && body != null && body.success && !body.flagId.isNullOrBlank()) {
                Result.success(body.flagId)
            } else {
                val errBody = try { response.errorBody()?.string() } catch (_: Exception) { null }
                val errMsg = try {
                    errBody?.let { JSONObject(it).optString("message") }?.takeIf { it.isNotBlank() }
                } catch (_: Exception) { null }
                val fallbackMsg = when (response.code()) {
                    401 -> "Please sign in to submit an AI response report."
                    409 -> "You have already reported this response for this reason."
                    429 -> "Too many reports submitted. Please try again later."
                    503 -> "Reporting service is temporarily unavailable. Please try again later."
                    else -> "Could not save your report. Please try again."
                }
                Result.failure(Exception(errMsg ?: fallbackMsg))
            }
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Network error while submitting report. Please try again."))
        }
    }

    private fun syncServerReviewerEntitlement(status: DailyQuotaStatus) {
        if (status.isReviewerAccess && status.isProTier) {
            entitlementManager.applyServerVerifiedReviewerEntitlement()
        } else {
            entitlementManager.clearReviewerAccessIfActive()
        }
    }

    private fun AiQuotaDto.toDomain(): DailyQuotaStatus = DailyQuotaStatus(
        tier = tier,
        limit = limit,
        used = used,
        reserved = reserved,
        remaining = remaining,
        dateKey = dateKey,
        resetAtMillis = if (resetAtMillis > 0L) resetAtMillis else DailyQuotaStatus.computeNextUtcMidnightMillis(),
        resetAtIso = resetAtIso,
        requiresRewardedAd = requiresRewardedAd,
        ssvConfigured = ssvConfigured,
        providerAvailable = providerAvailable,
        entitlementSource = entitlementSource ?: "NONE",
        isReviewerAccess = isReviewerAccess,
        aiEligible = aiEligible,
        declaredAgeBand = declaredAgeBand ?: "UNKNOWN",
        effectiveEligibilityBand = effectiveEligibilityBand ?: "UNKNOWN",
        ageVerificationStatus = ageVerificationStatus ?: "unverified",
        isAgeVerified = isAgeVerified,
        adAgeEligible = adAgeEligible,
        aiAccessReason = aiAccessReason,
        ageEligibilityReason = ageEligibilityReason,
        agePolicyStoreUnavailable = agePolicyStoreUnavailable,
        liveAiEnabled = liveAiEnabled,
        localAnswersLimit = localAnswers?.dailyLimit ?: DailyQuotaStatus.FREE_DAILY_LOCAL_ANSWERS_LIMIT,
        localAnswersUsed = localAnswers?.used ?: 0,
        localAnswersRemaining = localAnswers?.remaining ?: DailyQuotaStatus.FREE_DAILY_LOCAL_ANSWERS_LIMIT,
        storiesLimit = stories?.dailyLimit ?: DailyQuotaStatus.FREE_DAILY_STORIES_LIMIT,
        storiesRemaining = stories?.remaining ?: DailyQuotaStatus.FREE_DAILY_STORIES_LIMIT
    )

    private fun AiMessageEntity.toDomain(): AiMessage {
        val type = object : TypeToken<List<BibleReference>>() {}.type
        val refs: List<BibleReference> = try {
            gson.fromJson(referencesJson, type) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        return AiMessage(id, conversationId, role, content, refs, createdAt, source)
    }

    override suspend fun saveOfflineExchange(
        conversationId: String,
        userPrompt: String,
        assistantReply: String,
        references: List<BibleReference>,
        source: String
    ): AiMessage? {
        val uid = authRepository.currentUser?.uid ?: return null
        if (aiDao.getConversationByIdForUser(conversationId, uid) == null) return null
        val now = System.currentTimeMillis()
        val lastUser = aiDao.getLastUserMessageForUser(conversationId, uid)
        if (lastUser?.content != userPrompt) {
            aiDao.insertMessage(
                AiMessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    role = "user",
                    content = userPrompt,
                    referencesJson = "[]",
                    createdAt = now,
                    source = source
                )
            )
        }
        val assistantMsg = AiMessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = "assistant",
            content = assistantReply,
            referencesJson = gson.toJson(references),
            createdAt = now + 1L,
            source = source
        )
        aiDao.insertMessage(assistantMsg)
        aiDao.updateConversationUpdatedAt(conversationId, uid, now + 1L)
        return assistantMsg.toDomain()
    }
}

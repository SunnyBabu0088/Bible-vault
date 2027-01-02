package com.biblevault.app.feature.ask

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.core.auth.AuthState
import com.biblevault.app.core.billing.SubscriptionEntitlementManager
import com.biblevault.app.core.privacy.AgePolicyState
import com.biblevault.app.data.preferences.UserPreferencesRepository
import com.biblevault.app.data.remote.BibleContextDto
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
import com.biblevault.app.domain.model.AiNetworkException
import com.biblevault.app.domain.model.AiOfflineException
import com.biblevault.app.domain.model.AiPermissionException
import com.biblevault.app.domain.model.AiProviderException
import com.biblevault.app.domain.model.AiProviderQuotaException
import com.biblevault.app.domain.model.AiRateLimitException
import com.biblevault.app.domain.model.AiResponseException
import com.biblevault.app.domain.model.AiRewardVerificationException
import com.biblevault.app.domain.model.AiSafetyBlockedException
import com.biblevault.app.domain.model.AiServerException
import com.biblevault.app.domain.model.AiServiceException
import com.biblevault.app.domain.model.AiTimeoutException
import com.biblevault.app.domain.model.AiTlsException
import com.biblevault.app.domain.repository.AiRepository
import com.biblevault.app.domain.repository.RewardIntent
import com.biblevault.app.feature.ask.voice.AiVoiceSpeaker
import com.biblevault.app.feature.ask.voice.AiVoiceState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

sealed interface AiErrorState {
    val title: String
    val message: String

    data class Offline(
        override val title: String = "You're Offline",
        override val message: String = "Check your internet connection and try again."
    ) : AiErrorState

    data class BackendUnreachable(
        override val title: String = "Server Unreachable",
        override val message: String = "Unable to connect to the BibleNova AI server. Please check your connection or server status."
    ) : AiErrorState

    data class TlsError(
        override val title: String = "Secure Connection Failed",
        override val message: String = "Secure HTTPS connection could not be established. Please check your network or date/time settings."
    ) : AiErrorState

    data class AppCheckFailed(
        override val title: String = "App Verification Failed",
        override val message: String = "App integrity verification failed. Please try again."
    ) : AiErrorState

    data class ServerError(
        override val title: String = "Server Error",
        override val message: String = "BibleNova AI is temporarily unavailable."
    ) : AiErrorState

    data class Timeout(
        override val title: String = "Server Timeout",
        override val message: String = "The BibleNova AI server is taking too long to respond."
    ) : AiErrorState

    data class Authentication(
        override val title: String = "Authentication Required",
        override val message: String = "Please sign in again."
    ) : AiErrorState

    data class RateLimit(
        override val title: String = "Too Many Requests",
        override val message: String = "Please wait a moment and try again."
    ) : AiErrorState

    data class DailyLimitReached(
        override val title: String = "Daily Limit Reached",
        override val message: String = "You have reached your daily AI answer limit. Please wait until reset."
    ) : AiErrorState

    data class RewardVerification(
        override val title: String = "Ad Reward Required",
        override val message: String = "Watch the full ad to unlock 1 AI answer and try again."
    ) : AiErrorState

    data class ProviderCapacity(
        override val title: String = "Service Busy",
        override val message: String = "BibleNova AI is temporarily at capacity. Your daily quota was not charged — please try again shortly."
    ) : AiErrorState

    data class ProviderError(
        override val title: String = "AI Unavailable",
        override val message: String = "Bible AI is temporarily unavailable. Please try again."
    ) : AiErrorState

    data class Configuration(
        override val title: String = "Configuration Error",
        override val message: String = "Bible AI configuration is incomplete."
    ) : AiErrorState

    data class ResponseError(
        override val title: String = "Response Error",
        override val message: String = "Bible AI returned an unexpected response."
    ) : AiErrorState

    data class SafetyBlocked(
        override val title: String = "Content Filtered",
        override val message: String = "This question was filtered by safety policies. Please try rephrasing."
    ) : AiErrorState

    data class Unknown(
        override val title: String = "Something Went Wrong",
        override val message: String = "Something went wrong. Please try again."
    ) : AiErrorState
}

@HiltViewModel
class AskViewModel @Inject constructor(
    private val aiRepository: AiRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val aiVoiceSpeaker: AiVoiceSpeaker,
    private val entitlementManager: SubscriptionEntitlementManager,
    private val authRepository: AuthRepository
) : ViewModel() {

    @Inject
    lateinit var offlineAnswerEngineField: com.biblevault.app.core.offline.OfflineBibleAnswerEngine

    private val offlineAnswerEngine: com.biblevault.app.core.offline.OfflineBibleAnswerEngine?
        get() = if (::offlineAnswerEngineField.isInitialized) offlineAnswerEngineField else null

    @Inject
    lateinit var storyRepositoryField: com.biblevault.app.core.stories.StoryRepository

    private val storyRepository: com.biblevault.app.core.stories.StoryRepository?
        get() = if (::storyRepositoryField.isInitialized) storyRepositoryField else null

    @Volatile
    private var activeStoryId: String? = null

    val aiVoiceState: StateFlow<AiVoiceState> = aiVoiceSpeaker.state
    val isProUser: StateFlow<Boolean> = entitlementManager.isProActive
    val authState: StateFlow<AuthState> = authRepository.authState

    val lastReadMode: StateFlow<String> = preferencesRepository.lastReadMode
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "BILINGUAL"
        )

    private val _conversations = MutableStateFlow<List<AiConversation>>(emptyList())
    val conversations: StateFlow<List<AiConversation>> = _conversations.asStateFlow()

    private val _currentConversation = MutableStateFlow<AiConversation?>(null)
    val currentConversation: StateFlow<AiConversation?> = _currentConversation.asStateFlow()

    private val _messages = MutableStateFlow<List<AiMessage>>(emptyList())
    val messages: StateFlow<List<AiMessage>> = _messages.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _enhancingMessageId = MutableStateFlow<String?>(null)
    val enhancingMessageId: StateFlow<String?> = _enhancingMessageId.asStateFlow()

    private val enhancedLocalMessageIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile
    private var pendingEnhancementMessageId: String? = null

    private val _responseCompletedEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val responseCompletedEvent: SharedFlow<Unit> = _responseCompletedEvent.asSharedFlow()

    private val _errorState = MutableStateFlow<AiErrorState?>(null)
    val errorState: StateFlow<AiErrorState?> = _errorState.asStateFlow()

    private val _activeVerseContext = MutableStateFlow<BibleContextDto?>(null)
    val activeVerseContext: StateFlow<BibleContextDto?> = _activeVerseContext.asStateFlow()

    private val rewardGate = AskAiRewardGate(entitlementManager)

    // Opt-in Rewarded Ad Gate & Daily Quota state
    val pendingRewardedQuestion: StateFlow<String?> = rewardGate.pendingRewardedQuestion
    val rewardedAdStatusMessage: StateFlow<String?> = rewardGate.rewardedAdStatusMessage
    val questionDispatchedEvent: SharedFlow<String> = rewardGate.questionDispatchedEvent
    val dailyQuota: StateFlow<DailyQuotaStatus> = rewardGate.dailyQuota
    val isVerifyingReward: StateFlow<Boolean> = rewardGate.isVerifyingReward

    private val _navigateToAuthEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val navigateToAuthEvent: SharedFlow<Unit> = _navigateToAuthEvent.asSharedFlow()

    // Preserves the user's drafted question across authentication / expired-token sign-in recovery
    private val _pendingDraftQuestion = MutableStateFlow<String?>(null)
    val pendingDraftQuestion: StateFlow<String?> = _pendingDraftQuestion.asStateFlow()

    // Strict submission guard to prevent double-sends from UI
    @Volatile
    private var isSubmitting = false

    @Volatile
    private var pendingClientMessageId: String? = null

    @Volatile
    private var pendingRewardNonce: String? = null

    @Volatile
    private var lastRetryRewardNonce: String? = null

    @Volatile
    private var lastObservedUid: String? = null

    private var conversationsJob: Job? = null
    private var messagesJob: Job? = null

    init {
        viewModelScope.launch {
            aiRepository.dailyQuota.collect { serverQuota ->
                if (serverQuota != null && authRepository.currentUser != null) {
                    rewardGate.updateDailyQuota(serverQuota)
                }
            }
        }
        viewModelScope.launch {
            authRepository.authState.collect { state ->
                when (state) {
                    is AuthState.Authenticated -> {
                        val uidChanged = lastObservedUid != null && lastObservedUid != state.user.uid
                        val shouldReloadConversations = lastObservedUid == null || uidChanged || conversationsJob?.isActive != true
                        lastObservedUid = state.user.uid
                        if (uidChanged) {
                            clearSessionChatState()
                            clearTransientRewardState()
                            _errorState.value = null
                        }
                        if (shouldReloadConversations) {
                            loadConversations()
                        }
                        if (_errorState.value is AiErrorState.Authentication) {
                            _errorState.value = null
                        }
                        aiRepository.fetchDailyQuota()
                    }
                    is AuthState.SignedOut -> {
                        lastObservedUid = null
                        conversationsJob?.cancel()
                        conversationsJob = null
                        _conversations.value = emptyList()
                        clearSessionChatState()
                        clearTransientRewardState()
                        rewardGate.updateDailyQuota(DailyQuotaStatus.defaultForTier(isPro = false))
                    }
                    is AuthState.Initializing -> Unit
                }
            }
        }
        viewModelScope.launch {
            var lastStatus: com.biblevault.app.core.privacy.AgeVerificationStatus? = null
            AgePolicyState.verificationStatus.collect { status ->
                val transitionedToVerified = lastStatus != null &&
                    lastStatus != com.biblevault.app.core.privacy.AgeVerificationStatus.VERIFIED &&
                    status == com.biblevault.app.core.privacy.AgeVerificationStatus.VERIFIED
                lastStatus = status
                if (transitionedToVerified && authRepository.currentUser != null) {
                    // Immediately unlock Live AI quota & clear stale pending/restriction banners
                    rewardGate.clearStatusMessage()
                    if (_errorState.value is AiErrorState.ResponseError || _errorState.value is AiErrorState.Authentication) {
                        _errorState.value = null
                    }
                    aiRepository.fetchDailyQuota()
                }
            }
        }
        viewModelScope.launch {
            entitlementManager.isProActive.collect { isPro ->
                val current = rewardGate.dailyQuota.value
                if (current.isProTier != isPro) {
                    rewardGate.updateDailyQuota(DailyQuotaStatus.defaultForTier(isPro))
                }
                if (authRepository.currentUser != null) {
                    aiRepository.fetchDailyQuota()
                }
            }
        }
    }

    private fun clearSessionChatState() {
        messagesJob?.cancel()
        messagesJob = null
        _currentConversation.value = null
        _messages.value = emptyList()
        _activeVerseContext.value = null
        _enhancingMessageId.value = null
    }

    private fun clearTransientRewardState() {
        pendingClientMessageId = null
        pendingRewardNonce = null
        lastRetryRewardNonce = null
        pendingEnhancementMessageId = null
        rewardGate.dismissConsent()
    }

    fun consumePendingDraft(): String? {
        val draft = _pendingDraftQuestion.value
        _pendingDraftQuestion.value = null
        return draft
    }

    fun refreshDailyQuota() {
        if (authRepository.currentUser == null) return
        viewModelScope.launch {
            aiRepository.fetchDailyQuota()
        }
    }

    private fun loadConversations() {
        conversationsJob?.cancel()
        conversationsJob = viewModelScope.launch {
            aiRepository.getConversations().collect {
                _conversations.value = it
            }
        }
    }

    fun setVerseContext(
        bookId: String?,
        chapter: Int?,
        verse: Int?,
        translation: String?,
        text: String?,
        language: String? = null,
        bookDisplayName: String? = null
    ) {
        if (bookId != null && chapter != null && verse != null) {
            _activeVerseContext.value = BibleContextDto(
                bookId = bookId,
                chapterNumber = chapter,
                verseNumber = verse,
                translation = translation,
                verseText = text,
                language = language,
                bookDisplayName = bookDisplayName
            )
        }
    }

    fun clearVerseContext() {
        _activeVerseContext.value = null
    }

    fun loadConversation(conversationId: String) {
        if (authRepository.currentUser == null) return
        aiVoiceSpeaker.stop()
        _errorState.value = null
        val conv = _conversations.value.find { it.id == conversationId }
        _currentConversation.value = conv
        if (conv != null) {
            loadMessages(conv.id)
        } else {
            messagesJob?.cancel()
            messagesJob = null
            _messages.value = emptyList()
        }
    }

    private fun loadMessages(conversationId: String) {
        messagesJob?.cancel()
        messagesJob = viewModelScope.launch {
            aiRepository.getMessages(conversationId).collect {
                _messages.value = it
            }
        }
    }

    /**
     * Entry point for Ask AI submissions.
     * - Pro subscribers bypass ads and submit directly.
     * - Free users must hold a confirmed single-use rewarded-ad unlock; otherwise the question is queued
     *   in [pendingRewardedQuestion] so the UI prompts "Watch an ad to unlock 1 AI answer."
     */
    fun sendMessage(content: String): Boolean {
        val trimmed = content.trim()
        if (trimmed.isBlank() || _isGenerating.value || isSubmitting) return false

        // 1. Smart Zero-Quota Local Routing ALWAYS runs BEFORE external AI eligibility,
        //    ad-eligibility, and auth checks so local Bible Q&A, Scripture lookup, and
        //    educational Stories work offline with zero external AI calls, zero ads, and zero quota.
        if (tryDispatchOfflineAnswer(trimmed)) return true

        // 2. Central feature flag: while LIVE_AI_ENABLED=false, never invoke external AI,
        //    Live AI rewarded ads, or unnecessary live AI verification prompts.
        if (!com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
            rewardGate.dismissConsent()
            rewardGate.showStatusMessage(LIVE_AI_DISABLED_MESSAGE)
            return false
        }

        // 3. Fallback checks when no local engine is attached (e.g., unit tests without Hilt field injection)
        if (!AgePolicyState.currentPolicy.allowAiAccess) {
            rewardGate.dismissConsent()
            rewardGate.showStatusMessage(AgePolicyState.restrictionMessage())
            return false
        }

        if (!isProUser.value && !AgePolicyState.currentPolicy.allowAdsAtAll) {
            rewardGate.dismissConsent()
            rewardGate.showStatusMessage("Free ad-supported AI answers require advertising eligibility on this account. Upgrade to Pro for ad-free Ask AI.")
            return false
        }

        if (authRepository.currentUser == null) {
            _pendingDraftQuestion.value = trimmed
            rewardGate.dismissConsent()
            rewardGate.showStatusMessage("Please sign in to use Ask AI. Your question has been saved.")
            _navigateToAuthEvent.tryEmit(Unit)
            return false
        }

        val authorizedPrompt = rewardGate.tryAcquireSubmission(
            content = trimmed,
            isBusy = _isGenerating.value || isSubmitting
        ) ?: return false

        executeSendMessage(
            trimmed = authorizedPrompt,
            clientMessageId = UUID.randomUUID().toString(),
            rewardNonce = null
        )
        return true
    }

    /**
     * Requests a server-issued single-use reward nonce bound to the queued question
     * before displaying the rewarded ad. Fails closed if SSV is not configured or session expired.
     */
    fun prepareRewardedUnlock(onIntentReady: (RewardIntent) -> Unit) {
        if (!com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
            clearTransientRewardState()
            rewardGate.showStatusMessage(LIVE_AI_DISABLED_MESSAGE)
            return
        }
        if (!AgePolicyState.currentPolicy.allowAiAccess) {
            clearTransientRewardState()
            rewardGate.showStatusMessage(AgePolicyState.restrictionMessage())
            return
        }
        if (!AgePolicyState.currentPolicy.allowAdsAtAll) {
            clearTransientRewardState()
            rewardGate.showStatusMessage("Free ad-supported AI answers require advertising eligibility on this account. Upgrade to Pro for ad-free Ask AI.")
            return
        }
        val prompt = rewardGate.pendingRewardedQuestion.value?.trim()
        if (prompt.isNullOrBlank() || _isGenerating.value || isSubmitting) return

        if (authRepository.currentUser == null) {
            _pendingDraftQuestion.value = prompt
            clearTransientRewardState()
            rewardGate.showStatusMessage("Please sign in to unlock an AI answer. Your question has been saved.")
            _navigateToAuthEvent.tryEmit(Unit)
            return
        }

        val clientMsgId = UUID.randomUUID().toString()
        pendingClientMessageId = clientMsgId
        pendingRewardNonce = null
        rewardGate.setVerifyingReward(true)

        viewModelScope.launch {
            try {
                val intent = aiRepository.createRewardIntent(clientMsgId, prompt)
                pendingRewardNonce = intent.rewardNonce
                pendingClientMessageId = intent.clientMessageId
                rewardGate.setVerifyingReward(false)
                onIntentReady(intent)
            } catch (e: AiAuthenticationException) {
                _pendingDraftQuestion.value = prompt
                clearTransientRewardState()
                rewardGate.setVerifyingReward(false)
                mapAndSetError(e)
                _navigateToAuthEvent.tryEmit(Unit)
            } catch (e: AiRewardVerificationException) {
                pendingRewardNonce = null
                pendingClientMessageId = null
                rewardGate.setVerifyingReward(false)
                if (e.errorCode == "REWARD_VERIFICATION_UNAVAILABLE") {
                    rewardGate.onVerificationUnavailable()
                } else {
                    rewardGate.showStatusMessage(e.message ?: AskAiRewardGate.VERIFICATION_UNAVAILABLE_MESSAGE)
                }
                rewardGate.dismissConsent()
            } catch (e: AiDailyLimitException) {
                pendingRewardNonce = null
                pendingClientMessageId = null
                rewardGate.setVerifyingReward(false)
                rewardGate.dismissConsent()
                aiRepository.fetchDailyQuota()
                mapAndSetError(e)
            } catch (e: Exception) {
                pendingRewardNonce = null
                pendingClientMessageId = null
                rewardGate.setVerifyingReward(false)
                rewardGate.dismissConsent()
                rewardGate.showStatusMessage(e.message ?: AskAiRewardGate.UNAVAILABLE_MESSAGE)
            }
        }
    }

    /**
     * Called ONLY after Google Mobile Ads confirms the user earned the rewarded ad reward.
     * Verifies server-side SSV completion before submitting the bound request.
     */
    fun onRewardedAdEarnedAndSubmit(rewardGrantId: String = UUID.randomUUID().toString()) {
        if (!com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
            clearTransientRewardState()
            rewardGate.showStatusMessage(LIVE_AI_DISABLED_MESSAGE)
            return
        }
        val nonce = pendingRewardNonce
        val clientMsgId = pendingClientMessageId ?: UUID.randomUUID().toString()
        if (nonce.isNullOrBlank()) {
            rewardGate.onVerificationPending()
            return
        }

        rewardGate.setVerifyingReward(true)
        viewModelScope.launch {
            var verified = false
            for (attempt in 0 until 6) {
                try {
                    val status = aiRepository.getRewardVerificationStatus(nonce)
                    if (status.verified) {
                        verified = true
                        break
                    }
                    if (status.status == "expired" || status.status == "invalid" || status.status == "consumed") {
                        break
                    }
                } catch (_: Exception) {
                    // Retry brief polling window
                }
                if (attempt < 5) {
                    kotlinx.coroutines.delay(2000L)
                }
            }

            rewardGate.setVerifyingReward(false)
            if (!verified) {
                rewardGate.onVerificationPending()
                return@launch
            }

            val prompt = rewardGate.onRewardEarned(
                rewardGrantId = rewardGrantId,
                isBusy = _isGenerating.value || isSubmitting
            ) ?: return@launch

            pendingEnhancementMessageId?.let { targetMsgId ->
                enhancedLocalMessageIds.add(targetMsgId)
                _enhancingMessageId.value = targetMsgId
                pendingEnhancementMessageId = null
            }

            lastRetryRewardNonce = nonce
            pendingRewardNonce = null
            pendingClientMessageId = null
            executeSendMessage(
                trimmed = prompt,
                clientMessageId = clientMsgId,
                rewardNonce = nonce
            )
        }
    }

    fun dismissRewardedConsentDialog() {
        pendingRewardNonce = null
        pendingClientMessageId = null
        pendingEnhancementMessageId = null
        rewardGate.dismissConsent()
    }

    fun onRewardedAdDismissedWithoutReward() {
        pendingRewardNonce = null
        pendingClientMessageId = null
        pendingEnhancementMessageId = null
        rewardGate.onAdDismissedWithoutReward()
    }

    fun onRewardedAdUnavailable() {
        pendingRewardNonce = null
        pendingClientMessageId = null
        pendingEnhancementMessageId = null
        rewardGate.onAdUnavailable()
    }

    fun clearRewardedAdStatusMessage() {
        rewardGate.clearStatusMessage()
    }

    private fun executeSendMessage(
        trimmed: String,
        clientMessageId: String = UUID.randomUUID().toString(),
        rewardNonce: String? = null
    ) {
        if (trimmed.isBlank() || _isGenerating.value || isSubmitting) return

        aiVoiceSpeaker.stop()
        isSubmitting = true

        viewModelScope.launch {
            try {
                var convId = _currentConversation.value?.id
                if (convId == null) {
                    val newConv = aiRepository.createConversation(trimmed.take(30) + "...")
                    _currentConversation.value = newConv
                    convId = newConv.id
                    loadMessages(convId)
                }

                _isGenerating.value = true
                _errorState.value = null

                val ctx = _activeVerseContext.value
                val hadHistory = _messages.value.size > 1
                var lastAiReply = ""
                var lastAiRefs: List<com.biblevault.app.domain.model.BibleReference> = emptyList()

                aiRepository.sendMessage(
                    conversationId = convId,
                    content = trimmed,
                    clientMessageId = clientMessageId,
                    contextBookId = ctx?.bookId,
                    contextChapter = ctx?.chapterNumber,
                    contextVerse = ctx?.verseNumber,
                    contextTranslation = ctx?.translation,
                    contextVerseText = ctx?.verseText,
                    language = ctx?.language,
                    rewardNonce = rewardNonce
                ).collect { msg ->
                    _errorState.value = null
                    if (msg.role.equals("assistant", ignoreCase = true) && msg.content.isNotBlank()) {
                        lastAiReply = msg.content
                        lastAiRefs = msg.references
                    }
                }
                if (lastAiReply.isNotBlank()) {
                    val refKey = ctx?.let { "${it.bookId}:${it.chapterNumber}:${it.verseNumber}" }.orEmpty()
                    offlineAnswerEngine?.cachePublicAnswerIfSafe(
                        query = trimmed,
                        reply = lastAiReply,
                        references = lastAiRefs,
                        hasConversationHistory = hadHistory,
                        preferredLanguage = ctx?.language,
                        contextRef = refKey
                    )
                }
                lastRetryRewardNonce = null
                _responseCompletedEvent.tryEmit(Unit)
            } catch (e: AiAuthenticationException) {
                _pendingDraftQuestion.value = trimmed
                mapAndSetError(e)
                _navigateToAuthEvent.tryEmit(Unit)
            } catch (e: Exception) {
                // On offline / timeout / 429 / quota exhausted / provider outage, try Related Scripture fallback
                val fallbackHandled = (e is AiOfflineException ||
                    e is AiBackendUnreachableException ||
                    e is AiTimeoutException ||
                    e is AiRateLimitException ||
                    e is AiProviderQuotaException ||
                    e is AiProviderException ||
                    e is AiServerException) &&
                    trySaveRelatedScriptureFallback(trimmed)
                if (!fallbackHandled) {
                    mapAndSetError(e)
                }
            } finally {
                _isGenerating.value = false
                _enhancingMessageId.value = null
                isSubmitting = false
            }
        }
    }

    /**
     * Explicit user tap on `✨ Ask AI` underneath a locally retrieved answer.
     * - Prevents duplicate API calls from repeated taps.
     * - Uses ONLY Live AI quota (Free 3/day with voluntary rewarded ad + SSV, Pro 30/day ad-free).
     * - Preserves original local answer untouched and appends `AI_GENERATED` beneath it.
     */
    fun requestLiveAiEnhancement(localMessage: AiMessage) {
        if (!com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
            rewardGate.dismissConsent()
            rewardGate.showStatusMessage(LIVE_AI_DISABLED_MESSAGE)
            return
        }
        if (localMessage.role == "user") return
        if (localMessage.source == com.biblevault.app.core.offline.AnswerSource.AI_GENERATED ||
            localMessage.source == com.biblevault.app.core.offline.AnswerSource.BIBLE_STORY
        ) return
        if (_isGenerating.value || isSubmitting || isVerifyingReward.value || _enhancingMessageId.value != null) return
        if (enhancedLocalMessageIds.contains(localMessage.id)) {
            rewardGate.showStatusMessage("A deeper AI explanation has already been requested for this answer.")
            return
        }

        val currentList = _messages.value
        val msgIndex = currentList.indexOfFirst { it.id == localMessage.id }
        val originalQuestion = if (msgIndex > 0) {
            currentList.subList(0, msgIndex).lastOrNull { it.role == "user" }?.content
        } else {
            currentList.lastOrNull { it.role == "user" }?.content
        }?.trim().orEmpty()

        val ctx = _activeVerseContext.value
        val primaryRef = localMessage.references.firstOrNull()
        val refLabel = when {
            primaryRef != null && primaryRef.verseEnd != null -> "${primaryRef.bookId} ${primaryRef.chapter}:${primaryRef.verseStart}-${primaryRef.verseEnd}"
            primaryRef != null -> "${primaryRef.bookId} ${primaryRef.chapter}:${primaryRef.verseStart}"
            ctx != null -> "${ctx.bookDisplayName ?: ctx.bookId} ${ctx.chapterNumber}:${ctx.verseNumber}"
            else -> ""
        }
        val useTelugu = ctx?.language.equals("te", ignoreCase = true) ||
            originalQuestion.any { it in '\u0C00'..'\u0C7F' } ||
            originalQuestion.contains("telugu", ignoreCase = true) ||
            originalQuestion.contains("తెలుగు") ||
            localMessage.content.any { it in '\u0C00'..'\u0C7F' }

        val localSnippet = localMessage.content.trim().take(320)
        val enhancementPrompt = if (useTelugu) {
            buildString {
                if (originalQuestion.isNotBlank()) append("మూల ప్రశ్న: ").append(originalQuestion).append('\n')
                if (refLabel.isNotBlank()) append("బైబిల్ రిఫరెన్స్: ").append(refLabel).append('\n')
                if (localSnippet.isNotBlank()) append("స్థానిక సమాచారం (మళ్ళీ పునరావృతం చేయకండి): ").append(localSnippet).append('\n')
                append("చారిత్రక సందర్భం, లోతైన బైబిల్ అర్థం, ఆచరణాత్మక అన్వయం మరియు సంబంధిత క్రాస్-రిఫరెన్స్ వచనాలతో తెలుగులో వివరంగా వివరించండి.")
            }
        } else {
            buildString {
                if (originalQuestion.isNotBlank()) append("Original question: ").append(originalQuestion).append('\n')
                if (refLabel.isNotBlank()) append("Scripture reference: ").append(refLabel).append('\n')
                if (localSnippet.isNotBlank()) append("Local excerpt (do not repeat verbatim): ").append(localSnippet).append('\n')
                append("Provide a deeper, accurate biblical explanation covering historical context, meaning, practical application, and relevant cross-references.")
            }
        }

        // 1. Require authentication first so signed-out users see Sign In (not a misleading age error)
        if (authRepository.currentUser == null) {
            _pendingDraftQuestion.value = originalQuestion.ifBlank { enhancementPrompt }
            rewardGate.dismissConsent()
            rewardGate.showStatusMessage("Please sign in to use live AI. Your question has been saved.")
            _navigateToAuthEvent.tryEmit(Unit)
            return
        }

        // 2. Refresh server quota & age eligibility BEFORE showing any rewarded ad or age error
        _enhancingMessageId.value = localMessage.id
        viewModelScope.launch {
            val latestQuota = try {
                aiRepository.fetchDailyQuota() ?: rewardGate.dailyQuota.value
            } catch (_: Exception) {
                rewardGate.dailyQuota.value
            }
            if (latestQuota != rewardGate.dailyQuota.value) {
                rewardGate.updateDailyQuota(latestQuota)
            }

            val dbUnavailable = latestQuota.agePolicyStoreUnavailable ||
                latestQuota.aiAccessReason == "database_unavailable" ||
                latestQuota.ageEligibilityReason == "database_unavailable"
            if (dbUnavailable) {
                _enhancingMessageId.value = null
                rewardGate.dismissConsent()
                rewardGate.showStatusMessage("Age verification database is temporarily unavailable. No ad or quota is required.")
                return@launch
            }

            // Reconcile verification status directly against the fresh server quota payload
            // so stale client state can never display "Request 18+" when a request is already pending.
            val quotaStatus = com.biblevault.app.core.privacy.AgeVerificationStatus.fromStored(latestQuota.ageVerificationStatus)
            val verificationStatus = when {
                latestQuota.ageVerificationStatus.isNotBlank() &&
                    !latestQuota.ageVerificationStatus.equals("unverified", ignoreCase = true) -> quotaStatus
                else -> AgePolicyState.verificationStatus.value
            }

            val syncIssue = AgePolicyState.backendSyncIssue.value
            if (!syncIssue.isNullOrBlank() && !AgePolicyState.currentPolicy.allowAiAccess &&
                verificationStatus != com.biblevault.app.core.privacy.AgeVerificationStatus.PENDING_REVIEW
            ) {
                _enhancingMessageId.value = null
                rewardGate.dismissConsent()
                rewardGate.showStatusMessage(syncIssue)
                return@launch
            }

            // Check authenticated age-policy status INDEPENDENTLY of Gemini availability
            // so signed-in unverified/rejected users can still submit legitimate 18+ requests
            // even while LIVE_AI_ENABLED=false. Never shows rewarded ads while Gemini is disabled.
            val liveAiDisabledOnServer = latestQuota.liveAiEnabled == false || latestQuota.aiAccessReason == "live_ai_disabled"
            if (!AgePolicyState.currentPolicy.allowAiAccess) {
                _enhancingMessageId.value = null
                rewardGate.dismissConsent()
                val msg = when {
                    verificationStatus == com.biblevault.app.core.privacy.AgeVerificationStatus.PENDING_REVIEW && liveAiDisabledOnServer ->
                        "Your 18+ verification request is pending manual review. Live Gemini AI is also disabled on the server — no ad or quota is required."
                    verificationStatus == com.biblevault.app.core.privacy.AgeVerificationStatus.PENDING_REVIEW ->
                        "Your 18+ verification request is pending manual review. Local Scripture, Bible Q&A, and Stories remain available."
                    verificationStatus == com.biblevault.app.core.privacy.AgeVerificationStatus.REJECTED && liveAiDisabledOnServer ->
                        "Your previous 18+ verification request was not approved. Tap 'Request 18+' to submit a new request. Live Gemini AI is currently disabled on the server."
                    verificationStatus == com.biblevault.app.core.privacy.AgeVerificationStatus.REJECTED ->
                        "Your previous 18+ verification request was not approved. Tap 'Request 18+' to submit a new request for review. Local Scripture, Bible Q&A, and Stories remain available."
                    verificationStatus == com.biblevault.app.core.privacy.AgeVerificationStatus.REVOKED ||
                        AgePolicyState.declaredBand.value == com.biblevault.app.core.privacy.AgeBand.UNDER_13 ||
                        AgePolicyState.declaredBand.value == com.biblevault.app.core.privacy.AgeBand.AGE_13_15 ||
                        AgePolicyState.declaredBand.value == com.biblevault.app.core.privacy.AgeBand.AGE_16_17 ->
                        AgePolicyState.restrictionMessage()
                    liveAiDisabledOnServer ->
                        "Live Gemini AI is disabled on the server right now. Server-side age verification is still required — tap 'Request 18+' to submit your request early. No ad or quota is required."
                    else ->
                        AgePolicyState.restrictionMessage()
                }
                rewardGate.showStatusMessage(msg)
                return@launch
            }

            // User IS verified 18+ adult — now report Gemini/provider availability accurately without rewarded ads
            when (latestQuota.aiAccessReason) {
                "live_ai_disabled" -> {
                    _enhancingMessageId.value = null
                    rewardGate.dismissConsent()
                    rewardGate.showStatusMessage("Your 18+ adult status is verified. Live Gemini AI is currently disabled on the server — no ad or quota is required.")
                    return@launch
                }
                "provider_unavailable" -> {
                    _enhancingMessageId.value = null
                    rewardGate.dismissConsent()
                    rewardGate.showStatusMessage("Your 18+ adult status is verified, but Live Gemini AI is temporarily unavailable on the server. No ad or quota is required.")
                    return@launch
                }
                "capacity_exhausted" -> {
                    _enhancingMessageId.value = null
                    rewardGate.dismissConsent()
                    rewardGate.showStatusMessage("Live Gemini AI is temporarily at capacity. Your quota was not charged and no ad is required.")
                    return@launch
                }
            }

            if (!isProUser.value && !AgePolicyState.currentPolicy.allowAdsAtAll) {
                _enhancingMessageId.value = null
                rewardGate.dismissConsent()
                rewardGate.showStatusMessage("Free ad-supported live AI answers require advertising eligibility on this account. Upgrade to Pro for ad-free Ask AI.")
                return@launch
            }
            if (!latestQuota.providerAvailable) {
                _enhancingMessageId.value = null
                rewardGate.dismissConsent()
                rewardGate.showStatusMessage("Live Gemini AI is temporarily unavailable. No ad or quota is required.")
                return@launch
            }

            val authorizedPrompt = rewardGate.tryAcquireSubmission(
                content = enhancementPrompt,
                isBusy = _isGenerating.value || isSubmitting
            ) ?: run {
                // Free user consent dialog queued: retain target message ID until SSV completes or user cancels
                pendingEnhancementMessageId = if (rewardGate.pendingRewardedQuestion.value != null) localMessage.id else null
                _enhancingMessageId.value = null
                return@launch
            }

            pendingEnhancementMessageId = null
            enhancedLocalMessageIds.add(localMessage.id)
            _enhancingMessageId.value = localMessage.id
            executeSendMessage(
                trimmed = authorizedPrompt,
                clientMessageId = UUID.randomUUID().toString(),
                rewardNonce = null
            )
        }
    }

    private fun tryDispatchOfflineAnswer(trimmed: String): Boolean {
        val engine = offlineAnswerEngine ?: return false
        val ctx = _activeVerseContext.value
        val hasHistory = _messages.value.isNotEmpty()
        isSubmitting = true
        viewModelScope.launch {
            var handedOffToLiveAi = false
            try {
                // 1. Check Story intent BEFORE Q&A / live AI (crisis safety still runs first)
                val storiesRepo = storyRepository
                if (storiesRepo != null && !com.biblevault.app.core.offline.OfflineBibleQueryNormalizer.isCrisisQuery(trimmed)) {
                    val prefLang = if (ctx?.language.equals("te", ignoreCase = true) || trimmed.any { it in '\u0C00'..'\u0C7F' }) "te" else "en"
                    if (com.biblevault.app.core.stories.StoryMatcher.isStoryIntent(trimmed, activeStoryId != null)) {
                        val available = storiesRepo.loadAllStories()
                        val storyRoute = com.biblevault.app.core.stories.StoryMatcher.route(
                            query = trimmed,
                            stories = available,
                            activeStoryId = activeStoryId,
                            preferredLanguage = prefLang
                        )
                        val storyReply = formatStoryChatResponse(storyRoute, storiesRepo)
                        if (storyReply != null) {
                            persistOrDisplayLocalExchange(
                                userPrompt = trimmed,
                                assistantReply = storyReply.first,
                                references = storyReply.second,
                                source = storyReply.third
                            )
                            _errorState.value = null
                            rewardGate.emitQuestionDispatched(trimmed)
                            return@launch
                        }
                    }
                }

                // 2. Local Bible Q&A & direct Scripture lookup (draft entries enabled in DEBUG only;
                //    release builds strictly enforce approvedOnly = true).
                val refKey = ctx?.let { "${it.bookId}:${it.chapterNumber}:${it.verseNumber}" }.orEmpty()
                val resolved = engine.tryResolveBeforeNetwork(
                    query = trimmed,
                    preferredLanguage = ctx?.language,
                    hasConversationHistory = hasHistory,
                    approvedOnly = !com.biblevault.app.BuildConfig.DEBUG,
                    contextRef = refKey,
                    selectedBookId = ctx?.bookId,
                    selectedChapter = ctx?.chapterNumber,
                    selectedVerse = ctx?.verseNumber,
                    selectedVerseText = ctx?.verseText
                )
                if (resolved != null) {
                    persistOrDisplayLocalExchange(
                        userPrompt = trimmed,
                        assistantReply = resolved.reply,
                        references = resolved.references,
                        source = resolved.source
                    )
                    _errorState.value = null
                    rewardGate.emitQuestionDispatched(trimmed)
                    return@launch
                }

                // 3. LOCAL-FIRST: Never automatically call an external AI provider for normal questions.
                //    If no prepared answer matches, show related Scripture from the bundled Bible first.
                val related = engine.findRelatedScriptureFallback(
                    query = trimmed,
                    preferredLanguage = ctx?.language,
                    limit = 5
                )
                if (related != null) {
                    persistOrDisplayLocalExchange(
                        userPrompt = trimmed,
                        assistantReply = related.reply,
                        references = related.references,
                        source = related.source
                    )
                    _errorState.value = null
                    rewardGate.emitQuestionDispatched(trimmed)
                    return@launch
                }

                // 4. No local Scripture match — show honest local prompt.
                //    External live AI button is shown only when LIVE_AI_ENABLED=true.
                val useTe = ctx?.language.equals("te", ignoreCase = true) || trimmed.any { it in '\u0C00'..'\u0C7F' }
                val honestFallback = if (com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
                    if (useTe) {
                        "ఈ ప్రశ్నకు సిద్ధం చేసిన స్థానిక సమాధానం ప్రస్తుతం లేదు. లోతైన వివరణ కోసం క్రింది 'Ask AI' బటన్‌ను నొక్కండి లేదా ఖచ్చితమైన బైబిల్ వచన రిఫరెన్స్‌తో మళ్ళీ ప్రయత్నించండి."
                    } else {
                        "No prepared local answer was found for this question yet. Tap \"Ask AI\" below if you'd like a deeper live AI explanation, or try a specific Bible reference or topic."
                    }
                } else {
                    if (useTe) {
                        "ఈ ప్రశ్నకు సిద్ధం చేసిన స్థానిక సమాధానం ప్రస్తుతం లేదు. ఖచ్చితమైన బైబిల్ వచన రిఫరెన్స్ (ఉదా: యోహాను 3:16 లేదా కీర్తనలు 23) లేదా బైబిల్ అంశంతో మళ్ళీ ప్రయత్నించండి."
                    } else {
                        "No prepared local answer was found for this question yet. Try a specific Bible reference (for example, John 3:16 or Psalm 23) or a Bible topic."
                    }
                }
                persistOrDisplayLocalExchange(
                    userPrompt = trimmed,
                    assistantReply = honestFallback,
                    references = emptyList(),
                    source = com.biblevault.app.core.offline.AnswerSource.CLARIFICATION
                )
                _errorState.value = null
                rewardGate.emitQuestionDispatched(trimmed)
                return@launch
            } catch (_: Exception) {
                if (!handedOffToLiveAi) isSubmitting = false
            } finally {
                if (!handedOffToLiveAi && isSubmitting) isSubmitting = false
            }
        }
        return true
    }

    /**
     * Saves a zero-quota local exchange into UID-scoped Room history when authenticated,
     * or appends it safely in-memory when signed out (never leaks across accounts).
     */
    private suspend fun persistOrDisplayLocalExchange(
        userPrompt: String,
        assistantReply: String,
        references: List<com.biblevault.app.domain.model.BibleReference>,
        source: String
    ) {
        if (authRepository.currentUser != null) {
            var convId = _currentConversation.value?.id
            if (convId == null) {
                val newConv = aiRepository.createConversation(userPrompt.take(30) + "...")
                _currentConversation.value = newConv
                convId = newConv.id
                loadMessages(convId)
            }
            aiRepository.saveOfflineExchange(
                conversationId = convId,
                userPrompt = userPrompt,
                assistantReply = assistantReply,
                references = references,
                source = source
            )
        } else {
            val now = System.currentTimeMillis()
            val convId = _currentConversation.value?.id ?: "local_guest_session"
            _messages.value = _messages.value + listOf(
                AiMessage(
                    id = UUID.randomUUID().toString(),
                    conversationId = convId,
                    role = "user",
                    content = userPrompt,
                    references = emptyList(),
                    createdAt = now,
                    source = source
                ),
                AiMessage(
                    id = UUID.randomUUID().toString(),
                    conversationId = convId,
                    role = "assistant",
                    content = assistantReply,
                    references = references,
                    createdAt = now + 1L,
                    source = source
                )
            )
        }
    }

    private fun formatStoryChatResponse(
        route: com.biblevault.app.core.stories.StoryRouteResult,
        repo: com.biblevault.app.core.stories.StoryRepository
    ): Triple<String, List<com.biblevault.app.domain.model.BibleReference>, String>? {
        return when (route) {
            is com.biblevault.app.core.stories.StoryRouteResult.NotAStoryRequest -> null
            is com.biblevault.app.core.stories.StoryRouteResult.NoStoryFound -> {
                val msg = if (route.suggestedStories.isEmpty()) {
                    "Bible Stories are being reviewed and will appear in the Stories library soon. Tap Stories at the top to browse."
                } else {
                    "I couldn't find an exact story match. Try opening Stories at the top, or ask about:\n" +
                        route.suggestedStories.joinToString("\n") { "• ${it.localized(route.spec.language).title}" }
                }
                Triple(msg, emptyList(), com.biblevault.app.core.offline.AnswerSource.CLARIFICATION)
            }
            is com.biblevault.app.core.stories.StoryRouteResult.ClarificationNeeded -> {
                val msg = "Which Bible story did you mean?\n" +
                    route.options.mapIndexed { i, s -> "${i + 1}. ${s.localized(route.spec.language).title}" }.joinToString("\n")
                Triple(msg, emptyList(), com.biblevault.app.core.offline.AnswerSource.CLARIFICATION)
            }
            is com.biblevault.app.core.stories.StoryRouteResult.Matched -> {
                val s = route.story
                activeStoryId = s.id
                val lang = route.spec.language
                val content = s.localized(lang)
                val ref = listOf(com.biblevault.app.domain.model.BibleReference(s.bookId, s.chapter, s.verseStart, s.verseEnd))
                if (!repo.isStoryUnlockedForCurrentUser(s.id)) {
                    val lockedMsg = "${content.title} (${s.referenceLabel(lang)})\n\n${content.intro}\n\nOpen the Stories button at the top to unlock and read the full story, narrator mode, drama script, prayer, and quiz."
                    return Triple(lockedMsg, ref, com.biblevault.app.core.offline.AnswerSource.BIBLE_STORY)
                }
                val text = when (route.spec.format) {
                    com.biblevault.app.core.stories.StoryOutputFormat.SHORT -> "${content.title}\n\n${content.shortStory}"
                    com.biblevault.app.core.stories.StoryOutputFormat.MORAL -> "${content.title} — Moral of the Story\n\n${content.moral}\n\nLife Application: ${content.lifeApplication}"
                    com.biblevault.app.core.stories.StoryOutputFormat.PRAYER -> "${content.title} — Prayer\n\n${content.prayer}"
                    com.biblevault.app.core.stories.StoryOutputFormat.QUIZ -> {
                        "${content.title} — Quiz\n\n" + content.quiz.mapIndexed { i, q ->
                            "${i + 1}. ${q.question}\n" + q.options.mapIndexed { oi, o -> "   ${'A' + oi}) $o" }.joinToString("\n")
                        }.joinToString("\n\n")
                    }
                    com.biblevault.app.core.stories.StoryOutputFormat.NARRATOR -> {
                        val n = route.spec.narratorCount ?: 2
                        "${content.title} (Narrator Mode — $n)\n\n" + s.distributeNarrators(lang, n).joinToString("\n\n") { (num, p) -> "Narrator $num: $p" }
                    }
                    com.biblevault.app.core.stories.StoryOutputFormat.DRAMA -> {
                        "${content.title} — Drama Script\nCharacters: ${s.characters.joinToString(", ")}\n\n" +
                            content.scenes.joinToString("\n\n") { sc ->
                                "Scene ${sc.sceneNumber}: ${sc.title}\nNarrator: ${sc.narration}" +
                                    if (sc.dialogues.isNotEmpty()) "\n" + sc.dialogues.joinToString("\n") { d -> "${d.speaker}: \"${d.line}\"" } else ""
                            } + "\n\nMoral: ${content.moral}\nPrayer: ${content.prayer}"
                    }
                    com.biblevault.app.core.stories.StoryOutputFormat.LISTEN,
                    com.biblevault.app.core.stories.StoryOutputFormat.FULL -> {
                        "${content.title} (${s.referenceLabel(lang)})\n\n${content.fullStory}\n\nMoral of the Story: ${content.moral}\n\nPrayer: ${content.prayer}"
                    }
                }
                Triple(text + "\n\nTap Stories at the top for Read Full Story, Voice Reading & Quiz.", ref, com.biblevault.app.core.offline.AnswerSource.BIBLE_STORY)
            }
        }
    }

    private suspend fun trySaveRelatedScriptureFallback(trimmed: String): Boolean {
        val engine = offlineAnswerEngine ?: return false
        val convId = _currentConversation.value?.id ?: return false
        val fallback = engine.findRelatedScriptureFallback(
            query = trimmed,
            preferredLanguage = _activeVerseContext.value?.language
        ) ?: return false
        aiRepository.saveOfflineExchange(
            conversationId = convId,
            userPrompt = trimmed,
            assistantReply = fallback.reply,
            references = fallback.references,
            source = fallback.source
        )
        _errorState.value = null
        return true
    }

    /**
     * Retry the failed request WITHOUT inserting another duplicate user message
     * and reusing the released bound reward nonce when applicable.
     */
    fun retryLast() {
        if (!com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
            rewardGate.showStatusMessage(LIVE_AI_DISABLED_MESSAGE)
            return
        }
        if (!AgePolicyState.currentPolicy.allowAiAccess) {
            _errorState.value = AiErrorState.ResponseError(
                title = "Live AI Unavailable",
                message = AgePolicyState.restrictionMessage()
            )
            return
        }
        if (authRepository.currentUser == null) {
            _errorState.value = AiErrorState.Authentication("Please sign in again to retry your question.")
            _navigateToAuthEvent.tryEmit(Unit)
            return
        }
        val convId = _currentConversation.value?.id ?: return
        if (_isGenerating.value || isSubmitting) return

        aiVoiceSpeaker.stop()
        isSubmitting = true
        val retryNonce = lastRetryRewardNonce
        viewModelScope.launch {
            _isGenerating.value = true
            _errorState.value = null

            try {
                aiRepository.retryMessage(convId, rewardNonce = retryNonce).collect {
                    _errorState.value = null
                }
                lastRetryRewardNonce = null
                _responseCompletedEvent.tryEmit(Unit)
            } catch (e: AiAuthenticationException) {
                val lastUserText = _messages.value.lastOrNull { it.role == "user" }?.content
                if (!lastUserText.isNullOrBlank()) {
                    _pendingDraftQuestion.value = lastUserText
                }
                mapAndSetError(e)
                _navigateToAuthEvent.tryEmit(Unit)
            } catch (e: Exception) {
                mapAndSetError(e)
            } finally {
                _isGenerating.value = false
                isSubmitting = false
            }
        }
    }

    private fun mapAndSetError(e: Throwable) {
        _errorState.value = when (e) {
            is AiOfflineException ->
                AiErrorState.Offline(message = e.message ?: "No internet connection.")
            is AiTlsException ->
                AiErrorState.TlsError(message = e.message ?: "Secure HTTPS connection could not be established.")
            is AiBackendDnsException ->
                AiErrorState.BackendUnreachable(title = "DNS Error", message = e.message ?: "Can't resolve server hostname.")
            is AiBackendUnreachableException ->
                AiErrorState.BackendUnreachable(title = "Server Unreachable", message = e.message ?: "Unable to connect to the BibleNova AI server. Please tap Retry.")
            is AiNetworkException ->
                AiErrorState.BackendUnreachable(title = "Network Error", message = e.message ?: "Network request failed.")
            is AiServerException ->
                AiErrorState.ServerError(message = e.message ?: "Server error (HTTP 500).")
            is AiBackendNotConfiguredException ->
                AiErrorState.Configuration(message = e.message ?: "Production backend URL is not configured.")
            is AiConfigurationException ->
                AiErrorState.Configuration(message = e.message ?: "Bible AI configuration is incomplete.")
            is AiAppCheckException ->
                AiErrorState.AppCheckFailed(message = e.message ?: "App integrity verification failed. Please try again.")
            is AiTimeoutException ->
                AiErrorState.Timeout(message = e.message ?: "Server timeout.")
            is AiDailyLimitException ->
                AiErrorState.DailyLimitReached(message = e.message ?: "You have reached your daily AI answer limit.")
            is AiRewardVerificationException ->
                AiErrorState.RewardVerification(message = e.message ?: "Please watch an ad to unlock this AI answer.")
            is AiProviderQuotaException ->
                AiErrorState.ProviderCapacity(message = e.message ?: "BibleNova AI is temporarily at capacity. Your daily quota was not charged.")
            is AiRateLimitException ->
                AiErrorState.RateLimit(message = e.message ?: "Rate limit hit. Wait a moment.")
            is AiAuthenticationException ->
                AiErrorState.Authentication(message = e.message ?: "Bible AI authentication needs attention.")
            is AiPermissionException ->
                AiErrorState.Authentication(message = e.message ?: "Bible AI service access is restricted.")
            is AiProviderException, is AiServiceException ->
                AiErrorState.ProviderError(message = e.message ?: "AI keys overloaded or provider down.")
            is AiModelException ->
                AiErrorState.ProviderError(message = e.message ?: "AI model unavailable.")
            is AiSafetyBlockedException ->
                AiErrorState.SafetyBlocked(message = e.message ?: "This question was filtered by safety policies.")
            is AiResponseException ->
                AiErrorState.ResponseError(message = e.message ?: "Bible AI returned an unexpected response.")
            else ->
                AiErrorState.Unknown(message = e.message ?: "Unknown error: ${e.javaClass.simpleName}")
        }
    }

    fun clearError() {
        _errorState.value = null
    }

    fun resetConversation() {
        aiVoiceSpeaker.stop()
        clearSessionChatState()
        _errorState.value = null
    }

    fun deleteCurrentConversation() {
        val convId = _currentConversation.value?.id
        if (convId != null) {
            viewModelScope.launch {
                aiRepository.deleteConversation(convId)
                resetConversation()
            }
        } else {
            resetConversation()
        }
    }

    private val _isSubmittingReport = MutableStateFlow(false)
    val isSubmittingReport: StateFlow<Boolean> = _isSubmittingReport.asStateFlow()

    fun submitAiReport(
        messageId: String,
        reason: String,
        details: String,
        responseSnippet: String,
        onResult: (Result<String>) -> Unit
    ) {
        if (_isSubmittingReport.value) return
        if (authRepository.currentUser == null) {
            onResult(Result.failure(AiAuthenticationException("Please sign in to submit a report.")))
            _navigateToAuthEvent.tryEmit(Unit)
            return
        }
        val relatedQuery = _messages.value
            .lastOrNull { it.role == "user" }
            ?.content
            .orEmpty()

        _isSubmittingReport.value = true
        viewModelScope.launch {
            try {
                val res = aiRepository.submitAiReport(
                    messageId = messageId,
                    reason = reason,
                    details = details,
                    query = relatedQuery,
                    responseSnippet = responseSnippet
                )
                onResult(res)
            } finally {
                _isSubmittingReport.value = false
            }
        }
    }

    fun speakAiResponse(messageId: String, content: String) {
        aiVoiceSpeaker.speakResponse(messageId, content)
    }

    fun pauseAiSpeech() {
        aiVoiceSpeaker.pause()
    }

    fun resumeAiSpeech() {
        aiVoiceSpeaker.resume()
    }

    fun stopAiSpeech() {
        aiVoiceSpeaker.stop()
    }

    fun clearVoiceError() {
        aiVoiceSpeaker.clearError()
    }

    override fun onCleared() {
        super.onCleared()
        aiVoiceSpeaker.release()
    }

    companion object {
        const val LIVE_AI_DISABLED_MESSAGE =
            "Live AI explanations are temporarily unavailable in this release. Prepared Bible answers, Scripture reading, and Bible Stories remain available."
    }
}

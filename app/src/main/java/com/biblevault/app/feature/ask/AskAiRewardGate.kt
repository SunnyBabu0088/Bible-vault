package com.biblevault.app.feature.ask

import com.biblevault.app.core.billing.SubscriptionEntitlementManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure state machine governing Ask AI rewarded-ad gating for Free users vs direct Pro access.
 * Ensures:
 * - Free user questions are held pending until the user explicitly watches a rewarded ad.
 * - Exactly 1 AI answer is granted per confirmed reward callback (duplicate grant IDs ignored).
 * - Ad skip/failure/unavailable never grants an unlock or submits a question.
 * - Active Pro subscribers always bypass the rewarded-ad gate.
 */
class AskAiRewardGate(
    private val entitlementManager: SubscriptionEntitlementManager
) {
    private val _pendingRewardedQuestion = MutableStateFlow<String?>(null)
    val pendingRewardedQuestion: StateFlow<String?> = _pendingRewardedQuestion.asStateFlow()

    private val _rewardedAdStatusMessage = MutableStateFlow<String?>(null)
    val rewardedAdStatusMessage: StateFlow<String?> = _rewardedAdStatusMessage.asStateFlow()

    private val _dailyQuota = MutableStateFlow(
        DailyQuotaStatus.defaultForTier(entitlementManager.hasActiveProAccess())
    )
    val dailyQuota: StateFlow<DailyQuotaStatus> = _dailyQuota.asStateFlow()

    private val _isVerifyingReward = MutableStateFlow(false)
    val isVerifyingReward: StateFlow<Boolean> = _isVerifyingReward.asStateFlow()

    private val _questionDispatchedEvent = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val questionDispatchedEvent: SharedFlow<String> = _questionDispatchedEvent.asSharedFlow()

    fun emitQuestionDispatched(prompt: String) {
        _questionDispatchedEvent.tryEmit(prompt)
    }

    private val unlockedAnswerAllowance = AtomicInteger(0)
    private val processedRewardGrantIds = Collections.synchronizedSet(mutableSetOf<String>())

    fun updateDailyQuota(status: DailyQuotaStatus) {
        _dailyQuota.value = status
    }

    fun isDailyLimitReached(nowMillis: Long = System.currentTimeMillis()): Boolean {
        return _dailyQuota.value.isLimitReached(nowMillis)
    }

    fun setVerifyingReward(verifying: Boolean) {
        _isVerifyingReward.value = verifying
    }

    fun showStatusMessage(message: String) {
        _rewardedAdStatusMessage.value = message
    }

    /**
     * Checks whether [content] can be sent immediately.
     * Returns the trimmed prompt if allowed (Pro user under daily limit, or holding a single-use reward),
     * or null if blocked by daily limit or queued in [pendingRewardedQuestion] awaiting ad consent.
     */
    fun tryAcquireSubmission(
        content: String,
        isBusy: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): String? {
        val trimmed = content.trim()
        if (trimmed.isBlank() || isBusy || _isVerifyingReward.value) return null

        if (_dailyQuota.value.isLimitReached(nowMillis)) {
            _pendingRewardedQuestion.value = null
            _rewardedAdStatusMessage.value = buildLimitReachedMessage(nowMillis)
            return null
        }

        if (!entitlementManager.canBypassAiRewardedAd(nowMillis)) {
            val consumedReward = unlockedAnswerAllowance.compareAndSet(1, 0)
            if (!consumedReward) {
                _pendingRewardedQuestion.value = trimmed
                return null
            }
        }

        _questionDispatchedEvent.tryEmit(trimmed)
        return trimmed
    }

    /**
     * Called only when AdMob confirms the user earned the reward (and SSV verifies it when server-enabled).
     * Deduplicates duplicate callbacks using [rewardGrantId] and returns the question to execute once.
     */
    fun onRewardEarned(
        rewardGrantId: String = UUID.randomUUID().toString(),
        isBusy: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): String? {
        if (!processedRewardGrantIds.add(rewardGrantId)) {
            return null
        }
        val prompt = _pendingRewardedQuestion.value?.trim()
        _pendingRewardedQuestion.value = null
        if (prompt.isNullOrBlank() || isBusy || _dailyQuota.value.isLimitReached(nowMillis)) {
            return null
        }
        unlockedAnswerAllowance.compareAndSet(0, 1)
        return if (unlockedAnswerAllowance.compareAndSet(1, 0)) {
            _questionDispatchedEvent.tryEmit(prompt)
            prompt
        } else {
            null
        }
    }

    fun dismissConsent() {
        _pendingRewardedQuestion.value = null
        _isVerifyingReward.value = false
    }

    fun onAdDismissedWithoutReward() {
        _pendingRewardedQuestion.value = null
        _isVerifyingReward.value = false
        _rewardedAdStatusMessage.value = SKIPPED_MESSAGE
    }

    fun onAdUnavailable() {
        _pendingRewardedQuestion.value = null
        _isVerifyingReward.value = false
        _rewardedAdStatusMessage.value = UNAVAILABLE_MESSAGE
    }

    fun onVerificationPending() {
        _pendingRewardedQuestion.value = null
        _isVerifyingReward.value = false
        _rewardedAdStatusMessage.value = VERIFICATION_PENDING_MESSAGE
    }

    fun onVerificationUnavailable() {
        _pendingRewardedQuestion.value = null
        _isVerifyingReward.value = false
        _rewardedAdStatusMessage.value = VERIFICATION_UNAVAILABLE_MESSAGE
    }

    fun clearStatusMessage() {
        _rewardedAdStatusMessage.value = null
    }

    fun remainingAllowanceForTesting(): Int = unlockedAnswerAllowance.get()

    private fun buildLimitReachedMessage(nowMillis: Long): String {
        val quota = _dailyQuota.value
        val countdown = quota.formattedTimeUntilReset(nowMillis)
        val localReset = quota.formattedLocalResetTime()
        return if (entitlementManager.canBypassAiRewardedAd(nowMillis)) {
            "Daily Pro limit reached (${quota.limit}/${quota.limit}). Resets in $countdown ($localReset)."
        } else {
            "Daily limit reached (${quota.limit}/${quota.limit}). Resets in $countdown ($localReset). Upgrade to Pro for 30 answers/day."
        }
    }

    companion object {
        const val CONSENT_PROMPT = "Watch an ad to unlock 1 AI answer."
        const val UNAVAILABLE_MESSAGE = "Ad is currently unavailable. Please try again later."
        const val SKIPPED_MESSAGE = "Watch the full ad to unlock your AI answer. Please try again."
        const val VERIFICATION_PENDING_MESSAGE = "Reward verification is still pending. Please wait a moment and try again."
        const val VERIFICATION_UNAVAILABLE_MESSAGE = "Ad reward verification is not yet configured on the server. Please try again later."
    }
}

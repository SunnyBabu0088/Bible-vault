package com.biblevault.app.feature.ask

import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.core.billing.BillingConstants
import com.biblevault.app.core.billing.SubscriptionEntitlementManager
import com.biblevault.app.core.billing.SubscriptionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class DailyQuotaAndRewardGateTest {

    private lateinit var entitlementManager: SubscriptionEntitlementManager
    private lateinit var rewardGate: AskAiRewardGate

    private val baseNow = Instant.parse("2026-12-21T10:00:00Z").toEpochMilli()
    private val nextResetUtc = Instant.parse("2026-12-22T00:00:00Z").toEpochMilli()

    @Before
    fun setUp() {
        AdManager.resetForTesting()
        entitlementManager = SubscriptionEntitlementManager()
        rewardGate = AskAiRewardGate(entitlementManager)
    }

    @Test
    fun freeDailyLimit_blocksSubmissionsAt3Of3AndResetsAtMidnightUtc() {
        rewardGate.updateDailyQuota(
            DailyQuotaStatus(
                tier = "FREE",
                limit = 3,
                used = 3,
                remaining = 0,
                resetAtMillis = nextResetUtc,
                requiresRewardedAd = true
            )
        )

        val blocked = rewardGate.tryAcquireSubmission("Explain John 3:16", isBusy = false, nowMillis = baseNow)
        assertNull("Free user at 3/3 must be blocked", blocked)
        assertNull("Should NOT show rewarded ad consent when daily limit is reached", rewardGate.pendingRewardedQuestion.value)
        assertNotNull(rewardGate.rewardedAdStatusMessage.value)
        assertTrue(rewardGate.rewardedAdStatusMessage.value!!.contains("3/3"))

        // After midnight UTC passes, limit rolls over cleanly
        val afterReset = nextResetUtc + 1_000L
        assertFalse(rewardGate.dailyQuota.value.isLimitReached(afterReset))
        assertEquals(3, rewardGate.dailyQuota.value.effectiveRemaining(afterReset))
    }

    @Test
    fun proDailyLimit_allowsUpTo30WithoutAdsAndBlocksAt30Of30() {
        entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-pro-quota-123456",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = baseNow + 30L * 24 * 60 * 60 * 1000,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = baseNow
        )

        rewardGate.updateDailyQuota(
            DailyQuotaStatus(
                tier = "PRO",
                limit = 30,
                used = 29,
                remaining = 1,
                resetAtMillis = nextResetUtc,
                requiresRewardedAd = false
            )
        )
        val allowed = rewardGate.tryAcquireSubmission("Deep study of Psalm 119", isBusy = false, nowMillis = baseNow)
        assertEquals("Deep study of Psalm 119", allowed)
        assertNull("Pro subscriber must never see rewarded consent dialog", rewardGate.pendingRewardedQuestion.value)
        assertTrue(AdManager.isProUser)

        rewardGate.updateDailyQuota(
            DailyQuotaStatus(
                tier = "PRO",
                limit = 30,
                used = 30,
                remaining = 0,
                resetAtMillis = nextResetUtc,
                requiresRewardedAd = false
            )
        )
        val blocked = rewardGate.tryAcquireSubmission("Question 31", isBusy = false, nowMillis = baseNow)
        assertNull("Pro user at 30/30 must be blocked", blocked)
        assertTrue(rewardGate.rewardedAdStatusMessage.value!!.contains("30/30"))
        assertFalse("Pro limit message must not ask user to upgrade", rewardGate.rewardedAdStatusMessage.value!!.contains("Upgrade"))
    }

    @Test
    fun skippedUnavailablePendingAndUnconfiguredSsv_neverGrantAnswersAndShowRetryMessage() {
        assertNull(rewardGate.tryAcquireSubmission("Explain Romans 8", isBusy = false, nowMillis = baseNow))
        rewardGate.onAdDismissedWithoutReward()
        assertEquals(AskAiRewardGate.SKIPPED_MESSAGE, rewardGate.rewardedAdStatusMessage.value)
        assertNull(rewardGate.pendingRewardedQuestion.value)
        assertEquals(0, rewardGate.remainingAllowanceForTesting())

        assertNull(rewardGate.tryAcquireSubmission("Explain Romans 8", isBusy = false, nowMillis = baseNow))
        rewardGate.onVerificationPending()
        assertEquals(AskAiRewardGate.VERIFICATION_PENDING_MESSAGE, rewardGate.rewardedAdStatusMessage.value)
        assertNull(rewardGate.pendingRewardedQuestion.value)
        assertEquals(0, rewardGate.remainingAllowanceForTesting())

        assertNull(rewardGate.tryAcquireSubmission("Explain Romans 8", isBusy = false, nowMillis = baseNow))
        rewardGate.onVerificationUnavailable()
        assertEquals(AskAiRewardGate.VERIFICATION_UNAVAILABLE_MESSAGE, rewardGate.rewardedAdStatusMessage.value)
        assertNull(rewardGate.pendingRewardedQuestion.value)
        assertEquals(0, rewardGate.remainingAllowanceForTesting())
    }

    @Test
    fun localResetTimeFormatting_convertsUtcMidnightToUserTimezone() {
        val quota = DailyQuotaStatus(
            tier = "FREE",
            limit = 3,
            used = 3,
            remaining = 0,
            resetAtMillis = nextResetUtc
        )
        val istTime = quota.formattedLocalResetTime(ZoneId.of("Asia/Kolkata"), Locale.US)
        assertEquals("5:30 AM", istTime)
        val countdown = quota.formattedTimeUntilReset(baseNow)
        assertEquals("14h", countdown)
    }

    @Test
    fun prepaidActiveStaysProAdFree_andRevertsToRewardedGateImmediatelyOnExpiry() {
        val expiry = baseNow + 60_000L
        val state = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-prepaid-quota-123456",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = expiry,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = baseNow
        )
        assertEquals(SubscriptionStatus.ACTIVE, state.status)
        assertTrue(entitlementManager.canBypassAiRewardedAd(baseNow))
        assertTrue(AdManager.isProUser)

        // After expiry, user must watch a rewarded ad again and ads re-enable
        assertFalse(entitlementManager.canBypassAiRewardedAd(expiry + 1_000L))
        assertEquals(SubscriptionStatus.EXPIRED, entitlementManager.entitlementState.value.status)
        assertFalse(AdManager.isProUser)

        val gatedAfterExpiry = rewardGate.tryAcquireSubmission("Question after expiry", isBusy = false, nowMillis = expiry + 1_000L)
        assertNull("Expired prepaid user must be gated behind rewarded ad", gatedAfterExpiry)
        assertEquals("Question after expiry", rewardGate.pendingRewardedQuestion.value)
    }
}

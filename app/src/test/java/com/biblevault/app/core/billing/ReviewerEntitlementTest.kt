package com.biblevault.app.core.billing

import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.feature.ask.AskAiRewardGate
import com.biblevault.app.feature.ask.DailyQuotaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ReviewerEntitlementTest {

    @Before
    fun setUp() {
        AdManager.resetForTesting()
    }

    @Test
    fun serverVerifiedReviewerEntitlement_grantsAllProFeaturesWithoutFakePurchaseOrAds() {
        val manager = SubscriptionEntitlementManager()
        val now = System.currentTimeMillis()
        val tenYearsLater = now + 10L * 365 * 24 * 60 * 60 * 1000

        val state = manager.applyServerVerifiedReviewerEntitlement(now)

        assertTrue(state.isPro)
        assertTrue(state.isReviewerAccess)
        assertEquals(VerificationSource.REVIEWER_SERVER, state.verificationSource)
        assertEquals(SubscriptionStatus.ACTIVE, state.status)
        assertNull(state.purchaseToken)
        assertNull(state.productId)
        assertNull(state.expiryTimeMillis)

        // All Pro capabilities unlocked and non-expiring
        assertTrue(manager.hasActiveProAccess(tenYearsLater))
        assertTrue(manager.isAdFree(tenYearsLater))
        assertTrue(manager.canUseManualBackup(tenYearsLater))
        assertTrue(manager.canBypassAiRewardedAd(tenYearsLater))
        assertNull(manager.getActivePriorityCredentials(tenYearsLater))

        // Rewarded, native, and interstitial ads suppressed globally
        assertTrue(AdManager.isProUser)
        assertFalse(AdManager.canShowInterstitial())

        // Ask AI gate bypasses rewarded ad consent for reviewer
        val gate = AskAiRewardGate(manager)
        gate.updateDailyQuota(
            DailyQuotaStatus(
                tier = "PRO",
                limit = 30,
                used = 0,
                remaining = 30,
                requiresRewardedAd = false,
                entitlementSource = "REVIEWER",
                isReviewerAccess = true
            )
        )
        val dispatched = gate.tryAcquireSubmission("Explain Psalm 23", isBusy = false)
        assertEquals("Explain Psalm 23", dispatched)
        assertNull(gate.pendingRewardedQuestion.value)
    }

    @Test
    fun signOutAndSwitchToUnrelatedAccount_clearsReviewerAccessAndRestoresAds() {
        val manager = SubscriptionEntitlementManager()
        manager.applyServerVerifiedReviewerEntitlement()
        assertTrue(manager.hasActiveProAccess())
        assertTrue(AdManager.isProUser)

        // Sign out clears runtime reviewer Pro immediately
        manager.clearForSignedOutSession()
        assertFalse(manager.hasActiveProAccess())
        assertFalse(manager.entitlementState.value.isReviewerAccess)
        assertFalse(AdManager.isProUser)
        assertFalse(manager.canUseManualBackup())
        assertFalse(manager.canBypassAiRewardedAd())

        // Re-login as reviewer restores reviewer access cleanly
        manager.applyServerVerifiedReviewerEntitlement()
        assertTrue(manager.hasActiveProAccess())
        assertTrue(AdManager.isProUser)

        // Switching directly to an unrelated account clears reviewer access
        manager.clearReviewerAccessIfActive()
        assertFalse(manager.hasActiveProAccess())
        assertFalse(manager.entitlementState.value.isReviewerAccess)
        assertFalse(AdManager.isProUser)
    }

    @Test
    fun clearReviewerAccessIfActive_preservesLegitimatePlaySubscription() {
        val manager = SubscriptionEntitlementManager()
        val now = System.currentTimeMillis()
        val nextMonth = now + 30L * 24 * 60 * 60 * 1000

        manager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "real-play-token-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = nextMonth,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        manager.clearReviewerAccessIfActive(now)
        assertTrue(manager.hasActiveProAccess(now))
        assertEquals(VerificationSource.PLAY_LIVE_API, manager.entitlementState.value.verificationSource)
        assertFalse(manager.entitlementState.value.isReviewerAccess)
    }

    @Test
    fun persistedSnapshot_neverGrantsReviewerAccessFromDiskAlone() {
        val manager = SubscriptionEntitlementManager()
        manager.hydrateFromPersistedSnapshot(
            statusName = "ACTIVE",
            productId = null,
            expiryTimeMillis = null,
            tokenHash = null
        )
        assertFalse(manager.hasActiveProAccess())
        assertFalse(manager.entitlementState.value.isReviewerAccess)
        assertFalse(AdManager.isProUser)
    }
}

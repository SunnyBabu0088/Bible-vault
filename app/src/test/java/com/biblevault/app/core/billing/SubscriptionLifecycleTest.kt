package com.biblevault.app.core.billing

import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.feature.ask.AskAiRewardGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Comprehensive JVM unit tests verifying subscription entitlements, lifecycle transitions,
 * Play Billing plan contracts, ad suppression, and the Free-user Ask AI rewarded-ad gate.
 */
class SubscriptionLifecycleTest {

    private lateinit var entitlementManager: SubscriptionEntitlementManager
    private lateinit var rewardGate: AskAiRewardGate

    private val now = System.currentTimeMillis()
    private val oneMonthLater = now + 30L * 24 * 60 * 60 * 1000
    private val sixMonthsLater = now + 180L * 24 * 60 * 60 * 1000
    private val oneYearLater = now + 365L * 24 * 60 * 60 * 1000

    @Before
    fun setUp() {
        AdManager.resetForTesting()
        entitlementManager = SubscriptionEntitlementManager()
        rewardGate = AskAiRewardGate(entitlementManager)
    }

    @Test
    fun scenario01_freeUserOpeningAskAiRequiresRewardedAdConsent() {
        val immediateSubmission = rewardGate.tryAcquireSubmission("What does John 3:16 mean?", isBusy = false)
        assertNull("Free user must NOT submit directly to AI API", immediateSubmission)
        assertEquals("What does John 3:16 mean?", rewardGate.pendingRewardedQuestion.value)
        assertEquals("Watch an ad to unlock 1 AI answer.", AskAiRewardGate.CONSENT_PROMPT)
        assertEquals(0, rewardGate.remainingAllowanceForTesting())
    }

    @Test
    fun scenario02_freeUserWatchingAdUnlocksExactlyOneAnswer() {
        assertNull(rewardGate.tryAcquireSubmission("Explain Psalm 23", isBusy = false))

        val unlockedPrompt = rewardGate.onRewardEarned(rewardGrantId = "grant-1", isBusy = false)
        assertEquals("Explain Psalm 23", unlockedPrompt)
        assertNull(rewardGate.pendingRewardedQuestion.value)
        assertEquals(0, rewardGate.remainingAllowanceForTesting())

        // Second question from Free user still requires another explicit rewarded ad watch
        val secondAttempt = rewardGate.tryAcquireSubmission("Explain Romans 8", isBusy = false)
        assertNull("Reward must grant strictly 1 AI answer", secondAttempt)
        assertEquals("Explain Romans 8", rewardGate.pendingRewardedQuestion.value)
    }

    @Test
    fun scenario03_adSkippedWithoutRewardGrantsNoAiAnswer() {
        assertNull(rewardGate.tryAcquireSubmission("Who wrote Hebrews?", isBusy = false))

        rewardGate.onAdDismissedWithoutReward()

        assertNull(rewardGate.pendingRewardedQuestion.value)
        assertEquals(0, rewardGate.remainingAllowanceForTesting())
        // Re-submitting still blocks free submission without reward
        assertNull(rewardGate.tryAcquireSubmission("Who wrote Hebrews?", isBusy = false))
    }

    @Test
    fun scenario04_adUnavailableShowsMessageAndGrantsNoUnlock() {
        assertNull(rewardGate.tryAcquireSubmission("Explain Genesis 1:1", isBusy = false))

        rewardGate.onAdUnavailable()

        assertNull(rewardGate.pendingRewardedQuestion.value)
        assertEquals("Ad is currently unavailable. Please try again later.", rewardGate.rewardedAdStatusMessage.value)
        assertEquals(0, rewardGate.remainingAllowanceForTesting())
    }

    @Test
    fun scenario05_duplicateRewardCallbackIsIgnored() {
        assertNull(rewardGate.tryAcquireSubmission("Explain Matthew 5", isBusy = false))

        val firstGrant = rewardGate.onRewardEarned(rewardGrantId = "same-grant-id", isBusy = false)
        assertEquals("Explain Matthew 5", firstGrant)

        // Duplicate SDK callback with same grant ID while another prompt exists
        assertNull(rewardGate.tryAcquireSubmission("Second prompt", isBusy = false))
        val duplicateGrant = rewardGate.onRewardEarned(rewardGrantId = "same-grant-id", isBusy = false)
        assertNull("Duplicate reward callback must be rejected", duplicateGrant)
    }

    @Test
    fun scenario06_monthlyPurchaseActivatesVerifiedProEntitlement() {
        val state = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-monthly-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        assertTrue(state.isPro)
        assertEquals(SubscriptionStatus.ACTIVE, state.status)
        assertEquals(BillingConstants.PRODUCT_ID_1_MONTH, state.productId)
        assertTrue(entitlementManager.canUseManualBackup(now))
        assertTrue(entitlementManager.isAdFree(now))
        assertNotNull(entitlementManager.getActivePriorityCredentials(now))
    }

    @Test
    fun scenario07_sixMonthPurchaseActivatesVerifiedProEntitlement() {
        val state = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_6_MONTHS,
            purchaseToken = "tok-six-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = sixMonthsLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        assertTrue(state.isPro)
        assertEquals(SubscriptionStatus.ACTIVE, state.status)
        assertEquals(BillingConstants.PRODUCT_ID_6_MONTHS, state.productId)
    }

    @Test
    fun scenario08_annualPurchaseActivatesVerifiedProEntitlement() {
        val state = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_12_MONTHS,
            purchaseToken = "tok-yearly-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneYearLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        assertTrue(state.isPro)
        assertEquals(SubscriptionStatus.ACTIVE, state.status)
        assertEquals(BillingConstants.PRODUCT_ID_12_MONTHS, state.productId)
    }

    @Test
    fun scenario09_pendingPurchaseDoesNotGrantProAccess() {
        val state = entitlementManager.markPendingPurchase(BillingConstants.PRODUCT_ID_1_MONTH, nowMillis = now)

        assertFalse("Pending purchase must NOT unlock Pro prematurely", state.isPro)
        assertTrue(state.isPending)
        assertEquals(SubscriptionStatus.PENDING, state.status)
        assertFalse(entitlementManager.canUseManualBackup(now))
        assertFalse(entitlementManager.canBypassAiRewardedAd(now))
        assertFalse(AdManager.isProUser)
    }

    @Test
    fun scenario10_cancelledSubscriptionRetainsProUntilActualExpiry() {
        val state = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-canceled-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_CANCELED",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = true,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        assertTrue("Cancelled subscription must remain Pro until expiry", state.isPro)
        assertEquals(SubscriptionStatus.CANCELLED_ACTIVE, state.status)
        assertFalse(state.autoRenewing)
        assertTrue(entitlementManager.hasActiveProAccess(oneMonthLater - 1000L))
        // Once expiry passes, access stops automatically
        assertFalse(entitlementManager.hasActiveProAccess(oneMonthLater + 1000L))
        assertEquals(SubscriptionStatus.EXPIRED, entitlementManager.entitlementState.value.status)
        assertFalse(AdManager.isProUser)
    }

    @Test
    fun scenario11_expiredSubscriptionRevokesProAndReEnablesAds() {
        // First active
        entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-exp-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertTrue(AdManager.isProUser)

        // Now expired
        val expiredState = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-exp-1234567890",
            isVerified = true,
            backendIsPro = false,
            subscriptionState = "SUBSCRIPTION_STATE_EXPIRED",
            expiryTimeMillis = now - 1000L,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = true,
            isExpired = true,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        assertFalse(expiredState.isPro)
        assertEquals(SubscriptionStatus.EXPIRED, expiredState.status)
        assertFalse(AdManager.isProUser)
        assertFalse(entitlementManager.canUseManualBackup(now))
    }

    @Test
    fun scenario12_renewedSubscriptionExtendsExpiryAndMaintainsPro() {
        entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-renew-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        val renewedExpiry = oneMonthLater + 30L * 24 * 60 * 60 * 1000
        val renewed = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-renew-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = renewedExpiry,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = oneMonthLater + 5000L
        )

        assertTrue(renewed.isPro)
        assertEquals(SubscriptionStatus.ACTIVE, renewed.status)
        assertEquals(renewedExpiry, renewed.expiryTimeMillis)
    }

    @Test
    fun scenario13_restoreAfterReinstallRestoresProAndRevokedTokenStaysBlocked() {
        // Fresh EntitlementManager simulates clean reinstall with no cached preferences
        val reinstalledManager = SubscriptionEntitlementManager()
        assertFalse(reinstalledManager.hasActiveProAccess(now))

        val restored = reinstalledManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_12_MONTHS,
            purchaseToken = "tok-restore-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneYearLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertTrue(restored.isPro)
        assertTrue(AdManager.isProUser)

        // Revoked / refunded token revokes entitlement immediately
        val revoked = reinstalledManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_12_MONTHS,
            purchaseToken = "tok-restore-1234567890",
            isVerified = false,
            backendIsPro = false,
            subscriptionState = "SUBSCRIPTION_STATE_EXPIRED",
            expiryTimeMillis = now - 10L,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = false,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertFalse(revoked.isPro)
        assertFalse(AdManager.isProUser)
    }

    @Test
    fun scenario14_proSubscriberOpensAskAiWithoutAnyRewardedOrInterstitialAd() {
        entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_6_MONTHS,
            purchaseToken = "tok-pro-ask-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = sixMonthsLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        val directSubmit = rewardGate.tryAcquireSubmission("Deep study of Hebrews 11", isBusy = false)
        assertEquals("Deep study of Hebrews 11", directSubmit)
        assertNull("Pro subscriber must never see rewarded consent prompt", rewardGate.pendingRewardedQuestion.value)
        assertFalse("Pro subscriber must never see interstitials", AdManager.canShowInterstitial())
    }

    @Test
    fun scenario15_proSubscriberHasAllAdStreamsDisabledReactively() {
        assertFalse(AdManager.isProUserFlow.value)

        entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_12_MONTHS,
            purchaseToken = "tok-adfree-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneYearLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        assertTrue(AdManager.isProUser)
        assertTrue(AdManager.isProUserFlow.value)
        assertFalse(AdManager.canShowInterstitial())
        assertFalse(AdManager.isRewardedAdReady.value)
    }

    @Test
    fun scenario16_freeUserBlockedFromPremiumFeaturesEvenWithOfflineHoldCheck() {
        assertFalse(entitlementManager.canUseManualBackup(now))
        assertFalse(entitlementManager.canBypassAiRewardedAd(now))
        assertFalse(entitlementManager.isAdFree(now))
        assertNull(entitlementManager.getActivePriorityCredentials(now))

        // Account hold also revokes premium backup & ad-free privileges
        val onHold = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-hold-1234567890",
            isVerified = true,
            backendIsPro = false,
            subscriptionState = "SUBSCRIPTION_STATE_ON_HOLD",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = true,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertFalse(onHold.isPro)
        assertEquals(SubscriptionStatus.ON_HOLD, onHold.status)
        assertFalse(entitlementManager.canUseManualBackup(now))
        // Offline fallback cannot resurrect a subscription previously flagged ON_HOLD
        val offlineRetry = entitlementManager.applyOfflinePlayPurchaseFallback(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-hold-1234567890",
            autoRenewing = true,
            isAcknowledged = true,
            nowMillis = now
        )
        assertFalse(offlineRetry.isPro)
    }

    @Test
    fun scenario17_staleLocalPurchaseCannotOverridePersistedRevokedExpiredOrHeldAfterRestart() {
        // 1. Fresh install offline with stale Play purchase but zero prior server verification -> must stay FREE (not Pro)
        val neverVerifiedOffline = entitlementManager.applyOfflinePlayPurchaseFallback(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-stale-unverified",
            autoRenewing = true,
            isAcknowledged = true,
            nowMillis = now
        )
        assertFalse("Unverified stale token must NEVER unlock Pro offline", neverVerifiedOffline.isPro)

        // 2. Session 1: token was revoked on server -> simulate app restart hydration into fresh manager
        val revokedState = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-revoked-restart",
            isVerified = false,
            backendIsPro = false,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = false,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertFalse(revokedState.isPro)

        val restartedAfterRevoked = SubscriptionEntitlementManager()
        restartedAfterRevoked.hydrateFromPersistedSnapshot(
            statusName = revokedState.status.name,
            productId = revokedState.productId,
            expiryTimeMillis = revokedState.expiryTimeMillis,
            tokenHash = revokedState.verifiedTokenHash,
            nowMillis = now
        )
        val offlineAfterRevokedRestart = restartedAfterRevoked.applyOfflinePlayPurchaseFallback(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-revoked-restart",
            autoRenewing = true,
            isAcknowledged = true,
            nowMillis = now
        )
        assertFalse("Stale local Play cache must NOT override persisted REVOKED state offline", offlineAfterRevokedRestart.isPro)
        assertEquals(SubscriptionStatus.REVOKED, offlineAfterRevokedRestart.status)

        // 3. Previously active subscription that has now passed expiry -> hydrated cold start must mark EXPIRED and block offline cache
        val verifiedActive = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_6_MONTHS,
            purchaseToken = "tok-expired-restart",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = now + 5_000L,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        val restartedPastExpiry = SubscriptionEntitlementManager()
        restartedPastExpiry.hydrateFromPersistedSnapshot(
            statusName = verifiedActive.status.name,
            productId = verifiedActive.productId,
            expiryTimeMillis = verifiedActive.expiryTimeMillis,
            tokenHash = verifiedActive.verifiedTokenHash,
            nowMillis = now + 60_000L
        )
        val offlinePastExpiry = restartedPastExpiry.applyOfflinePlayPurchaseFallback(
            productId = BillingConstants.PRODUCT_ID_6_MONTHS,
            purchaseToken = "tok-expired-restart",
            autoRenewing = true,
            isAcknowledged = true,
            nowMillis = now + 60_000L
        )
        assertFalse("Expired subscription must NOT be re-granted by stale Play cache", offlinePastExpiry.isPro)
        assertEquals(SubscriptionStatus.EXPIRED, offlinePastExpiry.status)

        // 4. Previously verified active subscription STILL within expiry offline IS allowed temporarily for matching token
        val restartedWithinTerm = SubscriptionEntitlementManager()
        restartedWithinTerm.hydrateFromPersistedSnapshot(
            statusName = verifiedActive.status.name,
            productId = verifiedActive.productId,
            expiryTimeMillis = verifiedActive.expiryTimeMillis,
            tokenHash = verifiedActive.verifiedTokenHash,
            nowMillis = now + 1_000L
        )
        assertFalse("Cold start hydration must not set Pro until Play client confirms live token", restartedWithinTerm.isProActive.value)
        val offlineWithinTerm = restartedWithinTerm.applyOfflinePlayPurchaseFallback(
            productId = BillingConstants.PRODUCT_ID_6_MONTHS,
            purchaseToken = "tok-expired-restart",
            autoRenewing = true,
            isAcknowledged = true,
            nowMillis = now + 1_000L
        )
        assertTrue("Previously verified unexpired matching token retains offline access only until expiry", offlineWithinTerm.isPro)
        assertEquals(VerificationSource.PLAY_OFFLINE_FALLBACK, offlineWithinTerm.verificationSource)
    }

    @Test
    fun scenario18_activePrepaidSubscriptionRemainsActiveDespiteAutoRenewingFalse() {
        val state = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-prepaid-active-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )

        assertTrue("Active prepaid plan must grant Pro access", state.isPro)
        assertEquals("Active prepaid plan must NOT be classified as CANCELLED_ACTIVE", SubscriptionStatus.ACTIVE, state.status)
        assertFalse(state.autoRenewing)
        assertTrue(entitlementManager.hasActiveProAccess(oneMonthLater - 1_000L))
        assertTrue(AdManager.isProUser)

        // Offline fallback with autoRenewing=false must preserve ACTIVE status for matching unexpired prepaid token
        val offlineState = entitlementManager.applyOfflinePlayPurchaseFallback(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-prepaid-active-1234567890",
            autoRenewing = false,
            isAcknowledged = true,
            nowMillis = now + 10_000L
        )
        assertTrue(offlineState.isPro)
        assertEquals(SubscriptionStatus.ACTIVE, offlineState.status)
        assertEquals(VerificationSource.PLAY_OFFLINE_FALLBACK, offlineState.verificationSource)

        // Cold-start hydration + offline fallback must also keep ACTIVE status until verified expiry
        val restarted = SubscriptionEntitlementManager()
        restarted.hydrateFromPersistedSnapshot(
            statusName = state.status.name,
            productId = state.productId,
            expiryTimeMillis = state.expiryTimeMillis,
            tokenHash = state.verifiedTokenHash,
            nowMillis = now + 20_000L
        )
        val offlineAfterRestart = restarted.applyOfflinePlayPurchaseFallback(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-prepaid-active-1234567890",
            autoRenewing = false,
            isAcknowledged = true,
            nowMillis = now + 20_000L
        )
        assertTrue(offlineAfterRestart.isPro)
        assertEquals(SubscriptionStatus.ACTIVE, offlineAfterRestart.status)

        // Once verified expiry passes, access stops automatically
        assertFalse(restarted.hasActiveProAccess(oneMonthLater + 1_000L))
        assertEquals(SubscriptionStatus.EXPIRED, restarted.entitlementState.value.status)
        assertFalse(AdManager.isProUser)
    }

    @Test
    fun scenario19_cancelledPrepaidAndAutoRenewingSubscriptionsRetainProOnlyUntilExpiry() {
        // Cancelled prepaid (explicit subscriptionState = SUBSCRIPTION_STATE_CANCELED, autoRenewing = false)
        val cancelledPrepaid = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_6_MONTHS,
            purchaseToken = "tok-prepaid-cancelled-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_CANCELED",
            expiryTimeMillis = sixMonthsLater,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertTrue(cancelledPrepaid.isPro)
        assertEquals(SubscriptionStatus.CANCELLED_ACTIVE, cancelledPrepaid.status)
        assertFalse(cancelledPrepaid.autoRenewing)
        assertTrue(entitlementManager.hasActiveProAccess(sixMonthsLater - 1_000L))
        assertFalse(entitlementManager.hasActiveProAccess(sixMonthsLater + 1_000L))
        assertEquals(SubscriptionStatus.EXPIRED, entitlementManager.entitlementState.value.status)

        // Cancelled auto-renewing (explicit isCanceled = true even if autoRenewing payload is still true)
        val cancelledAutoRenew = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_12_MONTHS,
            purchaseToken = "tok-autorenew-cancelled-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_CANCELED",
            expiryTimeMillis = oneYearLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = true,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertTrue(cancelledAutoRenew.isPro)
        assertEquals(SubscriptionStatus.CANCELLED_ACTIVE, cancelledAutoRenew.status)
        assertFalse(cancelledAutoRenew.autoRenewing)

        // Offline fallback preserves CANCELLED_ACTIVE without reverting to ACTIVE
        val offlineCancelled = entitlementManager.applyOfflinePlayPurchaseFallback(
            productId = BillingConstants.PRODUCT_ID_12_MONTHS,
            purchaseToken = "tok-autorenew-cancelled-1234567890",
            autoRenewing = true,
            isAcknowledged = true,
            nowMillis = now + 5_000L
        )
        assertTrue(offlineCancelled.isPro)
        assertEquals(SubscriptionStatus.CANCELLED_ACTIVE, offlineCancelled.status)
        assertFalse(entitlementManager.hasActiveProAccess(oneYearLater + 1_000L))
        assertEquals(SubscriptionStatus.EXPIRED, entitlementManager.entitlementState.value.status)
    }

    @Test
    fun scenario20_expiredMissingExpiryAndDeniedPrepaidOrCancelledPurchasesFailClosed() {
        // Expired prepaid subscription never grants Pro
        val expiredPrepaid = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-prepaid-expired-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = now - 1_000L,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertFalse(expiredPrepaid.isPro)
        assertEquals(SubscriptionStatus.EXPIRED, expiredPrepaid.status)
        assertFalse(AdManager.isProUser)

        // Missing verified expiryTimeMillis fails closed (never grants indefinite Pro)
        val missingExpiry = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-prepaid-no-expiry-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = null,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertFalse(missingExpiry.isPro)
        assertEquals(SubscriptionStatus.EXPIRED, missingExpiry.status)

        // Cancelled subscription where backend explicitly denies Pro fails closed
        val deniedCancelled = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-cancelled-denied-1234567890",
            isVerified = true,
            backendIsPro = false,
            subscriptionState = "SUBSCRIPTION_STATE_CANCELED",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = true,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertFalse(deniedCancelled.isPro)
        assertEquals(SubscriptionStatus.EXPIRED, deniedCancelled.status)

        // Unverified prepaid purchase is REVOKED
        val unverifiedPrepaid = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-prepaid-unverified-1234567890",
            isVerified = false,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertFalse(unverifiedPrepaid.isPro)
        assertEquals(SubscriptionStatus.REVOKED, unverifiedPrepaid.status)

        // On-hold purchase with unexpired term never grants Pro
        val onHoldPrepaid = entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-prepaid-hold-1234567890",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ON_HOLD",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = false,
            isGracePeriod = false,
            isAccountHold = true,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertFalse(onHoldPrepaid.isPro)
        assertEquals(SubscriptionStatus.ON_HOLD, onHoldPrepaid.status)
    }
}

package com.biblevault.app.core.ads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdConfigTest {

    @Test
    fun testAdConfig_defaultsToOfficialGoogleSampleIds() {
        assertEquals(
            "ca-app-pub-3940256099942544~3347511713",
            AdConfig.TEST_APP_ID
        )
        assertEquals(
            "ca-app-pub-3940256099942544/6300978111",
            AdConfig.TEST_BANNER_ID
        )
        assertEquals(
            "ca-app-pub-3940256099942544/1033173712",
            AdConfig.TEST_INTERSTITIAL_ID
        )
        assertEquals(
            "ca-app-pub-3940256099942544/2247696110",
            AdConfig.TEST_NATIVE_ID
        )
        // Verify user-provided production AdMob IDs
        assertEquals(
            "ca-app-pub-7053398139042366~6733212036",
            AdConfig.PRODUCTION_APP_ID
        )
        assertEquals(
            "ca-app-pub-7053398139042366/6644874282",
            AdConfig.PRODUCTION_INTERSTITIAL_ID
        )
    }

    @Test
    fun testAdConfig_debugBuildEnforcesGoogleTestAppId() {
        // In debug / test builds, appId must return the Google test app ID
        assertEquals(
            AdConfig.TEST_APP_ID,
            AdConfig.appId
        )
    }

    @Test
    fun testAdConfig_debugBuildEnforcesGoogleTestInterstitialId() {
        // In debug / test builds, interstitialAdUnitId must never request production ads
        assertEquals(
            AdConfig.TEST_INTERSTITIAL_ID,
            AdConfig.interstitialAdUnitId
        )
        assertEquals(
            AdConfig.TEST_NATIVE_ID,
            AdConfig.nativeAdUnitId
        )
        assertTrue(AdConfig.isNativeAdConfigured())
    }

    @Test
    fun testAdConfig_isTestModeIdentifiedCorrectly() {
        // By default in debug or with test IDs, isTestMode returns true
        assertTrue(AdConfig.isTestMode())
    }

    @Test
    fun testAdManager_twoCompletedResponsesThreshold() {
        AdManager.resetForTesting()
        assertEquals(0, AdManager.getCompletedResponsesCount())

        // 1st response completed
        var callback1Invoked = false
        AdManager.onAiResponseCompleted(null) {
            callback1Invoked = true
        }
        assertEquals(1, AdManager.getCompletedResponsesCount())
        assertTrue("onCompleted must be invoked on 1st response", callback1Invoked)
        assertFalse("Ad cannot show on 1st response alone", AdManager.canShowInterstitial())

        // 2nd response completed
        var callback2Invoked = false
        AdManager.onAiResponseCompleted(null) {
            callback2Invoked = true
        }
        assertEquals(2, AdManager.getCompletedResponsesCount())
        assertTrue("onCompleted must be invoked on 2nd response without blocking", callback2Invoked)

        // Threshold of 2 is met
        assertEquals(2, AdManager.RESPONSES_PER_INTERSTITIAL)
    }

    @Test
    fun testAdManager_showInterstitialIfAllowed_alwaysCallsCompletedImmediatelyWhenNotReady() {
        var completedCalled = false
        // When ad is not ready or activity is null, onCompleted must be invoked immediately without delay
        AdManager.showInterstitialIfAllowed(null) {
            completedCalled = true
        }
        assertTrue("Callback must be invoked even when ad is not ready", completedCalled)
    }

    @Test
    fun testAdManager_resetForTestingClearsCounters() {
        AdManager.setCompletedResponsesForTesting(5)
        assertEquals(5, AdManager.getCompletedResponsesCount())
        AdManager.resetForTesting()
        assertEquals(0, AdManager.getCompletedResponsesCount())
        assertFalse(AdManager.canShowInterstitial())
    }

    @Test
    fun testAdManager_multipleConsecutiveAiConversationsResponseCycles() {
        AdManager.resetForTesting()
        assertEquals(0, AdManager.getCompletedResponsesCount())

        // 1st completed response in conversation 1
        var c1 = false
        AdManager.onAiResponseCompleted(null) { c1 = true }
        assertTrue(c1)
        assertEquals(1, AdManager.getCompletedResponsesCount())
        assertFalse(AdManager.canShowInterstitial())

        // 2nd completed response in conversation 1 -> Reaches threshold 2
        var c2 = false
        AdManager.onAiResponseCompleted(null) { c2 = true }
        assertTrue(c2)
        assertEquals(2, AdManager.getCompletedResponsesCount())

        // Simulate successful ad show resetting counter to 0
        AdManager.setCompletedResponsesForTesting(0)

        // 3rd response (1st in new cycle)
        var c3 = false
        AdManager.onAiResponseCompleted(null) { c3 = true }
        assertTrue(c3)
        assertEquals(1, AdManager.getCompletedResponsesCount())
        assertFalse(AdManager.canShowInterstitial())

        // 4th response (2nd in new cycle) -> Reaches threshold 2 again
        var c4 = false
        AdManager.onAiResponseCompleted(null) { c4 = true }
        assertTrue(c4)
        assertEquals(2, AdManager.getCompletedResponsesCount())
    }

    @Test
    fun testAdManager_neverInterruptsActiveVoicePlayback() {
        AdManager.resetForTesting()
        AdManager.isProUser = false
        var completedCalled = false
        AdManager.onAiResponseCompleted(null, isVoiceSpeaking = true) {
            completedCalled = true
        }
        assertTrue("Callback must still complete immediately while voice is speaking", completedCalled)
        assertEquals(1, AdManager.getCompletedResponsesCount())
    }

    @Test
    fun testAdManager_proUserSkipsAdCountersAndDisplay() {
        AdManager.resetForTesting()
        AdManager.isProUser = true
        var completedCalled = false
        AdManager.onAiResponseCompleted(null) {
            completedCalled = true
        }
        assertTrue(completedCalled)
        assertEquals(0, AdManager.getCompletedResponsesCount())
        assertFalse(AdManager.canShowInterstitial())
        AdManager.isProUser = false
    }
}

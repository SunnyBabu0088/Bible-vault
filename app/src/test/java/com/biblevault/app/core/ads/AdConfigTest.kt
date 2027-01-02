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
        assertEquals(
            "ca-app-pub-3940256099942544/5224354917",
            AdConfig.TEST_REWARDED_ID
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
        assertEquals(
            "ca-app-pub-7053398139042366/7624558628",
            AdConfig.PRODUCTION_NATIVE_ID
        )
        assertEquals(
            "ca-app-pub-7053398139042366/3035696483",
            AdConfig.PRODUCTION_REWARDED_ID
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
        assertEquals(
            AdConfig.TEST_REWARDED_ID,
            AdConfig.rewardedAdUnitId
        )
        assertTrue(AdConfig.isNativeAdConfigured())
        assertTrue(AdConfig.isRewardedAdConfigured())
    }

    @Test
    fun testAdConfig_isTestModeIdentifiedCorrectly() {
        // By default in debug or with test IDs, isTestMode returns true
        assertTrue(AdConfig.isTestMode())
    }

    @Test
    fun testAdConfig_rewardedIdIsolationAcrossBuildTypes() {
        // Debug always enforces Google test Rewarded ID even if a production ID is passed
        assertEquals(
            AdConfig.TEST_REWARDED_ID,
            AdConfig.resolveRewardedAdUnitId(
                isDebug = true,
                buildType = "debug",
                configuredId = AdConfig.PRODUCTION_REWARDED_ID
            )
        )
        // Staging (non-debug, non-release) must also enforce Google test Rewarded ID
        assertEquals(
            AdConfig.TEST_REWARDED_ID,
            AdConfig.resolveRewardedAdUnitId(
                isDebug = false,
                buildType = "staging",
                configuredId = AdConfig.TEST_REWARDED_ID
            )
        )
        assertEquals(
            AdConfig.TEST_REWARDED_ID,
            AdConfig.resolveRewardedAdUnitId(
                isDebug = false,
                buildType = "staging",
                configuredId = AdConfig.PRODUCTION_REWARDED_ID
            )
        )
        // Release resolves configured production ID, and falls back to PRODUCTION_REWARDED_ID
        // instead of test IDs if blank, malformed, or accidentally set to Google sample publisher ID
        assertEquals(
            AdConfig.PRODUCTION_REWARDED_ID,
            AdConfig.resolveRewardedAdUnitId(
                isDebug = false,
                buildType = "release",
                configuredId = ""
            )
        )
        assertEquals(
            AdConfig.PRODUCTION_REWARDED_ID,
            AdConfig.resolveRewardedAdUnitId(
                isDebug = false,
                buildType = "release",
                configuredId = AdConfig.TEST_REWARDED_ID
            )
        )
        assertEquals(
            AdConfig.PRODUCTION_REWARDED_ID,
            AdConfig.resolveRewardedAdUnitId(
                isDebug = false,
                buildType = "release",
                configuredId = "ca-app-pub-7053398139042366~6733212036"
            )
        )
        assertEquals(
            "ca-app-pub-7053398139042366/9999999999",
            AdConfig.resolveRewardedAdUnitId(
                isDebug = false,
                buildType = "release",
                configuredId = "ca-app-pub-7053398139042366/9999999999"
            )
        )
    }

    @Test
    fun testAdConfig_ssvTestBuildBlocksAdsWithoutValidSdkTestDeviceId() {
        // Blank test-device ID MUST block rewarded ads in ssvTest
        assertEquals(
            "",
            AdConfig.resolveRewardedAdUnitId(
                isDebug = true,
                buildType = "ssvTest",
                configuredId = AdConfig.PRODUCTION_REWARDED_ID,
                testDeviceId = ""
            )
        )
        assertFalse(AdConfig.isSsvTestDeviceConfirmed("ssvTest", ""))

        // UUID-format Advertising ID (GAID) MUST be rejected — never confused with SDK test-device ID
        val fakeGaid = "12345678-1234-1234-1234-1234567890ab"
        assertFalse(AdConfig.isValidSdkTestDeviceId(fakeGaid))
        assertEquals(
            "",
            AdConfig.resolveRewardedAdUnitId(
                isDebug = true,
                buildType = "ssvTest",
                configuredId = AdConfig.PRODUCTION_REWARDED_ID,
                testDeviceId = fakeGaid
            )
        )

        // Valid 32-hex uppercase SDK test-device ID unlocks configured Rewarded Ad Unit ONLY in ssvTest
        val validSdkId = "0123456789ABCDEF0123456789ABCDEF"
        assertTrue(AdConfig.isValidSdkTestDeviceId(validSdkId))
        assertTrue(AdConfig.isSsvTestDeviceConfirmed("ssvTest", validSdkId))
        assertEquals(
            AdConfig.PRODUCTION_REWARDED_ID,
            AdConfig.resolveRewardedAdUnitId(
                isDebug = true,
                buildType = "ssvTest",
                configuredId = AdConfig.PRODUCTION_REWARDED_ID,
                testDeviceId = validSdkId
            )
        )

        // Debug & staging STILL strictly enforce Google test Rewarded ID even with a valid SDK test-device ID
        assertEquals(
            AdConfig.TEST_REWARDED_ID,
            AdConfig.resolveRewardedAdUnitId(
                isDebug = true,
                buildType = "debug",
                configuredId = AdConfig.PRODUCTION_REWARDED_ID,
                testDeviceId = validSdkId
            )
        )
        assertEquals(
            AdConfig.TEST_REWARDED_ID,
            AdConfig.resolveRewardedAdUnitId(
                isDebug = false,
                buildType = "staging",
                configuredId = AdConfig.PRODUCTION_REWARDED_ID,
                testDeviceId = validSdkId
            )
        )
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

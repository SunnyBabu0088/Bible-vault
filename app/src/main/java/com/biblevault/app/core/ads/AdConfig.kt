package com.biblevault.app.core.ads

import com.biblevault.app.BuildConfig

/**
 * AdConfig provides AdMob configuration and unit IDs.
 * 
 * Guarantees:
 * 1. Uses official Google published test IDs for development and fallback.
 * 2. Overridable via local.properties, gradle properties (-PadmobBannerId=...), or CI/CD environment variables.
 * 3. Never hardcodes live IDs in test environments.
 */
object AdConfig {
    // Official Google Sample AdMob IDs (https://developers.google.com/admob/android/test-ads)
    const val TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
    const val TEST_BANNER_ID = "ca-app-pub-3940256099942544/6300978111"
    const val TEST_INTERSTITIAL_ID = "ca-app-pub-3940256099942544/1033173712"
    const val TEST_NATIVE_ID = "ca-app-pub-3940256099942544/2247696110"
    const val TEST_REWARDED_ID = "ca-app-pub-3940256099942544/5224354917"

    // Production AdMob IDs provided for BibleNova AI
    const val PRODUCTION_APP_ID = "ca-app-pub-7053398139042366~6733212036"
    const val PRODUCTION_INTERSTITIAL_ID = "ca-app-pub-7053398139042366/6644874282"
    const val PRODUCTION_NATIVE_ID = "ca-app-pub-7053398139042366/7624558628"
    const val PRODUCTION_REWARDED_ID = "ca-app-pub-7053398139042366/3035696483"

    // Placeholders for optional Ad Unit IDs if configured via local.properties / CI
    const val PRODUCTION_BANNER_ID_PLACEHOLDER = ""

    private val SDK_TEST_DEVICE_ID_REGEX = Regex("^[0-9A-Fa-f]{32}$")

    fun isSsvTestBuild(buildType: String = BuildConfig.BUILD_TYPE): Boolean {
        return buildType.equals("ssvTest", ignoreCase = true)
    }

    /**
     * Validates a Google Mobile Ads SDK hashed test-device identifier (32 hex chars printed in Logcat).
     * Strictly rejects UUID-formatted Advertising IDs (GAID), blanks, or placeholders.
     */
    fun isValidSdkTestDeviceId(id: String): Boolean {
        return SDK_TEST_DEVICE_ID_REGEX.matches(id.trim())
    }

    fun isSsvTestDeviceConfirmed(
        buildType: String = BuildConfig.BUILD_TYPE,
        testDeviceId: String = BuildConfig.ADMOB_TEST_DEVICE_ID
    ): Boolean {
        return isSsvTestBuild(buildType) && isValidSdkTestDeviceId(testDeviceId)
    }

    /**
     * Configured App ID:
     * - In ssvTest builds, returns configured PRODUCTION_APP_ID so AdMob SSV maps to the real app.
     * - In DEBUG builds, returns TEST_APP_ID.
     * - In release builds, returns BuildConfig.ADMOB_APP_ID (defaults to PRODUCTION_APP_ID).
     */
    val appId: String
        get() = when {
            isSsvTestBuild() -> BuildConfig.ADMOB_APP_ID.ifBlank { PRODUCTION_APP_ID }
            BuildConfig.DEBUG -> TEST_APP_ID
            else -> BuildConfig.ADMOB_APP_ID.ifBlank { PRODUCTION_APP_ID }
        }

    /**
     * Configured Banner Unit ID:
     * - In DEBUG builds, strictly returns TEST_BANNER_ID.
     * - In release builds, returns BuildConfig.ADMOB_BANNER_ID only if explicitly configured
     *   (never silently falls back to Google sample test ads in production).
     */
    val bannerAdUnitId: String
        get() = if (BuildConfig.DEBUG) {
            TEST_BANNER_ID
        } else {
            BuildConfig.ADMOB_BANNER_ID.trim().takeIf { isValidProductionAdUnitId(it) }
                ?: PRODUCTION_BANNER_ID_PLACEHOLDER
        }

    /**
     * Configured Native Advanced Ad Unit ID:
     * - In DEBUG builds, strictly returns TEST_NATIVE_ID.
     * - In release builds, returns BuildConfig.ADMOB_NATIVE_ID (defaults to PRODUCTION_NATIVE_ID).
     */
    val nativeAdUnitId: String
        get() = if (BuildConfig.DEBUG) {
            TEST_NATIVE_ID
        } else {
            BuildConfig.ADMOB_NATIVE_ID.trim().takeIf { isValidProductionAdUnitId(it) }
                ?: PRODUCTION_NATIVE_ID
        }

    /**
     * Configured Interstitial Unit ID:
     * - In DEBUG builds, strictly returns TEST_INTERSTITIAL_ID to protect the AdMob account.
     * - In release builds, returns the configured production unit ID (defaults to PRODUCTION_INTERSTITIAL_ID).
     */
    val interstitialAdUnitId: String
        get() = if (BuildConfig.DEBUG) {
            TEST_INTERSTITIAL_ID
        } else {
            BuildConfig.ADMOB_INTERSTITIAL_ID.ifBlank { PRODUCTION_INTERSTITIAL_ID }
        }

    /**
     * Configured Rewarded Unit ID:
     * - In DEBUG and staging builds, strictly returns TEST_REWARDED_ID.
     * - In ssvTest builds, returns PRODUCTION_REWARDED_ID ONLY when a valid 32-hex SDK test-device ID
     *   is confirmed via BuildConfig.ADMOB_TEST_DEVICE_ID; otherwise returns "" (blocked).
     * - In release builds, returns BuildConfig.ADMOB_REWARDED_ID if it is a valid production ID
     *   (otherwise defaults to PRODUCTION_REWARDED_ID; never falls back to test ads in release).
     */
    val rewardedAdUnitId: String
        get() = resolveRewardedAdUnitId(
            isDebug = BuildConfig.DEBUG,
            buildType = BuildConfig.BUILD_TYPE,
            configuredId = BuildConfig.ADMOB_REWARDED_ID,
            testDeviceId = BuildConfig.ADMOB_TEST_DEVICE_ID
        )

    internal fun resolveRewardedAdUnitId(
        isDebug: Boolean,
        buildType: String,
        configuredId: String,
        testDeviceId: String = ""
    ): String {
        return when {
            isSsvTestBuild(buildType) -> {
                if (isValidSdkTestDeviceId(testDeviceId)) {
                    configuredId.trim().takeIf { isValidProductionAdUnitId(it) }
                        ?: PRODUCTION_REWARDED_ID
                } else {
                    ""
                }
            }
            isDebug || !buildType.equals("release", ignoreCase = true) -> TEST_REWARDED_ID
            else -> configuredId.trim().takeIf { isValidProductionAdUnitId(it) }
                ?: PRODUCTION_REWARDED_ID
        }
    }

    fun isNativeAdConfigured(): Boolean = nativeAdUnitId.isNotBlank()

    fun isBannerAdConfigured(): Boolean = bannerAdUnitId.isNotBlank()

    fun isRewardedAdConfigured(): Boolean = rewardedAdUnitId.isNotBlank()

    private fun isValidProductionAdUnitId(id: String): Boolean {
        if (id.isBlank()) return false
        if (!id.startsWith("ca-app-pub-") || !id.contains("/")) return false
        // Never allow Google sample publisher IDs in release builds
        if (id.startsWith("ca-app-pub-3940256099942544")) return false
        return true
    }

    /**
     * Indicates whether the current ad unit IDs are official Google test IDs.
     */
    fun isTestMode(): Boolean {
        return BuildConfig.DEBUG ||
            interstitialAdUnitId == TEST_INTERSTITIAL_ID ||
            nativeAdUnitId == TEST_NATIVE_ID ||
            rewardedAdUnitId == TEST_REWARDED_ID
    }
}

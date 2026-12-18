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

    // Production AdMob IDs provided for BibleNova AI
    const val PRODUCTION_APP_ID = "ca-app-pub-7053398139042366~6733212036"
    const val PRODUCTION_INTERSTITIAL_ID = "ca-app-pub-7053398139042366/6644874282"

    // Placeholder for missing production Ad Unit IDs (must be supplied via local.properties, gradle prop, or CI env)
    const val PRODUCTION_NATIVE_ID_PLACEHOLDER = ""
    const val PRODUCTION_BANNER_ID_PLACEHOLDER = ""

    /**
     * Configured App ID:
     * - In DEBUG builds, returns TEST_APP_ID.
     * - In release builds, returns BuildConfig.ADMOB_APP_ID (defaults to PRODUCTION_APP_ID).
     */
    val appId: String
        get() = if (BuildConfig.DEBUG) {
            TEST_APP_ID
        } else {
            BuildConfig.ADMOB_APP_ID.ifBlank { PRODUCTION_APP_ID }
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
     * - In release builds, returns BuildConfig.ADMOB_NATIVE_ID only if explicitly configured
     *   via admobNativeId in local.properties / Gradle / BIBLEVAULT_ADMOB_NATIVE_ID env var.
     */
    val nativeAdUnitId: String
        get() = if (BuildConfig.DEBUG) {
            TEST_NATIVE_ID
        } else {
            BuildConfig.ADMOB_NATIVE_ID.trim().takeIf { isValidProductionAdUnitId(it) }
                ?: PRODUCTION_NATIVE_ID_PLACEHOLDER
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

    fun isNativeAdConfigured(): Boolean = nativeAdUnitId.isNotBlank()

    fun isBannerAdConfigured(): Boolean = bannerAdUnitId.isNotBlank()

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
            nativeAdUnitId == TEST_NATIVE_ID
    }
}

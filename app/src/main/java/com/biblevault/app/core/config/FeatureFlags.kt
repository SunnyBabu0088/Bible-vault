package com.biblevault.app.core.config

import androidx.annotation.VisibleForTesting
import com.biblevault.app.BuildConfig

/**
 * Central feature flags for staged Google Play releases.
 *
 * Defaults strictly to `false` in `app/build.gradle.kts` (`LIVE_AI_ENABLED=false`,
 * `NEW_PURCHASES_ENABLED=false`). Existing Live AI provider integrations and Google Play
 * Billing logic remain intact for future releases.
 */
object FeatureFlags {
    @Volatile
    private var testLiveAiOverride: Boolean? = null

    val LIVE_AI_ENABLED: Boolean
        get() = testLiveAiOverride ?: BuildConfig.LIVE_AI_ENABLED

    val NEW_PURCHASES_ENABLED: Boolean
        get() = BuildConfig.NEW_PURCHASES_ENABLED

    @VisibleForTesting
    internal fun setLiveAiEnabledForTesting(enabled: Boolean?) {
        testLiveAiOverride = enabled
    }
}

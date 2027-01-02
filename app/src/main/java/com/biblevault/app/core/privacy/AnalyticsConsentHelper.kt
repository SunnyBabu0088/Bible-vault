package com.biblevault.app.core.privacy

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.analytics.FirebaseAnalytics.ConsentStatus
import com.google.firebase.analytics.FirebaseAnalytics.ConsentType

/**
 * Applies Firebase Analytics consent mode dynamically based on the active [AgeCompliancePolicy].
 * Manifest defaults keep ad signals and collection disabled until explicit consent/age evaluation runs.
 */
object AnalyticsConsentHelper {
    fun applyPolicy(context: Context, policy: AgeCompliancePolicy) {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) return
            val analytics = FirebaseAnalytics.getInstance(context.applicationContext)
            analytics.setAnalyticsCollectionEnabled(policy.allowAnalyticsCollection)
            val adStatus = if (policy.allowAnalyticsAdSignals) ConsentStatus.GRANTED else ConsentStatus.DENIED
            val analyticsStatus = if (policy.allowAnalyticsCollection) ConsentStatus.GRANTED else ConsentStatus.DENIED
            analytics.setConsent(
                mapOf(
                    ConsentType.AD_STORAGE to adStatus,
                    ConsentType.AD_USER_DATA to adStatus,
                    ConsentType.AD_PERSONALIZATION to adStatus,
                    ConsentType.ANALYTICS_STORAGE to analyticsStatus
                )
            )
        } catch (_: Throwable) {
            // Safe no-op in JVM unit tests or when Analytics is unavailable
        }
    }
}

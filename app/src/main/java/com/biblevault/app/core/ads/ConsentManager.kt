package com.biblevault.app.core.ads

import android.app.Activity
import android.content.Context
import android.util.Log
import com.biblevault.app.core.privacy.AgeBand
import com.biblevault.app.core.privacy.AgePolicy
import com.biblevault.app.core.privacy.AgePolicyState
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.FormError
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ConsentManager wraps the official Google User Messaging Platform (UMP) SDK.
 *
 * Complies with Google EU User Consent Policy, GDPR, and privacy regulations:
 * - Requests and updates consent information asynchronously.
 * - Shows consent form when required.
 * - Only invokes [onConsentCompleted] when `consentInformation.canRequestAds()` is true.
 * - Exposes [isPrivacyOptionsRequired] and [showPrivacyOptionsForm] for Settings.
 * - Never blocks core app functionality if consent update fails or device is offline.
 */
object ConsentManager {
    private const val TAG = "BibleVaultAds"

    private val _isPrivacyOptionsRequired = MutableStateFlow(false)
    val isPrivacyOptionsRequired: StateFlow<Boolean> = _isPrivacyOptionsRequired.asStateFlow()

    private val _canRequestAdsFlow = MutableStateFlow(false)
    val canRequestAdsFlow: StateFlow<Boolean> = _canRequestAdsFlow.asStateFlow()

    fun refreshForFreeUser(
        activity: Activity,
        ageBand: AgeBand = AgePolicyState.currentBand,
        finished: (Boolean) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) {
            finished(false)
            return
        }
        val appContext = activity.applicationContext
        val currentStatePolicy = AgePolicyState.currentPolicy
        val policy = if (currentStatePolicy.ageBand == ageBand) currentStatePolicy else AgePolicy.resolve(ageBand)
        if (!policy.allowAdsAtAll) {
            _canRequestAdsFlow.value = false
            _isPrivacyOptionsRequired.value = false
            AdManager.invalidateAdCache()
            finished(false)
            return
        }
        val consentInformation: ConsentInformation = UserMessagingPlatform.getConsentInformation(appContext)
        val callbackInvoked = AtomicBoolean(false)
        fun complete() {
            val allowed = policy.allowAdsAtAll && consentInformation.canRequestAds()
            if (!allowed) AdManager.invalidateAdCache()
            _canRequestAdsFlow.value = allowed
            updatePrivacyOptionsStatus(consentInformation)
            if (callbackInvoked.compareAndSet(false, true)) finished(allowed)
        }
        val params = ConsentRequestParameters.Builder()
            .setTagForUnderAgeOfConsent(policy.requiresUnderAgeOfConsentTag)
            .build()
        consentInformation.requestConsentInfoUpdate(
            activity,
            params,
            {
                if (activity.isFinishing || activity.isDestroyed) {
                    complete()
                    return@requestConsentInfoUpdate
                }
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                    complete()
                }
            },
            {
                complete()
            }
        )
    }

    fun requestConsent(
        activity: Activity,
        ageBand: AgeBand = AgePolicyState.currentBand,
        onConsentCompleted: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) {
            return
        }

        val appContext = activity.applicationContext
        // Always derive effective policy from AgePolicyState so unverified self-declared adults remain restricted
        val currentStatePolicy = AgePolicyState.currentPolicy
        val policy = if (currentStatePolicy.ageBand == ageBand) currentStatePolicy else AgePolicy.resolve(ageBand)

        // Never request ads or initialize ad SDK when age eligibility forbids or is unverified/unknown
        if (!policy.allowAdsAtAll) {
            _canRequestAdsFlow.value = false
            _isPrivacyOptionsRequired.value = false
            AdManager.applyAgePolicy(appContext, policy)
            return
        }

        val consentInformation: ConsentInformation = UserMessagingPlatform.getConsentInformation(appContext)
        val callbackInvoked = AtomicBoolean(false)

        fun notifyIfAllowed() {
            val allowed = policy.allowAdsAtAll && consentInformation.canRequestAds()
            if (!allowed) AdManager.invalidateAdCache()
            _canRequestAdsFlow.value = allowed
            updatePrivacyOptionsStatus(consentInformation)
            if (allowed && callbackInvoked.compareAndSet(false, true)) {
                onConsentCompleted()
            }
        }

        // Initialize immediately if prior-session consent already permits requesting ads
        notifyIfAllowed()

        val params = ConsentRequestParameters.Builder()
            .setTagForUnderAgeOfConsent(policy.requiresUnderAgeOfConsentTag)
            .build()

        consentInformation.requestConsentInfoUpdate(
            activity,
            params,
            {
                if (activity.isFinishing || activity.isDestroyed) {
                    notifyIfAllowed()
                    return@requestConsentInfoUpdate
                }
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { formError ->
                    if (formError != null) {
                        Log.w(TAG, "Consent form error: ${formError.errorCode}: ${formError.message}")
                    }
                    if (consentInformation.canRequestAds()) {
                        Log.d(TAG, "Consent gathered or not required. Can request ads.")
                    } else {
                        Log.i(TAG, "Consent not granted to request ads yet.")
                    }
                    notifyIfAllowed()
                }
            },
            { requestConsentError ->
                Log.w(
                    TAG,
                    "Consent info update failed: ${requestConsentError.errorCode}: ${requestConsentError.message}. Proceeding gracefully."
                )
                notifyIfAllowed()
            }
        )
    }

    fun showPrivacyOptionsForm(activity: Activity, onDismissed: (FormError?) -> Unit = {}) {
        if (activity.isFinishing || activity.isDestroyed) {
            onDismissed(null)
            return
        }
        val consentInformation = UserMessagingPlatform.getConsentInformation(activity.applicationContext)
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
            if (formError != null) {
                Log.w(TAG, "Privacy options form error: ${formError.errorCode}: ${formError.message}")
            }
            val allowed = consentInformation.canRequestAds()
            if (!allowed) AdManager.invalidateAdCache()
            _canRequestAdsFlow.value = allowed
            updatePrivacyOptionsStatus(consentInformation)
            if (allowed) {
                AdManager.initialize(activity.applicationContext)
            }
            onDismissed(formError)
        }
    }

    private fun updatePrivacyOptionsStatus(consentInformation: ConsentInformation) {
        _isPrivacyOptionsRequired.value =
            consentInformation.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
    }

    fun canRequestAds(context: Context): Boolean {
        if (!AgePolicyState.currentPolicy.allowAdsAtAll) {
            _canRequestAdsFlow.value = false
            return false
        }
        return try {
            val allowed = UserMessagingPlatform.getConsentInformation(context.applicationContext).canRequestAds()
            if (!allowed) AdManager.invalidateAdCache()
            _canRequestAdsFlow.value = allowed
            allowed
        } catch (_: Throwable) {
            false
        }
    }
}

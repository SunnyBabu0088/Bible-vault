package com.biblevault.app.core.ads

import android.app.Activity
import android.content.Context
import com.biblevault.app.core.privacy.AgeBand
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

    private val _isPrivacyOptionsRequired = MutableStateFlow(false)
    val isPrivacyOptionsRequired: StateFlow<Boolean> = _isPrivacyOptionsRequired.asStateFlow()

    private val _canRequestAdsFlow = MutableStateFlow(false)
    val canRequestAdsFlow: StateFlow<Boolean> = _canRequestAdsFlow.asStateFlow()

    private var generation = 0L

    @Synchronized
    fun resetSession(): Long {
        _canRequestAdsFlow.value = false
        return ++generation
    }

    @Synchronized
    private fun current(ticket: Long, uid: String): Boolean =
        generation == ticket && AdManager.isCurrentFree(uid) &&
            AgePolicyState.currentPolicy.allowAdsAtAll

    @Synchronized
    private fun publish(ticket: Long, uid: String, info: ConsentInformation, ok: Boolean): Boolean {
        if (!current(ticket, uid)) return false
        updatePrivacyOptionsStatus(info)
        val allowed = ok && info.canRequestAds()
        _canRequestAdsFlow.value = allowed
        return allowed
    }

    fun refreshForFreeUser(
        activity: Activity,
        ageBand: AgeBand = AgePolicyState.currentBand,
        finished: (Boolean) -> Unit
    ) {
        val ticket = resetSession()
        AdManager.invalidateAdCache()
        val uid = AdManager.freeAccount.value
        val policy = AgePolicyState.currentPolicy
        if (uid == null || !current(ticket, uid) || policy.ageBand != ageBand ||
            activity.isFinishing || activity.isDestroyed) {
            finished(false)
            return
        }
        val info = UserMessagingPlatform.getConsentInformation(activity.applicationContext)
        val once = AtomicBoolean(false)
        fun complete(ok: Boolean) {
            if (!once.compareAndSet(false, true)) return
            finished(publish(ticket, uid, info, ok && !activity.isFinishing && !activity.isDestroyed))
        }
        val params = ConsentRequestParameters.Builder()
            .setTagForUnderAgeOfConsent(policy.requiresUnderAgeOfConsentTag)
            .build()
        info.requestConsentInfoUpdate(activity, params, {
            if (!current(ticket, uid) || activity.isFinishing || activity.isDestroyed) {
                complete(false)
            } else {
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
                    complete(error == null)
                }
            }
        }, { complete(false) })
    }

    fun requestConsent(
        activity: Activity,
        ageBand: AgeBand = AgePolicyState.currentBand,
        onConsentCompleted: () -> Unit
    ) {
        refreshForFreeUser(activity, ageBand) { allowed ->
            if (allowed) onConsentCompleted()
        }
    }

    fun showPrivacyOptionsForm(activity: Activity, onDismissed: (FormError?) -> Unit = {}) {
        if (activity.isFinishing || activity.isDestroyed) {
            onDismissed(null)
            return
        }
        val ticket = resetSession()
        AdManager.invalidateAdCache()
        val uid = AdManager.freeAccount.value
        val info = UserMessagingPlatform.getConsentInformation(activity.applicationContext)
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { error ->
            if (uid != null && publish(ticket, uid, info,
                    error == null && !activity.isFinishing && !activity.isDestroyed)) {
                AdManager.initialize(activity.applicationContext)
            }
            onDismissed(error)
        }
    }

    private fun updatePrivacyOptionsStatus(consentInformation: ConsentInformation) {
        _isPrivacyOptionsRequired.value =
            consentInformation.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
    }

    fun canRequestAds(context: Context): Boolean {
        if (!AdManager.mayShowAds()) return false
        val allowed = runCatching {
            UserMessagingPlatform.getConsentInformation(context.applicationContext).canRequestAds()
        }.getOrDefault(false)
        if (!allowed) {
            resetSession()
            AdManager.invalidateAdCache()
        }
        return allowed
    }
}

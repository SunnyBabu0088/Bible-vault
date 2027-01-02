package com.biblevault.app.feature.privacy

import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.BuildConfig
import com.biblevault.app.age.AgeKeyCallbackBus
import com.biblevault.app.age.AgeKeySession
import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.core.ads.ConsentManager
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.core.auth.AuthState
import com.biblevault.app.core.network.NetworkHelper
import com.biblevault.app.core.privacy.AgeBand
import com.biblevault.app.core.privacy.AgePolicyState
import com.biblevault.app.core.privacy.AgeVerificationStatus
import com.biblevault.app.core.privacy.AnalyticsConsentHelper
import com.biblevault.app.core.privacy.ServerAgePolicy
import com.biblevault.app.data.preferences.UserPreferencesRepository
import com.biblevault.app.data.remote.AiApiService
import com.biblevault.app.data.remote.AgePolicyDeclareRequestDto
import com.biblevault.app.data.remote.AgePolicyDto
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Coordinates per-account coarse age-band persistence, authenticated server-side
 * age policy synchronization, dynamic AdMob/UMP restrictions, and Analytics consent.
 *
 * Security invariants:
 * - Resets strictly to [AgeBand.UNKNOWN] on logout or account switch to prevent cross-account leakage.
 * - Clears cached ads on every account switch, logout, or eligibility transition.
 * - Never grants verified ADULT_18_PLUS eligibility from a local/self-declared choice alone.
 * - Never stores exact birth dates.
 */
enum class AgeSyncStatus {
    IDLE,
    SYNCING,
    SYNCED,
    BACKEND_UNSUPPORTED,
    UNAUTHENTICATED,
    NETWORK_ERROR,
    SERVER_ERROR
}

@HiltViewModel
class AgePolicyViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesRepository: UserPreferencesRepository,
    private val authRepository: AuthRepository,
    private val aiApiService: AiApiService,
    private val networkHelper: NetworkHelper
) : ViewModel() {

    private val _ageBand = MutableStateFlow(AgeBand.UNKNOWN)
    val ageBand: StateFlow<AgeBand> = _ageBand.asStateFlow()

    val declaredBand: StateFlow<AgeBand> = AgePolicyState.declaredBand
    val verifiedBand: StateFlow<AgeBand?> = AgePolicyState.verifiedBand
    val verificationStatus: StateFlow<AgeVerificationStatus> = AgePolicyState.verificationStatus

    private val _entryReady = MutableStateFlow(false)
    val entryReady = _entryReady.asStateFlow()

    private val _shouldPromptAgeGate = MutableStateFlow(false)
    val shouldPromptAgeGate: StateFlow<Boolean> = _shouldPromptAgeGate.asStateFlow()

    private val _syncMessage = MutableStateFlow<String?>(null)
    val syncMessage: StateFlow<String?> = _syncMessage.asStateFlow()

    private val _syncStatus = MutableStateFlow(AgeSyncStatus.IDLE)
    val syncStatus: StateFlow<AgeSyncStatus> = _syncStatus.asStateFlow()

    private val _serverAgePolicySupported = MutableStateFlow<Boolean?>(null)
    val serverAgePolicySupported: StateFlow<Boolean?> = _serverAgePolicySupported.asStateFlow()

    // Optional AgeKey OIDC session — single in-memory instance, never persisted or logged.
    private val ageKeyCallbackUrl: String = BuildConfig.AGEKEY_CALLBACK_URL
    private val ageKeySession = AgeKeySession(ageKeyCallbackUrl)

    private val _ageKeyProviderConfigured = MutableStateFlow(false)
    private val _ageKeyAvailable = MutableStateFlow(false)
    val ageKeyAvailable: StateFlow<Boolean> = _ageKeyAvailable.asStateFlow()

    private val _ageKeyBusy = MutableStateFlow(false)
    val ageKeyBusy: StateFlow<Boolean> = _ageKeyBusy.asStateFlow()

    @Volatile
    private var activeAccountKey: String? = null

    init {
        // Apply current conservative policy defaults immediately before any SDK work runs.
        // AgePolicyState initializes to UNKNOWN on app launch and resets unconditionally on logout
        // or account switch; do not clobber an already-synced account state during navigation.
        applyCurrentPolicyRuntime()

        // Observe verified HTTPS App Link callbacks strictly bound to this in-memory session.
        viewModelScope.launch {
            AgeKeyCallbackBus.callbacks.collect { uri ->
                handleAgeKeyCallback(uri)
            }
        }

        viewModelScope.launch {
            authRepository.authState.collect { state ->
                when (state) {
                    is AuthState.Authenticated -> {
                        val uid = state.user.uid
                        if (activeAccountKey != uid) {
                            _entryReady.value = false
                            activeAccountKey = uid
                            _syncMessage.value = null
                            ageKeySession.clear()
                            _ageKeyProviderConfigured.value = false
                            _ageKeyAvailable.value = false
                            // Reset state & clear cached ads BEFORE loading the new account
                            AgePolicyState.resetToUnknown()
                            AdManager.clearCachedAdsForPolicyChange()

                            val stored = AgeBand.fromStored(preferencesRepository.ageBandForAccount(uid).first())
                            val gateCompleted = preferencesRepository.ageGateCompletedForAccount(uid).first()
                            AgePolicyState.updateLocalDeclaration(stored)
                            applyCurrentPolicyRuntime()
                            // Do not show before backend sync confirms whether this signed-in user already has a band.
                            _shouldPromptAgeGate.value = false

                            // Synchronize authoritative verified age status from backend for this UID.
                            try {
                                syncPolicyFromServer(uid, allowFirstTimePrompt = !gateCompleted && stored == AgeBand.UNKNOWN)
                            } finally {
                                if (authRepository.currentUser?.uid == uid) _entryReady.value = true
                            }
                        }
                    }
                    is AuthState.SignedOut -> {
                        _entryReady.value = false
                        activeAccountKey = null
                        _syncMessage.value = null
                        _syncStatus.value = AgeSyncStatus.IDLE
                        ageKeySession.clear()
                        _ageKeyProviderConfigured.value = false
                        _ageKeyAvailable.value = false
                        // Clear cached ads & verified status unconditionally on logout
                        AdManager.clearCachedAdsForPolicyChange()
                        AgePolicyState.resetToUnknown()
                        val storedGuest = AgeBand.fromStored(preferencesRepository.ageBandForAccount(null).first())
                        AgePolicyState.updateLocalDeclaration(storedGuest)
                        _entryReady.value = true
                        applyCurrentPolicyRuntime()
                        _shouldPromptAgeGate.value = false
                    }
                    is AuthState.Initializing -> Unit
                }
            }
        }
    }

    override fun onCleared() {
        ageKeySession.clear()
        super.onCleared()
    }

    fun selectAgeBand(band: AgeBand, activity: Activity?) {
        val uid = authRepository.currentUser?.uid
        _shouldPromptAgeGate.value = false
        _syncMessage.value = null

        // Local declaration is always UNVERIFIED until server confirms verification
        AgePolicyState.updateLocalDeclaration(band)
        applyCurrentPolicyRuntime()

        viewModelScope.launch {
            preferencesRepository.saveAgeBandForAccount(uid, band.name)
            preferencesRepository.setAgeGateCompletedForAccount(uid, true)

            if (!uid.isNullOrBlank() && networkHelper.isOnline()) {
                try {
                    val response = aiApiService.declareAgeBand(
                        AgePolicyDeclareRequestDto(declaredAgeBand = band.name)
                    )
                    // Guard against account switch while request was in-flight
                    if (authRepository.currentUser?.uid != uid) return@launch

                    val body = response.body()?.agePolicy
                    if (response.isSuccessful && body != null) {
                        _serverAgePolicySupported.value = true
                        val serverPolicy = body.toDomain()
                        AgePolicyState.updateFromServer(serverPolicy)
                        if (serverPolicy.declaredAgeBand != AgeBand.UNKNOWN) {
                            preferencesRepository.saveAgeBandForAccount(uid, serverPolicy.declaredAgeBand.name)
                        }
                        if (serverPolicy.declaredAgeBand == AgeBand.ADULT_18_PLUS && !serverPolicy.isAgeVerified) {
                            _syncMessage.value = AgePolicyState.restrictionMessage()
                        }
                        applyCurrentPolicyRuntime()
                        if (activity != null && AgePolicyState.currentPolicy.allowAdsAtAll) {
                            ConsentManager.requestConsent(activity, AgePolicyState.currentBand) {
                                AdManager.initialize(activity)
                            }
                        }
                    } else if (response.code() == 404) {
                        _serverAgePolicySupported.value = false
                        _syncStatus.value = AgeSyncStatus.BACKEND_UNSUPPORTED
                        _syncMessage.value = "Age-policy endpoint is not deployed on the server yet. Your selection is saved locally; local Scripture, Bible Q&A, and Stories remain available."
                    } else if (response.code() == 401) {
                        _syncStatus.value = AgeSyncStatus.UNAUTHENTICATED
                        _syncMessage.value = "Please sign in again to sync your age verification status."
                    } else if (response.code() == 403) {
                        _serverAgePolicySupported.value = true
                        // Server rejected unauthorized age upgrade — revert to authoritative server state
                        _syncMessage.value = "Age group cannot be upgraded directly. Submit a correction request for review."
                        syncPolicyFromServer(uid)
                    } else if (response.code() == 503) {
                        _syncStatus.value = AgeSyncStatus.SERVER_ERROR
                        _syncMessage.value = "Age verification service is temporarily unavailable. Local Scripture, Bible Q&A, and Stories remain available."
                    }
                } catch (_: java.io.IOException) {
                    // Distinguish connectivity errors from verification failures; remain fail-closed
                    _syncStatus.value = AgeSyncStatus.NETWORK_ERROR
                    _syncMessage.value = "Network error while contacting the age verification server. Your selection is saved locally."
                } catch (_: Exception) {
                    _syncStatus.value = AgeSyncStatus.SERVER_ERROR
                    _syncMessage.value = "Could not verify age status with the server. Your selection is saved locally."
                }
            } else if (band == AgeBand.ADULT_18_PLUS) {
                _syncMessage.value = AgePolicyState.restrictionMessage()
            }
        }
    }

    /**
     * Submits a legitimate server-side age verification / correction request for review.
     * Never self-approves adult access; reports honest status when backend is unavailable or un-deployed.
     */
    fun requestAdultAgeVerification(
        reason: String,
        onResult: (Result<String>) -> Unit
    ) {
        val uid = authRepository.currentUser?.uid
        if (uid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("Please sign in to submit an age verification request.")))
            return
        }
        if (!networkHelper.isOnline()) {
            onResult(Result.failure(IllegalStateException("You are offline. Connect to the internet to submit a verification request.")))
            return
        }
        viewModelScope.launch {
            try {
                val resp = aiApiService.submitAgeCorrectionRequest(
                    com.biblevault.app.data.remote.AgeCorrectionRequestDto(
                        requestedAgeBand = AgeBand.ADULT_18_PLUS.name,
                        reason = reason.trim().take(300)
                    )
                )
                val body = resp.body()
                when {
                    resp.isSuccessful && body?.success == true -> {
                        _serverAgePolicySupported.value = true
                        AgePolicyState.setBackendSyncIssue(null)
                        _syncMessage.value = "Age verification request submitted for review."
                        // Immediately refresh authoritative server status (transitions UI to PENDING_REVIEW without reinstall)
                        syncPolicyFromServer(uid)
                        onResult(Result.success(body.requestId ?: "pending_review"))
                    }
                    resp.code() == 404 -> {
                        _serverAgePolicySupported.value = false
                        val msg = "The server update for 18+ age verification is not deployed yet. Local Scripture, Bible Q&A, and Stories remain available."
                        AgePolicyState.setBackendSyncIssue(msg)
                        _syncMessage.value = msg
                        onResult(Result.failure(IllegalStateException(msg)))
                    }
                    resp.code() == 409 -> {
                        val msg = "Your 18+ verification request is already pending manual review."
                        _syncMessage.value = msg
                        // Refresh server status so PENDING_REVIEW reflects immediately without reinstalling
                        syncPolicyFromServer(uid)
                        onResult(Result.failure(IllegalStateException(msg)))
                    }
                    else -> {
                        val msg = body?.message ?: "Unable to submit verification request (HTTP ${resp.code()})."
                        _syncMessage.value = msg
                        onResult(Result.failure(IllegalStateException(msg)))
                    }
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Network error while submitting verification request."
                _syncMessage.value = msg
                onResult(Result.failure(IllegalStateException(msg)))
            }
        }
    }

    fun skipAgeGateForOffline() {
        val uid = authRepository.currentUser?.uid
        _shouldPromptAgeGate.value = false
        AgePolicyState.updateLocalDeclaration(AgeBand.UNKNOWN)
        applyCurrentPolicyRuntime()
        viewModelScope.launch {
            preferencesRepository.setAgeGateCompletedForAccount(uid, true)
        }
    }

    fun maybeRequestConsentForCurrentBand(activity: Activity) {
        val policy = AgePolicyState.currentPolicy
        if (policy.allowAdsAtAll) {
            ConsentManager.requestConsent(activity, policy.ageBand) {
                AdManager.initialize(activity)
            }
        }
    }

    /**
     * Requests age verification only when an unverified user explicitly needs restricted live AI.
     * Never prompts already-verified accounts.
     */
    fun promptVerificationIfNeededForLiveAi(): Boolean {
        if (!com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
            _shouldPromptAgeGate.value = false
            return false
        }
        if (AgePolicyState.currentPolicy.isAgeVerified) {
            _shouldPromptAgeGate.value = false
            return false
        }
        _shouldPromptAgeGate.value = true
        return true
    }

    /**
     * Refreshes the authenticated user's authoritative server-side age policy
     * without requiring logout or reinstallation.
     */
    fun refreshAgePolicy() {
        val uid = authRepository.currentUser?.uid ?: return
        viewModelScope.launch {
            syncPolicyFromServer(uid)
        }
    }

    /**
     * Initiates optional existing-AgeKey OIDC verification ONLY on explicit user tap.
     * Uses AndroidX Custom Tabs (never WebView), keeps one in-memory session, and never
     * persists or logs URLs, states, nonces, or tokens.
     */
    fun startAgeKeyVerification(launchContext: Context) {
        val uid = authRepository.currentUser?.uid
        if (uid.isNullOrBlank()) {
            _syncMessage.value = "Please sign in to verify with AgeKey."
            return
        }
        if (!_ageKeyAvailable.value || _ageKeyBusy.value) return
        if (!networkHelper.isOnline()) {
            _syncMessage.value = "You are offline. Connect to the internet to use AgeKey."
            return
        }

        _ageKeyBusy.value = true
        _syncMessage.value = null
        viewModelScope.launch {
            try {
                val resp = aiApiService.createAgeKeyChallenge()
                if (authRepository.currentUser?.uid != uid) {
                    ageKeySession.clear()
                    return@launch
                }
                val body = resp.body()
                val authUrl = body?.authorizationUrl
                val state = body?.state
                val nonce = body?.nonce
                if (!resp.isSuccessful || body?.success != true ||
                    authUrl.isNullOrBlank() || state.isNullOrBlank() || nonce.isNullOrBlank()
                ) {
                    ageKeySession.clear()
                    _syncMessage.value = when (resp.code()) {
                        409 -> "Account already verified or requires manual review."
                        503 -> "AgeKey verification is currently unavailable. Manual review remains available."
                        else -> "Unable to start AgeKey verification. Please try again later."
                    }
                    return@launch
                }

                val safeUri: Uri = ageKeySession.begin(uid, authUrl, state, nonce) ?: run {
                    ageKeySession.clear()
                    _syncMessage.value = "AgeKey configuration is invalid. Manual review remains available."
                    return@launch
                }

                CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .build()
                    .launchUrl(launchContext, safeUri)
            } catch (_: Exception) {
                ageKeySession.clear()
                _syncMessage.value = "Unable to open AgeKey right now. Manual review remains available."
            } finally {
                _ageKeyBusy.value = false
            }
        }
    }

    private fun handleAgeKeyCallback(uri: Uri) {
        val uid = authRepository.currentUser?.uid
        if (uid.isNullOrBlank()) {
            ageKeySession.clear()
            return
        }
        val payload = ageKeySession.finish(uid, uri)
        if (payload == null) {
            _syncMessage.value = "AgeKey verification cancelled or expired. You can try again or request manual review."
            return
        }
        if (!networkHelper.isOnline()) {
            _syncMessage.value = "You are offline. Please retry AgeKey verification when connected."
            return
        }

        _ageKeyBusy.value = true
        viewModelScope.launch {
            try {
                // Single-use submission — never retry the same result payload.
                val verifyResp = aiApiService.verifyAgeKeyAssertion(payload)
                if (authRepository.currentUser?.uid != uid) return@launch

                val body = verifyResp.body()
                val state = body?.verificationState?.lowercase()
                _syncMessage.value = when {
                    verifyResp.isSuccessful && state == "verified" ->
                        "Age verification confirmed by server."
                    state == "pending_review" ->
                        "Your verification request is already pending manual review."
                    state == "rejected" || verifyResp.code() == 403 ->
                        "AgeKey did not confirm 18+ eligibility. Existing restrictions remain in place."
                    verifyResp.code() == 409 ->
                        "This verification challenge was already used or requires administrator review."
                    else ->
                        "AgeKey verification could not be completed. Manual review remains available."
                }
                // Always refresh authoritative server policy & quota — callback alone never unlocks features.
                syncPolicyFromServer(uid)
                runCatching {
                    aiApiService.fetchDailyQuota(com.biblevault.app.data.remote.AiQuotaRequestDto())
                }
            } catch (_: Exception) {
                _syncMessage.value = "Could not complete AgeKey verification. Manual review remains available."
                syncPolicyFromServer(uid)
            } finally {
                _ageKeyBusy.value = false
            }
        }
    }

    private fun recomputeAgeKeyAvailability() {
        val callbackValid = Regex("https://[a-z0-9.-]+/agekey/callback").matches(ageKeyCallbackUrl)
        val status = AgePolicyState.verificationStatus.value
        val declared = AgePolicyState.declaredBand.value
        val eligibleStatus = (status == AgeVerificationStatus.UNVERIFIED ||
            status == AgeVerificationStatus.PENDING_REVIEW) &&
            !AgePolicyState.currentPolicy.isAgeVerified &&
            (declared == AgeBand.UNKNOWN || declared == AgeBand.ADULT_18_PLUS)
        _ageKeyAvailable.value = !authRepository.currentUser?.uid.isNullOrBlank() &&
            callbackValid &&
            _ageKeyProviderConfigured.value &&
            eligibleStatus
    }

    private suspend fun refreshProvidersForAgeKey(uid: String) {
        if (!Regex("https://[a-z0-9.-]+/agekey/callback").matches(ageKeyCallbackUrl)) {
            _ageKeyProviderConfigured.value = false
            recomputeAgeKeyAvailability()
            return
        }
        try {
            val resp = aiApiService.fetchAgeVerificationProviders()
            if (authRepository.currentUser?.uid != uid) return
            val hasEnabledAgeKey = resp.isSuccessful &&
                resp.body()?.providers?.any {
                    it.id.equals("agekey_oidc", ignoreCase = true) && it.enabled && it.configured
                } == true
            _ageKeyProviderConfigured.value = hasEnabledAgeKey
        } catch (_: Exception) {
            _ageKeyProviderConfigured.value = false
        }
        recomputeAgeKeyAvailability()
    }

    private suspend fun syncPolicyFromServer(uid: String, allowFirstTimePrompt: Boolean = false) {
        if (!networkHelper.isOnline()) {
            _syncStatus.value = AgeSyncStatus.NETWORK_ERROR
            if (allowFirstTimePrompt) {
                _shouldPromptAgeGate.value = true
            }
            return
        }
        _syncStatus.value = AgeSyncStatus.SYNCING
        try {
            val response = aiApiService.fetchAgePolicy()
            if (authRepository.currentUser?.uid != uid) return
            val dto = response.body()?.agePolicy
            when {
                response.isSuccessful && dto != null -> {
                    _serverAgePolicySupported.value = true
                    _syncStatus.value = AgeSyncStatus.SYNCED
                    AgePolicyState.setBackendSyncIssue(null)
                    val serverPolicy = dto.toDomain()
                    AgePolicyState.updateFromServer(serverPolicy)
                    val alreadyHasServerState =
                        serverPolicy.declaredAgeBand != AgeBand.UNKNOWN ||
                            serverPolicy.isAgeVerified ||
                            serverPolicy.verificationStatus != AgeVerificationStatus.UNVERIFIED
                    if (serverPolicy.declaredAgeBand != AgeBand.UNKNOWN) {
                        preferencesRepository.saveAgeBandForAccount(uid, serverPolicy.declaredAgeBand.name)
                    }
                    if (alreadyHasServerState) {
                        preferencesRepository.setAgeGateCompletedForAccount(uid, true)
                        _shouldPromptAgeGate.value = false
                    } else if (allowFirstTimePrompt) {
                        _shouldPromptAgeGate.value = true
                    }
                    applyCurrentPolicyRuntime()
                    refreshProvidersForAgeKey(uid)
                }
                response.code() == 404 -> {
                    _serverAgePolicySupported.value = false
                    _syncStatus.value = AgeSyncStatus.BACKEND_UNSUPPORTED
                    val msg = "The server update for 18+ age verification is not deployed yet. Local Scripture, Bible Q&A, and Stories remain available."
                    AgePolicyState.setBackendSyncIssue(msg)
                    _syncMessage.value = msg
                    if (allowFirstTimePrompt) {
                        _shouldPromptAgeGate.value = true
                    }
                }
                response.code() == 401 -> {
                    _syncStatus.value = AgeSyncStatus.UNAUTHENTICATED
                    AgePolicyState.setBackendSyncIssue(null)
                    _syncMessage.value = "Please sign in again to sync your age verification status."
                }
                else -> {
                    _syncStatus.value = AgeSyncStatus.SERVER_ERROR
                    val msg = "Unable to reach the age verification service right now (HTTP ${response.code()}). Local Scripture, Bible Q&A, and Stories remain available."
                    AgePolicyState.setBackendSyncIssue(msg)
                    _syncMessage.value = msg
                    if (allowFirstTimePrompt) {
                        _shouldPromptAgeGate.value = true
                    }
                }
            }
        } catch (_: java.io.IOException) {
            _syncStatus.value = AgeSyncStatus.NETWORK_ERROR
            AgePolicyState.setBackendSyncIssue("Network error while checking age verification status. Please check your connection and try again.")
            if (allowFirstTimePrompt) {
                _shouldPromptAgeGate.value = true
            }
        } catch (_: Exception) {
            _syncStatus.value = AgeSyncStatus.SERVER_ERROR
            AgePolicyState.setBackendSyncIssue("Age verification service is temporarily unavailable. Please try again shortly.")
            if (allowFirstTimePrompt) {
                _shouldPromptAgeGate.value = true
            }
        }
    }

    private fun applyCurrentPolicyRuntime() {
        val policy = AgePolicyState.currentPolicy
        _ageBand.value = policy.ageBand
        AdManager.applyAgePolicy(context, policy)
        AnalyticsConsentHelper.applyPolicy(context, policy)
    }

    private fun AgePolicyDto.toDomain(): ServerAgePolicy {
        val status = AgeVerificationStatus.fromStored(verificationStatus)
        val verified = if (isAgeVerified && status == AgeVerificationStatus.VERIFIED) {
            verifiedAgeBand?.let { AgeBand.fromStored(it) }?.takeIf { it != AgeBand.UNKNOWN }
        } else {
            null
        }
        val source = verificationSource ?: "NONE"
        val fromPlaySignals = source.equals("PLAY_AGE_SIGNALS", ignoreCase = true)
        val declared = AgeBand.fromStored(declaredAgeBand)
        val basis = aiEligibilityBasis ?: "none"
        val closedTestEligible =
            basis.equals("closed_adult_test", ignoreCase = true) &&
                aiAgeEligible &&
                declared == AgeBand.ADULT_18_PLUS &&
                (status == AgeVerificationStatus.UNVERIFIED || verified == AgeBand.ADULT_18_PLUS)
        return ServerAgePolicy(
            declaredAgeBand = declared,
            verifiedAgeBand = verified,
            effectiveEligibilityBand = AgeBand.fromStored(effectiveEligibilityBand),
            verificationStatus = status,
            verificationSource = source,
            isAgeVerified = verified != null,
            requiresAgeVerification = verified == null,
            aiEligibilityBasis = basis,
            aiAgeEligible = (verified == AgeBand.ADULT_18_PLUS || closedTestEligible) && aiAgeEligible,
            adAgeEligible = (verified == AgeBand.ADULT_18_PLUS || closedTestEligible) && !fromPlaySignals && adAgeEligible,
            analyticsAgeEligible = verified == AgeBand.ADULT_18_PLUS && !fromPlaySignals && analyticsAgeEligible,
            personalizationAllowed = verified == AgeBand.ADULT_18_PLUS && !fromPlaySignals && adAgeEligible && personalizationAllowed
        )
    }
}

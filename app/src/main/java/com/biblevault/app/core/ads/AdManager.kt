package com.biblevault.app.core.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.biblevault.app.BuildConfig
import com.biblevault.app.core.privacy.AgeBand
import com.biblevault.app.core.privacy.AgeCompliancePolicy
import com.biblevault.app.core.privacy.AgePolicy
import com.biblevault.app.core.privacy.AgePolicyState
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AdManager controls Google Mobile Ads lifecycle, interstitial preloading,
 * native ad caching/refresh throttling, and strict conservative frequency capping.
 *
 * Rules:
 * 1. Respects UMP consent (`ConsentManager.canRequestAds`) before initializing or requesting ads.
 * 2. Shows at most one interstitial after every two completed AI responses (RESPONSES_PER_INTERSTITIAL = 2)
 *    with an additional 60-second cooldown and never interrupts speech playback.
 * 3. Caches Ask AI native ads and enforces a minimum 60-second refresh interval so a new ad is
 *    never requested on every submitted question.
 * 4. Runs all Google Mobile Ads SDK calls on the main thread.
 * 5. Uses Google's official test ad units during development and production units in release builds.
 */
object AdManager {
    const val TAG = "BibleVaultAds"

    // Number of completed AI responses required before an interstitial can display
    const val RESPONSES_PER_INTERSTITIAL = 2

    // Minimum cooldown between interstitials to protect user experience (60 seconds)
    private const val MIN_COOLDOWN_BETWEEN_ADS_MS = 60 * 1000L

    // Minimum refresh interval for Ask AI Native Ad (60 seconds per AdMob guidance)
    private const val MIN_NATIVE_REFRESH_INTERVAL_MS = 60 * 1000L

    // Minimum backoff after a failed native ad load (30 seconds)
    private const val MIN_NATIVE_RETRY_INTERVAL_MS = 30 * 1000L

    private val _isProUserFlow = MutableStateFlow(false)
    val isProUserFlow: StateFlow<Boolean> = _isProUserFlow.asStateFlow()

    @Volatile
    var isProUser: Boolean = false
        set(value) {
            field = value
            _isProUserFlow.value = value
            if (value) {
                closeAdGate()
            }
        }

    // Tracks last rewarded ad completion so a second interstitial never interrupts right after a reward
    private const val MIN_INTERSTITIAL_AFTER_REWARD_MS = 90 * 1000L

    @Volatile
    private var lastRewardedAdCompletedMs: Long = 0L

    /**
     * Immediately closes the ad gate and destroys all cached ads (used on Pro purchase,
     * reviewer entitlement, billing uncertainty, consent withdrawal, logout, or account switch).
     */
    @Synchronized
    fun closeAdGate() {
        billingEpoch++
        _freeAccount.value = null
        ConsentManager.resetSession()
        invalidateAdCache()
    }

    private val _freeAccount = MutableStateFlow<String?>(null)
    val freeAccount = _freeAccount.asStateFlow()
    private var billingEpoch = 0L
    private val cacheEpoch = java.util.concurrent.atomic.AtomicLong()

    @Synchronized
    fun beginPlanCheck(): Long = ++billingEpoch

    @Synchronized
    fun isLatestPlanCheck(ticket: Long): Boolean = ticket == billingEpoch

    @Synchronized
    fun denyPlanCheck(ticket: Long) {
        if (ticket == billingEpoch) closeAdGate()
    }

    @Synchronized
    fun confirmFree(uid: String, ticket: Long) {
        if (billingEpoch == ticket && !isProUser && uid == signedInUid()) {
            _freeAccount.value = uid
        }
    }

    private fun signedInUid() = runCatching {
        com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
    }.getOrNull()

    fun invalidateAdCache() {
        cacheEpoch.incrementAndGet()
        runOnMainThread { clearAdsForProUser() }
    }

    fun isCurrentFree(uid: String): Boolean =
        !isProUser && _freeAccount.value == uid && signedInUid() == uid

    fun mayShowAds(): Boolean {
        val uid = _freeAccount.value ?: return false
        return !isProUser && ConsentManager.canRequestAdsFlow.value &&
            AgePolicyState.currentPolicy.allowAdsAtAll && uid == signedInUid()
    }

    /**
     * Builds an AdRequest honoring non-personalized mode (`npa=1`) whenever personalization is disallowed.
     */
    fun buildAdRequest(): AdRequest {
        val builder = AdRequest.Builder()
        if (!AgePolicyState.currentPolicy.allowPersonalizedAds) {
            val extras = android.os.Bundle().apply { putString("npa", "1") }
            builder.addNetworkExtrasBundle(com.google.ads.mediation.admob.AdMobAdapter::class.java, extras)
        }
        return builder.build()
    }

    private val isInitialized = AtomicBoolean(false)
    private val isSdkReady = AtomicBoolean(false)
    private val isLoadingInterstitial = AtomicBoolean(false)
    private val isShowingInterstitial = AtomicBoolean(false)
    private val isLoadingRewarded = AtomicBoolean(false)
    private val isShowingRewarded = AtomicBoolean(false)
    private val isLoadingNativeAd = AtomicBoolean(false)
    private val pendingNativeLoad = AtomicBoolean(false)
    private val pendingRewardedLoad = AtomicBoolean(false)

    private var interstitialAd: InterstitialAd? = null
    private var rewardedAd: RewardedAd? = null
    private var lastInterstitialShowTimeMs: Long = 0L
    private var completedResponsesCount: Int = 0

    private var lastNativeLoadTimeMs: Long = 0L
    private var lastNativeFailureTimeMs: Long = 0L

    private val _nativeAd = MutableStateFlow<NativeAd?>(null)
    val nativeAd: StateFlow<NativeAd?> = _nativeAd.asStateFlow()

    private val _isNativeAdLoading = MutableStateFlow(false)
    val isNativeAdLoading: StateFlow<Boolean> = _isNativeAdLoading.asStateFlow()

    private val _nativeAdFailed = MutableStateFlow(false)
    val nativeAdFailed: StateFlow<Boolean> = _nativeAdFailed.asStateFlow()

    private val _isRewardedAdReady = MutableStateFlow(false)
    val isRewardedAdReady: StateFlow<Boolean> = _isRewardedAdReady.asStateFlow()

    private val _isRewardedAdLoading = MutableStateFlow(false)
    val isRewardedAdLoading: StateFlow<Boolean> = _isRewardedAdLoading.asStateFlow()

    private fun runOnMainThread(action: () -> Unit) {
        try {
            val mainLooper = Looper.getMainLooper()
            if (mainLooper == null || Looper.myLooper() == mainLooper) {
                action()
            } else {
                Handler(mainLooper).post(action)
            }
        } catch (_: Throwable) {
            // Plain JVM unit test fallback where Android Looper is unmocked
            action()
        }
    }

    private fun postDelayedMain(delayMs: Long, action: () -> Unit) {
        try {
            val mainLooper = Looper.getMainLooper()
            if (mainLooper != null) {
                Handler(mainLooper).postDelayed(action, delayMs)
            } else {
                action()
            }
        } catch (_: Throwable) {
            action()
        }
    }

    private fun logI(msg: String) {
        try {
            Log.i(TAG, msg)
        } catch (_: Throwable) {
            println("[$TAG] $msg")
        }
    }

    private fun logW(msg: String, tr: Throwable? = null) {
        try {
            if (tr != null) Log.w(TAG, msg, tr) else Log.w(TAG, msg)
        } catch (_: Throwable) {
            println("[$TAG] $msg")
        }
    }

    private fun logD(msg: String) {
        try {
            Log.d(TAG, msg)
        } catch (_: Throwable) {
            println("[$TAG] $msg")
        }
    }

    private fun logE(msg: String, tr: Throwable? = null) {
        try {
            if (tr != null) Log.e(TAG, msg, tr) else Log.e(TAG, msg)
        } catch (_: Throwable) {
            println("[$TAG] $msg")
        }
    }

    @Volatile
    private var lastAppliedAgeBand: AgeBand = AgeBand.UNKNOWN

    /**
     * Applies age-based Google Mobile Ads RequestConfiguration (TFCD, TFUA, maxAdContentRating)
     * BEFORE SDK initialization and clears cached ads whenever the active age band changes.
     */
    fun applyAgePolicy(context: Context?, ageBand: AgeBand) {
        val policy = AgePolicy.resolve(ageBand)
        AgePolicyState.update(ageBand)
        applyAgePolicyInternal(context, policy)
    }

    fun applyAgePolicy(context: Context?, policy: AgeCompliancePolicy) {
        applyAgePolicyInternal(context, policy)
    }

    private fun applyAgePolicyInternal(context: Context?, policy: AgeCompliancePolicy) {
        val bandChanged = lastAppliedAgeBand != policy.ageBand
        lastAppliedAgeBand = policy.ageBand

        if (!policy.allowAdsAtAll) ConsentManager.resetSession()
        if (bandChanged || !policy.allowAdsAtAll) {
            clearCachedAdsForPolicyChange()
        }

        if (context == null) return

        runOnMainThread {
            try {
                val builder = RequestConfiguration.Builder()
                    .setTagForChildDirectedTreatment(
                        if (policy.requiresChildDirectedTag) {
                            RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_TRUE
                        } else {
                            RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_FALSE
                        }
                    )
                    .setTagForUnderAgeOfConsent(
                        if (policy.requiresUnderAgeOfConsentTag) {
                            RequestConfiguration.TAG_FOR_UNDER_AGE_OF_CONSENT_TRUE
                        } else {
                            RequestConfiguration.TAG_FOR_UNDER_AGE_OF_CONSENT_FALSE
                        }
                    )
                    .setMaxAdContentRating(policy.maxAdContentRating.admobRatingValue)

                if (AdConfig.isTestMode()) {
                    val testDeviceIds = buildList {
                        add(AdRequest.DEVICE_ID_EMULATOR)
                        val configuredId = BuildConfig.ADMOB_TEST_DEVICE_ID.trim()
                        if (AdConfig.isValidSdkTestDeviceId(configuredId)) {
                            add(configuredId.uppercase())
                        }
                    }
                    builder.setTestDeviceIds(testDeviceIds)
                }

                MobileAds.setRequestConfiguration(builder.build())
            } catch (_: Throwable) {
                // Safe no-op in plain JVM unit tests
            }
        }
    }

    /**
     * Clears all cached interstitial, rewarded, and native ads (used on age change, logout,
     * or account switch so inappropriate cached ads can never be reused).
     */
    fun clearCachedAdsForPolicyChange() {
        cacheEpoch.incrementAndGet()
        interstitialAd = null
        isLoadingInterstitial.set(false)
        rewardedAd = null
        isLoadingRewarded.set(false)
        pendingRewardedLoad.set(false)
        _isRewardedAdReady.value = false
        _isRewardedAdLoading.value = false
        completedResponsesCount = 0
        destroyNativeAd()
    }

    /**
     * Initialize Google Mobile Ads SDK safely on the main thread after consent AND age policy permit ads.
     */
    fun initialize(context: Context) {
        val appContext = context.applicationContext
        val policy = AgePolicyState.currentPolicy
        if (isProUser) {
            logI("[AdMob Init] Pro subscription active. Skipping ad SDK initialization.")
            return
        }
        if (!policy.allowAdsAtAll) {
            logI("[AdMob Init] Age policy (${policy.ageBand}) suppresses ads. Skipping SDK initialization.")
            clearCachedAdsForPolicyChange()
            return
        }
        if (!ConsentManager.canRequestAds(appContext)) {
            logI("[AdMob Init] Consent does not permit requesting ads yet. Deferring initialization.")
            return
        }
        if (!isInitialized.compareAndSet(false, true)) return

        runOnMainThread {
            try {
                logI("[AdMob Init] Initializing Google Mobile Ads SDK. (isTestMode=${AdConfig.isTestMode()}, ageBand=${policy.ageBand}, AppID=${AdConfig.appId})")
                applyAgePolicy(appContext, AgePolicyState.currentPolicy)

                if (AdConfig.isTestMode() && AdConfig.isSsvTestBuild()) {
                    if (AdConfig.isSsvTestDeviceConfirmed()) {
                        logI("[AdMob SSV Test Mode] Confirmed SDK test-device mode enabled.")
                    } else {
                        logW("[AdMob SSV Test Mode BLOCKED] Missing valid 32-hex SDK test-device ID from Logcat. Rewarded ad requests are blocked to protect against live ad traffic.")
                    }
                }

                MobileAds.initialize(appContext) { initializationStatus ->
                    isSdkReady.set(true)
                    logI("[AdMob Init Success] SDK initialized. Status map: ${initializationStatus.adapterStatusMap.keys}")
                    preloadInterstitial(appContext)
                    preloadRewardedAd(appContext)
                    if (pendingNativeLoad.getAndSet(false)) {
                        loadNativeAdIfNeeded(appContext)
                    }
                    if (pendingRewardedLoad.getAndSet(false)) {
                        preloadRewardedAd(appContext)
                    }
                }
            } catch (e: Exception) {
                isInitialized.set(false)
                isSdkReady.set(false)
                logW("[AdMob Init Warning] AdMob initialization warning: ${e.message}", e)
            }
        }
    }

    /**
     * Check if an interstitial is currently eligible to be displayed.
     * Criteria:
     * - Interstitial is fully loaded and ready
     * - Not already displaying an ad
     * - Cooldown period has elapsed
     * - At least RESPONSES_PER_INTERSTITIAL responses completed
     */
    fun canShowInterstitial(): Boolean {
        if (!mayShowAds()) return false
        if (interstitialAd == null) return false
        if (isShowingInterstitial.get()) return false

        val now = System.currentTimeMillis()
        // Never show an interstitial shortly after a rewarded ad answer
        if (lastRewardedAdCompletedMs > 0L && (now - lastRewardedAdCompletedMs) < MIN_INTERSTITIAL_AFTER_REWARD_MS) {
            return false
        }
        val timeSinceLast = now - lastInterstitialShowTimeMs
        val isCooldownPassed = timeSinceLast >= MIN_COOLDOWN_BETWEEN_ADS_MS
        val isThresholdMet = completedResponsesCount >= RESPONSES_PER_INTERSTITIAL

        return isCooldownPassed && isThresholdMet
    }

    /**
     * Preload an interstitial ad in the background on the main thread.
     * Prevents duplicate requests and respects consent and Pro status.
     */
    fun preloadInterstitial(context: Context) {
        val appContext = context.applicationContext
        if (!mayShowAds()) return
        if (!ConsentManager.canRequestAds(appContext)) return
        if (!isSdkReady.get()) {
            initialize(appContext)
            return
        }
        if (interstitialAd != null) {
            logD("[AdMob Preload] Interstitial ad is already loaded and ready.")
            return
        }
        if (!isLoadingInterstitial.compareAndSet(false, true)) {
            logD("[AdMob Preload] Interstitial load is already in progress. Skipping duplicate request.")
            return
        }

        val unitId = AdConfig.interstitialAdUnitId
        if (unitId.isBlank()) {
            isLoadingInterstitial.set(false)
            return
        }

        val epoch = cacheEpoch.get()
        runOnMainThread {
            if (epoch != cacheEpoch.get() || !mayShowAds()) {
                isLoadingInterstitial.set(false)
                return@runOnMainThread
            }
            logI("[AdMob Preload Attempt] Requesting interstitial ad with Unit ID: '$unitId' (isTestMode=${AdConfig.isTestMode()})")

            val adRequest = buildAdRequest()

            InterstitialAd.load(
                appContext,
                unitId,
                adRequest,
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        val responseId = ad.responseInfo.responseId ?: "none"
                        logI("[AdMob Loaded] Interstitial ad loaded successfully. Response ID: $responseId")
                        if (epoch != cacheEpoch.get() || !mayShowAds()) {
                            interstitialAd = null
                            isLoadingInterstitial.set(false)
                            return
                        }
                        interstitialAd = ad
                        isLoadingInterstitial.set(false)
                    }

                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                        val errorReason = when (loadAdError.code) {
                            AdRequest.ERROR_CODE_INTERNAL_ERROR -> "ERROR_CODE_INTERNAL_ERROR (0)"
                            AdRequest.ERROR_CODE_INVALID_REQUEST -> "ERROR_CODE_INVALID_REQUEST (1)"
                            AdRequest.ERROR_CODE_NETWORK_ERROR -> "ERROR_CODE_NETWORK_ERROR (2 - Network offline/timeout)"
                            AdRequest.ERROR_CODE_NO_FILL -> "ERROR_CODE_NO_FILL (3 - Check AdMob account approval, billing & fill rate)"
                            else -> "CODE_${loadAdError.code}"
                        }
                        logW(
                            "[AdMob Load Failure] Code: ${loadAdError.code} ($errorReason) - ${loadAdError.message}. Domain: ${loadAdError.domain}"
                        )
                        interstitialAd = null
                        isLoadingInterstitial.set(false)
                    }
                }
            )
        }
    }

    /**
     * Record a completed AI response and evaluate whether an interstitial should display.
     * Called whenever a BibleNova AI response completes streaming successfully.
     *
     * GUARANTEE: Never blocks user workflow and never interrupts active voice playback.
     */
    fun onAiResponseCompleted(
        activity: Activity?,
        isVoiceSpeaking: Boolean = false,
        onCompleted: () -> Unit = {}
    ) {
        if (isProUser) {
            onCompleted()
            return
        }
        completedResponsesCount++
        logI(
            "[AI Response Count] Completed AI response count: $completedResponsesCount (Threshold: $RESPONSES_PER_INTERSTITIAL)"
        )

        // Ensure interstitial is preloading if not ready
        if (interstitialAd == null && activity != null && !activity.isFinishing && !activity.isDestroyed) {
            preloadInterstitial(activity.applicationContext)
        }

        if (isVoiceSpeaking) {
            logI("[AdMob Show Skipped] AI speech playback is active; never interrupting voice playback.")
            onCompleted()
            return
        }

        if (completedResponsesCount >= RESPONSES_PER_INTERSTITIAL) {
            if (canShowInterstitial()) {
                logI("[AdMob Show Trigger] Response threshold met ($completedResponsesCount >= $RESPONSES_PER_INTERSTITIAL) and ad ready. Showing interstitial.")
                showInterstitialIfAllowed(activity, onCompleted)
            } else {
                logI(
                    "[AdMob Show Skipped] Response threshold met ($completedResponsesCount), but ad is not ready or in cooldown " +
                    "(adReady=${interstitialAd != null}, isShowing=${isShowingInterstitial.get()}). Allowing user to continue immediately."
                )
                onCompleted()
            }
        } else {
            val remaining = RESPONSES_PER_INTERSTITIAL - completedResponsesCount
            logI("[AdMob Progress] $remaining more AI response(s) required before next interstitial break.")
            onCompleted()
        }
    }

    /**
     * Show an interstitial ad if conditions are met.
     *
     * GUARANTEE: Never blocks the user. onCompleted is always invoked.
     */
    fun showInterstitialIfAllowed(activity: Activity?, onCompleted: () -> Unit = {}) {
        val ad = interstitialAd
        val isShowing = isShowingInterstitial.get()

        logI(
            "[AdMob Show Attempt] completedResponses=$completedResponsesCount/$RESPONSES_PER_INTERSTITIAL, " +
            "adReady=${ad != null}, isShowing=$isShowing, " +
            "activityValid=${activity != null && !activity.isFinishing && !activity.isDestroyed}"
        )

        if (ad == null || !canShowInterstitial() || activity == null || activity.isFinishing || activity.isDestroyed || isShowing) {
            logI("[AdMob Show] Not eligible to show ad. Continuing user workflow immediately with zero delay.")
            onCompleted()
            if (activity != null && !activity.isFinishing && !activity.isDestroyed && ad == null) {
                preloadInterstitial(activity.applicationContext)
            }
            return
        }

        if (!isShowingInterstitial.compareAndSet(false, true)) {
            logW("[AdMob Show] Another interstitial is already displaying. Skipping duplicate.")
            onCompleted()
            return
        }

        val epoch = cacheEpoch.get()
        runOnMainThread {
            if (epoch != cacheEpoch.get() || !mayShowAds()) {
                isShowingInterstitial.set(false)
                onCompleted()
                return@runOnMainThread
            }
            if (activity.isFinishing || activity.isDestroyed) {
                isShowingInterstitial.set(false)
                onCompleted()
                return@runOnMainThread
            }

            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdShowedFullScreenContent() {
                    logI("[AdMob Showed] Interstitial ad full-screen content is being displayed.")
                    lastInterstitialShowTimeMs = System.currentTimeMillis()
                    completedResponsesCount = 0
                }

                override fun onAdImpression() {
                    logI("[AdMob Impression] Interstitial ad impression recorded.")
                }

                override fun onAdDismissedFullScreenContent() {
                    logI("[AdMob Dismissed] Interstitial ad dismissed by user. Allowing user to continue.")
                    interstitialAd = null
                    isShowingInterstitial.set(false)
                    onCompleted()
                    preloadInterstitial(activity.applicationContext)
                }

                override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                    logW("[AdMob Show Failure] Code: ${adError.code}: ${adError.message}. Allowing user to continue.")
                    interstitialAd = null
                    isShowingInterstitial.set(false)
                    onCompleted()
                    preloadInterstitial(activity.applicationContext)
                }
            }

            try {
                logI("[AdMob Show] Presenting interstitial ad on activity.")
                if (!mayShowAds()) {
                    isShowingInterstitial.set(false)
                    onCompleted()
                    return@runOnMainThread
                }
                ad.show(activity)
            } catch (e: Exception) {
                logE("[AdMob Show Error] Exception displaying interstitial: ${e.message}. Continuing immediately.", e)
                interstitialAd = null
                isShowingInterstitial.set(false)
                onCompleted()
                preloadInterstitial(activity.applicationContext)
            }
        }
    }

    /**
     * Loads and caches an Ask AI Native Ad when the screen is eligible, respecting consent,
     * Pro entitlement, SDK readiness, and AdMob's 60-second refresh throttle so a new ad is
     * never requested on every submitted question.
     */
    fun loadNativeAdIfNeeded(context: Context) {
        val appContext = context.applicationContext
        if (!mayShowAds()) {
            clearCachedAdsForPolicyChange()
            return
        }
        if (!AdConfig.isNativeAdConfigured()) {
            logI("[AdMob Native] Native Ad Unit ID not configured for this build variant. Skipping native ad request.")
            _isNativeAdLoading.value = false
            _nativeAdFailed.value = true
            return
        }
        if (!ConsentManager.canRequestAds(appContext)) {
            logI("[AdMob Native] Consent does not permit requesting ads yet.")
            return
        }
        if (!isSdkReady.get()) {
            pendingNativeLoad.set(true)
            initialize(appContext)
            return
        }

        val now = System.currentTimeMillis()
        val cachedAd = _nativeAd.value
        if (cachedAd != null && (now - lastNativeLoadTimeMs) < MIN_NATIVE_REFRESH_INTERVAL_MS) {
            logD("[AdMob Native] Reusing cached NativeAd within 60s refresh window.")
            return
        }
        if (cachedAd == null && lastNativeFailureTimeMs > 0L && (now - lastNativeFailureTimeMs) < MIN_NATIVE_RETRY_INTERVAL_MS) {
            logD("[AdMob Native] Skipping retry during 30s failure backoff window.")
            return
        }
        if (!isLoadingNativeAd.compareAndSet(false, true)) {
            logD("[AdMob Native] NativeAd load already in progress. Skipping duplicate request.")
            return
        }

        _isNativeAdLoading.value = true
        _nativeAdFailed.value = false

        val unitId = AdConfig.nativeAdUnitId
        val epoch = cacheEpoch.get()
        runOnMainThread {
            if (epoch != cacheEpoch.get() || !mayShowAds()) {
                isLoadingNativeAd.set(false)
                _isNativeAdLoading.value = false
                return@runOnMainThread
            }
            try {
                logI("[AdMob Native Attempt] Loading NativeAd with Unit ID: '$unitId' (isTestMode=${AdConfig.isTestMode()})")
                val adLoader = AdLoader.Builder(appContext, unitId)
                    .forNativeAd { loadedAd ->
                        if (epoch != cacheEpoch.get() || !mayShowAds()) {
                            loadedAd.destroy()
                            isLoadingNativeAd.set(false)
                            _isNativeAdLoading.value = false
                            return@forNativeAd
                        }
                        val previousAd = _nativeAd.value
                        _nativeAd.value = loadedAd
                        lastNativeLoadTimeMs = System.currentTimeMillis()
                        lastNativeFailureTimeMs = 0L
                        isLoadingNativeAd.set(false)
                        _isNativeAdLoading.value = false
                        _nativeAdFailed.value = false
                        logI("[AdMob Native Loaded] NativeAd loaded successfully.")

                        if (previousAd != null && previousAd !== loadedAd) {
                            postDelayedMain(500L) {
                                try {
                                    previousAd.destroy()
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    }
                    .withAdListener(object : AdListener() {
                        override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                            logW("[AdMob Native Failure] Code ${loadAdError.code}: ${loadAdError.message}")
                            lastNativeFailureTimeMs = System.currentTimeMillis()
                            isLoadingNativeAd.set(false)
                            _isNativeAdLoading.value = false
                            _nativeAdFailed.value = (_nativeAd.value == null)
                        }
                    })
                    .withNativeAdOptions(
                        NativeAdOptions.Builder()
                            .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
                            .build()
                    )
                    .build()

                adLoader.loadAd(buildAdRequest())
            } catch (e: Exception) {
                logW("[AdMob Native Error] Exception loading NativeAd: ${e.message}", e)
                lastNativeFailureTimeMs = System.currentTimeMillis()
                isLoadingNativeAd.set(false)
                _isNativeAdLoading.value = false
                _nativeAdFailed.value = (_nativeAd.value == null)
            }
        }
    }

    fun destroyNativeAd() {
        val current = _nativeAd.value
        _nativeAd.value = null
        _isNativeAdLoading.value = false
        isLoadingNativeAd.set(false)
        pendingNativeLoad.set(false)
        if (current != null) {
            runOnMainThread {
                try {
                    current.destroy()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun clearAdsForProUser() {
        interstitialAd = null
        isLoadingInterstitial.set(false)
        rewardedAd = null
        isLoadingRewarded.set(false)
        pendingRewardedLoad.set(false)
        _isRewardedAdReady.value = false
        _isRewardedAdLoading.value = false
        destroyNativeAd()
    }

    /**
     * Preloads a Google Mobile Ads RewardedAd for Free-user Ask AI opt-in unlocks.
     * Never loads for Pro subscribers, unconsented users, or when Rewarded ID is blank in release.
     */
    fun preloadRewardedAd(context: Context) {
        val appContext = context.applicationContext
        if (!mayShowAds() || !AdConfig.isRewardedAdConfigured()) {
            if (AdConfig.isSsvTestBuild() && !AdConfig.isSsvTestDeviceConfirmed()) {
                logW("[AdMob SSV Test Mode BLOCKED] Preload blocked until a valid 32-hex SDK test-device ID is configured.")
            }
            _isRewardedAdReady.value = false
            return
        }
        if (!ConsentManager.canRequestAds(appContext)) {
            return
        }
        if (!isSdkReady.get()) {
            pendingRewardedLoad.set(true)
            initialize(appContext)
            return
        }
        if (rewardedAd != null) {
            _isRewardedAdReady.value = true
            return
        }
        if (!isLoadingRewarded.compareAndSet(false, true)) {
            return
        }

        _isRewardedAdLoading.value = true
        val unitId = AdConfig.rewardedAdUnitId
        val epoch = cacheEpoch.get()
        runOnMainThread {
            if (epoch != cacheEpoch.get() || !mayShowAds()) {
                isLoadingRewarded.set(false)
                _isRewardedAdLoading.value = false
                return@runOnMainThread
            }
            try {
                logI("[AdMob Rewarded Attempt] Loading RewardedAd with Unit ID: '$unitId' (isTestMode=${AdConfig.isTestMode()})")
                RewardedAd.load(
                    appContext,
                    unitId,
                    buildAdRequest(),
                    object : RewardedAdLoadCallback() {
                        override fun onAdLoaded(ad: RewardedAd) {
                            if (epoch != cacheEpoch.get() || !mayShowAds()) {
                                rewardedAd = null
                                _isRewardedAdReady.value = false
                                _isRewardedAdLoading.value = false
                                isLoadingRewarded.set(false)
                                return
                            }
                            rewardedAd = ad
                            _isRewardedAdReady.value = true
                            _isRewardedAdLoading.value = false
                            isLoadingRewarded.set(false)
                            logI("[AdMob Rewarded Loaded] RewardedAd is ready.")
                        }

                        override fun onAdFailedToLoad(error: LoadAdError) {
                            logW("[AdMob Rewarded Failure] Code ${error.code}: ${error.message}")
                            rewardedAd = null
                            _isRewardedAdReady.value = false
                            _isRewardedAdLoading.value = false
                            isLoadingRewarded.set(false)
                        }
                    }
                )
            } catch (e: Exception) {
                logW("[AdMob Rewarded Exception] Failed loading RewardedAd: ${e.message}", e)
                rewardedAd = null
                _isRewardedAdReady.value = false
                _isRewardedAdLoading.value = false
                isLoadingRewarded.set(false)
            }
        }
    }

    /**
     * Displays an opt-in RewardedAd to unlock exactly 1 Ask AI answer for a Free user.
     *
     * Guarantees:
     * - Grants reward at most ONCE per ad impression via an [AtomicBoolean] guard.
     * - Never grants a reward if the user dismisses early, skips, fails to show, or no ad is available.
     * - Pro users skip immediately with zero ads shown.
     */
    fun showRewardedAdForAiAnswer(
        activity: Activity?,
        onRewardEarned: () -> Unit,
        onAdUnavailable: () -> Unit,
        onDismissedWithoutReward: () -> Unit,
        ssvUserId: String? = null,
        ssvCustomData: String? = null
    ) {
        if (!mayShowAds()) {
            onAdUnavailable()
            return
        }
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            onAdUnavailable()
            return
        }
        if (AdConfig.isSsvTestBuild() && !AdConfig.isSsvTestDeviceConfirmed()) {
            logW("[AdMob SSV Test Mode BLOCKED] Rewarded ad blocked until a valid 32-hex SDK test-device ID is configured from Logcat.")
            onAdUnavailable()
            return
        }
        if (!AdConfig.isRewardedAdConfigured() || !ConsentManager.canRequestAds(activity)) {
            onAdUnavailable()
            return
        }
        if (!isShowingRewarded.compareAndSet(false, true)) {
            logD("[AdMob Rewarded] Already presenting a rewarded ad. Ignoring duplicate tap.")
            return
        }

        val currentAd = rewardedAd
        if (currentAd != null) {
            presentLoadedRewardedAd(
                activity = activity,
                ad = currentAd,
                onRewardEarned = onRewardEarned,
                onAdUnavailable = onAdUnavailable,
                onDismissedWithoutReward = onDismissedWithoutReward,
                ssvUserId = ssvUserId,
                ssvCustomData = ssvCustomData
            )
            return
        }

        // Load once on-demand if not yet preloaded
        val appContext = activity.applicationContext
        if (!isSdkReady.get()) {
            initialize(appContext)
        }
        _isRewardedAdLoading.value = true
        val epoch = cacheEpoch.get()
        runOnMainThread {
            if (epoch != cacheEpoch.get() || !mayShowAds()) {
                isShowingRewarded.set(false)
                _isRewardedAdLoading.value = false
                onAdUnavailable()
                return@runOnMainThread
            }
            try {
                RewardedAd.load(
                    appContext,
                    AdConfig.rewardedAdUnitId,
                    buildAdRequest(),
                    object : RewardedAdLoadCallback() {
                        override fun onAdLoaded(loadedAd: RewardedAd) {
                            _isRewardedAdLoading.value = false
                            if (epoch != cacheEpoch.get() || !mayShowAds()) {
                                isShowingRewarded.set(false)
                                onAdUnavailable()
                                return
                            }
                            if (activity.isFinishing || activity.isDestroyed) {
                                rewardedAd = loadedAd
                                _isRewardedAdReady.value = true
                                isShowingRewarded.set(false)
                                onAdUnavailable()
                                return
                            }
                            presentLoadedRewardedAd(
                                activity = activity,
                                ad = loadedAd,
                                onRewardEarned = onRewardEarned,
                                onAdUnavailable = onAdUnavailable,
                                onDismissedWithoutReward = onDismissedWithoutReward,
                                ssvUserId = ssvUserId,
                                ssvCustomData = ssvCustomData
                            )
                        }

                        override fun onAdFailedToLoad(error: LoadAdError) {
                            logW("[AdMob Rewarded On-Demand Failure] Code ${error.code}: ${error.message}")
                            _isRewardedAdLoading.value = false
                            _isRewardedAdReady.value = false
                            isShowingRewarded.set(false)
                            onAdUnavailable()
                        }
                    }
                )
            } catch (e: Exception) {
                logW("[AdMob Rewarded On-Demand Exception] ${e.message}", e)
                _isRewardedAdLoading.value = false
                _isRewardedAdReady.value = false
                isShowingRewarded.set(false)
                onAdUnavailable()
            }
        }
    }

    private fun presentLoadedRewardedAd(
        activity: Activity,
        ad: RewardedAd,
        onRewardEarned: () -> Unit,
        onAdUnavailable: () -> Unit,
        onDismissedWithoutReward: () -> Unit,
        ssvUserId: String? = null,
        ssvCustomData: String? = null
    ) {
        val rewardGranted = AtomicBoolean(false)
        val outcomeDispatched = AtomicBoolean(false)
        rewardedAd = null
        _isRewardedAdReady.value = false

        val epoch = cacheEpoch.get()
        runOnMainThread {
            if (epoch != cacheEpoch.get() || !mayShowAds()) {
                isShowingRewarded.set(false)
                _isRewardedAdLoading.value = false
                onAdUnavailable()
                return@runOnMainThread
            }
            try {
                if (!ssvUserId.isNullOrBlank() || !ssvCustomData.isNullOrBlank()) {
                    val ssvBuilder = ServerSideVerificationOptions.Builder()
                    if (!ssvUserId.isNullOrBlank()) {
                        ssvBuilder.setUserId(ssvUserId)
                    }
                    if (!ssvCustomData.isNullOrBlank()) {
                        ssvBuilder.setCustomData(ssvCustomData)
                    }
                    ad.setServerSideVerificationOptions(ssvBuilder.build())
                }

                ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdDismissedFullScreenContent() {
                        isShowingRewarded.set(false)
                        if (rewardGranted.get()) {
                            lastRewardedAdCompletedMs = System.currentTimeMillis()
                            completedResponsesCount = 0
                            if (outcomeDispatched.compareAndSet(false, true)) {
                                onRewardEarned()
                            }
                        } else if (outcomeDispatched.compareAndSet(false, true)) {
                            onDismissedWithoutReward()
                        }
                        if (mayShowAds()) {
                            preloadRewardedAd(activity.applicationContext)
                        }
                    }

                    override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                        logW("[AdMob Rewarded Show Failure] Code ${adError.code}: ${adError.message}")
                        isShowingRewarded.set(false)
                        if (outcomeDispatched.compareAndSet(false, true)) {
                            onAdUnavailable()
                        }
                        if (!isProUser) {
                            preloadRewardedAd(activity.applicationContext)
                        }
                    }
                }

                if (epoch != cacheEpoch.get() || !mayShowAds()) {
                    isShowingRewarded.set(false)
                    onAdUnavailable()
                    return@runOnMainThread
                }
                ad.show(activity) { _ ->
                    // Record reward atomically; Wait until dismissal to fire unlock or dispatch once cleanly
                    if (rewardGranted.compareAndSet(false, true)) {
                        logI("[AdMob Rewarded Earned] User earned 1 AI answer reward.")
                    }
                }
            } catch (e: Exception) {
                logW("[AdMob Rewarded Present Exception] ${e.message}", e)
                isShowingRewarded.set(false)
                if (outcomeDispatched.compareAndSet(false, true)) {
                    onAdUnavailable()
                }
            }
        }
    }

    // Testing and diagnostics helpers
    fun getCompletedResponsesCount(): Int = completedResponsesCount

    fun resetForTesting() {
        closeAdGate()
        completedResponsesCount = 0
        interstitialAd = null
        rewardedAd = null
        isProUser = false
        isShowingInterstitial.set(false)
        isShowingRewarded.set(false)
        _isRewardedAdReady.value = false
        _isRewardedAdLoading.value = false
        lastInterstitialShowTimeMs = 0L
        lastRewardedAdCompletedMs = 0L
    }

    fun setCompletedResponsesForTesting(count: Int) {
        completedResponsesCount = count
    }
}

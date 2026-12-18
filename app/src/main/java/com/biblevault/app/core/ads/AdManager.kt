package com.biblevault.app.core.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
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

    @Volatile
    var isProUser: Boolean = false
        set(value) {
            field = value
            if (value) {
                clearAdsForProUser()
            }
        }

    private val isInitialized = AtomicBoolean(false)
    private val isSdkReady = AtomicBoolean(false)
    private val isLoadingInterstitial = AtomicBoolean(false)
    private val isShowingInterstitial = AtomicBoolean(false)
    private val isLoadingNativeAd = AtomicBoolean(false)
    private val pendingNativeLoad = AtomicBoolean(false)

    private var interstitialAd: InterstitialAd? = null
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

    /**
     * Initialize Google Mobile Ads SDK safely on the main thread after consent permits ads.
     */
    fun initialize(context: Context) {
        val appContext = context.applicationContext
        if (isProUser) {
            logI("[AdMob Init] Pro subscription active. Skipping ad SDK initialization.")
            return
        }
        if (!ConsentManager.canRequestAds(appContext)) {
            logI("[AdMob Init] Consent does not permit requesting ads yet. Deferring initialization.")
            return
        }
        if (!isInitialized.compareAndSet(false, true)) return

        runOnMainThread {
            try {
                logI("[AdMob Init] Initializing Google Mobile Ads SDK. (isTestMode=${AdConfig.isTestMode()}, AppID=${AdConfig.appId})")

                // Configure test devices if in test mode
                if (AdConfig.isTestMode()) {
                    val config = RequestConfiguration.Builder()
                        .setTestDeviceIds(listOf(AdRequest.DEVICE_ID_EMULATOR))
                        .build()
                    MobileAds.setRequestConfiguration(config)
                }

                MobileAds.initialize(appContext) { initializationStatus ->
                    isSdkReady.set(true)
                    logI("[AdMob Init Success] SDK initialized. Status map: ${initializationStatus.adapterStatusMap.keys}")
                    preloadInterstitial(appContext)
                    if (pendingNativeLoad.getAndSet(false)) {
                        loadNativeAdIfNeeded(appContext)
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
        if (isProUser) return false
        if (interstitialAd == null) return false
        if (isShowingInterstitial.get()) return false

        val now = System.currentTimeMillis()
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
        if (isProUser) return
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

        runOnMainThread {
            logI("[AdMob Preload Attempt] Requesting interstitial ad with Unit ID: '$unitId' (isTestMode=${AdConfig.isTestMode()})")

            val adRequest = AdRequest.Builder().build()

            InterstitialAd.load(
                appContext,
                unitId,
                adRequest,
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        val responseId = ad.responseInfo.responseId ?: "none"
                        logI("[AdMob Loaded] Interstitial ad loaded successfully. Response ID: $responseId")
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

        runOnMainThread {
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
        if (isProUser) {
            clearAdsForProUser()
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
        runOnMainThread {
            try {
                logI("[AdMob Native Attempt] Loading NativeAd with Unit ID: '$unitId' (isTestMode=${AdConfig.isTestMode()})")
                val adLoader = AdLoader.Builder(appContext, unitId)
                    .forNativeAd { loadedAd ->
                        if (isProUser) {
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

                adLoader.loadAd(AdRequest.Builder().build())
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
        destroyNativeAd()
    }

    // Testing and diagnostics helpers
    fun getCompletedResponsesCount(): Int = completedResponsesCount

    fun resetForTesting() {
        completedResponsesCount = 0
        interstitialAd = null
        isShowingInterstitial.set(false)
        lastInterstitialShowTimeMs = 0L
    }

    fun setCompletedResponsesForTesting(count: Int) {
        completedResponsesCount = count
    }
}

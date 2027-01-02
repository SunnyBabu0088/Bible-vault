package com.biblevault.app.core.ads

import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.biblevault.app.core.designsystem.theme.LocalThemeManager
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError

/**
 * ChatBannerAd displays a Google Mobile Ads banner in a dedicated, clearly separated
 * container positioned between the message history and the AI input field.
 * 
 * Safety & Quality:
 * 1. Policy Compliant: Clearly labeled as "SPONSORED" to prevent accidental clicks.
 * 2. Theme Aware: Harmonizes with light and dark mode palette.
 * 3. Graceful Failure: If offline or if ad fails to load, collapses smoothly to 0 height.
 * 4. Never Blocks: Messages and input field are never obstructed.
 */
@Composable
fun ChatBannerAd(
    modifier: Modifier = Modifier
) {
    if (LocalInspectionMode.current) {
        // Preview placeholder in Compose Preview
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(50.dp)
                .background(Color.Gray.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center
        ) {
            Text("AdMob Banner (Preview)", fontSize = 12.sp, color = Color.Gray)
        }
        return
    }

    val isProUser by AdManager.isProUserFlow.collectAsState()
    val ageBand by com.biblevault.app.core.privacy.AgePolicyState.ageBand.collectAsState()
    val freeUid by AdManager.freeAccount.collectAsState()
    val allowAds = freeUid != null && run {
        !isProUser && !AdManager.isProUser && com.biblevault.app.core.privacy.AgePolicyState.currentPolicy.allowAdsAtAll
    }
    if (!allowAds || !AdConfig.isBannerAdConfigured()) {
        return
    }

    val context = LocalContext.current
    val canRequestAds by ConsentManager.canRequestAdsFlow.collectAsState()
    if (!canRequestAds || !AdManager.mayShowAds()) {
        return
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val themeManager = LocalThemeManager.current
    val isDark = themeManager.isDark

    var isAdLoaded by remember { mutableStateOf(false) }
    var isAdFailed by remember { mutableStateOf(false) }

    // Theme-tailored background & border for the ad card
    val containerBg = if (isDark) {
        Color(0xFF1B1B1F).copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    }
    val borderColor = if (isDark) {
        Color(0xFF33333C).copy(alpha = 0.6f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    }
    val labelColor = if (isDark) {
        Color(0xFF8E8E98)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    }

    var adViewInstance by remember { mutableStateOf<AdView?>(null) }

    DisposableEffect(lifecycleOwner, adViewInstance) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> adViewInstance?.pause()
                Lifecycle.Event.ON_RESUME -> adViewInstance?.resume()
                Lifecycle.Event.ON_DESTROY -> adViewInstance?.destroy()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            adViewInstance?.destroy()
        }
    }

    // Only occupy space when ad is loaded or attempting to load; collapse if failed
    AnimatedVisibility(
        visible = isAdLoaded,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically()
    ) {
        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = containerBg,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // AdMob Compliance: Clear distinction label
                    Text(
                        text = "SPONSORED",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp,
                        color = labelColor,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )

                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        factory = { ctx ->
                            AdView(ctx).apply {
                                setAdSize(AdSize.BANNER)
                                adUnitId = AdConfig.bannerAdUnitId
                                adListener = object : AdListener() {
                                    override fun onAdLoaded() {
                                        Log.d("BibleVaultAds", "Banner ad loaded successfully.")
                                        isAdLoaded = true
                                        isAdFailed = false
                                    }

                                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                                        Log.w("BibleVaultAds", "Banner ad failed to load: ${loadAdError.code} - ${loadAdError.message}")
                                        isAdLoaded = false
                                        isAdFailed = true
                                    }
                                }
                                if (AdManager.mayShowAds()) loadAd(AdManager.buildAdRequest())
                                adViewInstance = this
                            }
                        }
                    )
                }
            }
        }
    }
}

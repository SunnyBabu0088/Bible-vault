package com.biblevault.app.core.ads

import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.biblevault.app.core.designsystem.theme.LocalThemeManager
import com.google.android.gms.ads.nativead.AdChoicesView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView

/**
 * Policy-compliant AdMob Native Ad container for Ask AI.
 *
 * Guarantees:
 * 1. Clearly labeled "Sponsored" and visually separated from AI-generated answers.
 * 2. Uses a real Google Mobile Ads [NativeAdView] with registered asset views and [AdChoicesView].
 * 3. Maintains a reserved area (`minHeight = 116.dp`) while loading/loaded so content never jumps.
 * 4. Never interrupts AI generation or speech playback, and collapses cleanly on failure/no-fill.
 * 5. Never displayed for Pro users, unconsented users, or when Native Ad ID is unconfigured in release.
 */
@Composable
fun AskNativeAdSection(
    isEligible: Boolean,
    modifier: Modifier = Modifier
) {
    if (LocalInspectionMode.current) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color.Gray.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, Color.Gray.copy(alpha = 0.3f)),
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 116.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(12.dp)) {
                Text("Sponsored • Native Ad (Preview)", fontSize = 12.sp, color = Color.Gray)
            }
        }
        return
    }

    val isProUser by AdManager.isProUserFlow.collectAsState()
    val freeUid by AdManager.freeAccount.collectAsState()
    if (freeUid == null || !isEligible || isProUser || AdManager.isProUser || !AdConfig.isNativeAdConfigured()) {
        return
    }

    val context = LocalContext.current
    val canRequestAds by ConsentManager.canRequestAdsFlow.collectAsState()
    val hasConsent = canRequestAds && AdManager.mayShowAds()
    if (!hasConsent) {
        return
    }

    val nativeAd by AdManager.nativeAd.collectAsState()
    val isLoading by AdManager.isNativeAdLoading.collectAsState()
    val isFailed by AdManager.nativeAdFailed.collectAsState()

    // Request or reuse cached native ad (throttled internally to >= 60s by AdManager)
    LaunchedEffect(isEligible, hasConsent, isProUser) {
        if (isEligible && hasConsent && !isProUser && !AdManager.isProUser) {
            AdManager.loadNativeAdIfNeeded(context)
        }
    }

    // Reserve space while loading or displaying an ad; collapse gracefully only when load failed with no cached ad
    if (nativeAd == null && (!isLoading || isFailed)) {
        return
    }

    val themeManager = LocalThemeManager.current
    val isDark = themeManager.isDark

    val containerBg = if (isDark) {
        Color(0xFF191920)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val borderColor = if (isDark) {
        Color(0xFF33333E)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }
    val badgeBg = if (isDark) {
        Color(0xFF282834)
    } else {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
    }
    val badgeTextColor = if (isDark) {
        Color(0xFFB4B4C2)
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    val headlineColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val bodyColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val ctaBgColor = MaterialTheme.colorScheme.primary.toArgb()
    val ctaTextColor = MaterialTheme.colorScheme.onPrimary.toArgb()

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerBg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 116.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            // Clear "Sponsored" distinction header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .background(badgeBg, RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "Sponsored",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeTextColor,
                        letterSpacing = 0.4.sp
                    )
                }
            }

            val currentAd = nativeAd
            if (currentAd != null) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth(),
                    factory = { ctx ->
                        createNativeAdView(ctx)
                    },
                    update = { adView ->
                        bindNativeAd(
                            adView = adView,
                            nativeAd = currentAd,
                            headlineColor = headlineColor,
                            bodyColor = bodyColor,
                            ctaBgColor = ctaBgColor,
                            ctaTextColor = ctaTextColor
                        )
                    }
                )
            } else {
                // Reserved neutral space while loading so content above/below does not jump
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = "Loading sponsored content…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
            }
        }
    }
}

private class NativeAdViewRefs(
    val adChoicesView: AdChoicesView,
    val iconView: ImageView,
    val headlineView: TextView,
    val advertiserView: TextView,
    val bodyView: TextView,
    val ctaButton: Button
)

private fun dpToPx(context: android.content.Context, dp: Float): Int {
    return TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        dp,
        context.resources.displayMetrics
    ).toInt()
}

private fun createNativeAdView(context: android.content.Context): NativeAdView {
    val nativeAdView = NativeAdView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    val rootColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    // Top row: Icon + (Headline & Advertiser) + AdChoices
    val topRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    val iconSize = dpToPx(context, 40f)
    val iconView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
            marginEnd = dpToPx(context, 10f)
        }
    }

    val textColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        )
    }

    val headlineView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(typeface, Typeface.BOLD)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    val advertiserView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    textColumn.addView(headlineView)
    textColumn.addView(advertiserView)

    val adChoicesView = AdChoicesView(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginStart = dpToPx(context, 6f)
            gravity = Gravity.TOP
        }
    }

    topRow.addView(iconView)
    topRow.addView(textColumn)
    topRow.addView(adChoicesView)

    // Bottom row: Body + CTA button
    val bottomRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dpToPx(context, 8f)
        }
    }

    val bodyView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        layoutParams = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply {
            marginEnd = dpToPx(context, 10f)
        }
    }

    val ctaButton = Button(context).apply {
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTypeface(typeface, Typeface.BOLD)
        minHeight = dpToPx(context, 34f)
        minimumHeight = dpToPx(context, 34f)
        minWidth = dpToPx(context, 72f)
        setPadding(dpToPx(context, 14f), dpToPx(context, 6f), dpToPx(context, 14f), dpToPx(context, 6f))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    bottomRow.addView(bodyView)
    bottomRow.addView(ctaButton)

    rootColumn.addView(topRow)
    rootColumn.addView(bottomRow)
    nativeAdView.addView(rootColumn)

    nativeAdView.adChoicesView = adChoicesView
    nativeAdView.iconView = iconView
    nativeAdView.headlineView = headlineView
    nativeAdView.advertiserView = advertiserView
    nativeAdView.bodyView = bodyView
    nativeAdView.callToActionView = ctaButton

    nativeAdView.tag = NativeAdViewRefs(
        adChoicesView = adChoicesView,
        iconView = iconView,
        headlineView = headlineView,
        advertiserView = advertiserView,
        bodyView = bodyView,
        ctaButton = ctaButton
    )

    return nativeAdView
}

private fun bindNativeAd(
    adView: NativeAdView,
    nativeAd: NativeAd,
    headlineColor: Int,
    bodyColor: Int,
    ctaBgColor: Int,
    ctaTextColor: Int
) {
    val refs = adView.tag as? NativeAdViewRefs ?: return

    refs.headlineView.setTextColor(headlineColor)
    refs.headlineView.text = nativeAd.headline ?: ""

    val iconDrawable = nativeAd.icon?.drawable
    if (iconDrawable != null) {
        refs.iconView.setImageDrawable(iconDrawable)
        refs.iconView.visibility = View.VISIBLE
    } else {
        refs.iconView.visibility = View.GONE
    }

    val advertiserText = nativeAd.advertiser
    if (!advertiserText.isNullOrBlank()) {
        refs.advertiserView.setTextColor(bodyColor)
        refs.advertiserView.text = advertiserText
        refs.advertiserView.visibility = View.VISIBLE
    } else {
        refs.advertiserView.visibility = View.GONE
    }

    val bodyText = nativeAd.body
    if (!bodyText.isNullOrBlank()) {
        refs.bodyView.setTextColor(bodyColor)
        refs.bodyView.text = bodyText
        refs.bodyView.visibility = View.VISIBLE
    } else {
        refs.bodyView.visibility = View.GONE
    }

    val ctaText = nativeAd.callToAction
    if (!ctaText.isNullOrBlank()) {
        refs.ctaButton.text = ctaText
        refs.ctaButton.setTextColor(ctaTextColor)
        refs.ctaButton.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(adView.context, 18f).toFloat()
            color = ColorStateList.valueOf(ctaBgColor)
        }
        refs.ctaButton.visibility = View.VISIBLE
    } else {
        refs.ctaButton.visibility = View.GONE
    }

    adView.setNativeAd(nativeAd)
}

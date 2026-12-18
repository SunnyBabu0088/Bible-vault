package com.biblevault.app.feature.startup

import android.app.Activity
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * World-Class Minimalist Android Launch Splash Screen for BibleNova AI.
 * Featuring the "Golden Light Reveal" splash-to-home transition.
 *
 * 3-Second Master Splash Timeline:
 * - 0.0-0.5s: Background settles; subtle soft glow blooms at center.
 * - 0.5-1.3s: BibleNova AI logo smoothly scales from 85% to 100% with refined ease-out and fade-in.
 * - 1.3-2.2s: Gentle light sweep across open Bible; golden star illuminates; subtle breathing glow.
 * - 2.2-3.0s: Logo settles cleanly into its final position.
 *
 * "Golden Light Reveal" Motion Sequence (880ms):
 * 1. Golden star above the Bible emits a soft, radiant pulse of warm golden light.
 * 2. Subtle golden light wave expands outward across the screen from the logo.
 * 3. The splash logo gently dissolves into tiny soft light particles.
 * 4. The Home screen is revealed underneath through an expanding radial light mask centered at the star.
 * 5. Golden light gradually disappears, leaving the fully visible Home screen.
 */
@Composable
fun BibleNovaSplashScreen(
    onNavigateToHome: () -> Unit,
    viewModel: StartupViewModel = hiltViewModel(),
    homeContent: (@Composable () -> Unit)? = null
) {
    val isInitialized by viewModel.isInitialized.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    // Ensure status and navigation bars strictly stay midnight #080B14 during splash
    val view = LocalView.current
    if (!view.isInEditMode) {
        DisposableEffect(Unit) {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val insetsController = WindowCompat.getInsetsController(window, view)
                val prevStatusBarColor = window.statusBarColor
                val prevNavBarColor = window.navigationBarColor
                val prevLightStatus = insetsController.isAppearanceLightStatusBars
                val prevLightNav = insetsController.isAppearanceLightNavigationBars

                window.statusBarColor = 0xFF080B14.toInt()
                window.navigationBarColor = 0xFF080B14.toInt()
                insetsController.isAppearanceLightStatusBars = false
                insetsController.isAppearanceLightNavigationBars = false

                onDispose {
                    window.statusBarColor = prevStatusBarColor
                    window.navigationBarColor = prevNavBarColor
                    insetsController.isAppearanceLightStatusBars = prevLightStatus
                    insetsController.isAppearanceLightNavigationBars = prevLightNav
                }
            } else {
                onDispose { }
            }
        }
    }

    // Master Animation Timeline (0f to 1f over 2400ms)
    val masterAnim = remember { Animatable(0f) }

    // Golden Light Reveal Animation Timeline (0f to 1f over 880ms)
    val revealAnim = remember { Animatable(0f) }
    var isRevealing by remember { mutableStateOf(false) }

    // Refined Apple/Spotify-style Ease-Out (no bouncing)
    val refinedEaseOut = remember { CubicBezierEasing(0.16f, 1.0f, 0.3f, 1.0f) }

    // Ambient Breathing Glow Loop (Active after entry and during extended initialization)
    val infiniteTransition = rememberInfiniteTransition(label = "AmbientBreathing")
    val ambientBreathAlpha = infiniteTransition.animateFloat(
        initialValue = 0.12f,
        targetValue = 0.22f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "AmbientBreathAlpha"
    )

    val starGlowPulse = infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "StarGlowPulse"
    )

    // Minimum animation duration flag (prevents abrupt flicker, maintains 3-second timeline)
    var minAnimationElapsed by remember { mutableStateOf(false) }

    // Run master choreography
    LaunchedEffect(Unit) {
        masterAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 2400, easing = LinearEasing)
        )
        minAnimationElapsed = true
    }

    // Trigger Golden Light Reveal only when BOTH min animation has elapsed AND database/data is ready
    var hasNavigated by remember { mutableStateOf(false) }
    LaunchedEffect(minAnimationElapsed, isInitialized) {
        if (minAnimationElapsed && isInitialized && !isRevealing && !hasNavigated) {
            delay(120) // Micro-dwell for cinematic settling at 3-second mark
            isRevealing = true
            revealAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 880, easing = LinearEasing)
            )
            hasNavigated = true
            onNavigateToHome()
        }
    }

    // Compose Golden Light Reveal Container
    GoldenLightRevealContainer(
        progressProvider = { revealAnim.value },
        modifier = Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null
        ) {
            // Tapping allows smooth early reveal once essential data is ready
            if (isInitialized && masterAnim.value > 0.4f && !isRevealing && !hasNavigated) {
                isRevealing = true
                coroutineScope.launch {
                    revealAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 880, easing = LinearEasing)
                    )
                    hasNavigated = true
                    onNavigateToHome()
                }
            }
        },
        splashContent = {
            SplashVisualElements(
                progressProvider = { masterAnim.value },
                refinedEaseOut = refinedEaseOut,
                ambientBreathAlphaProvider = { ambientBreathAlpha.value },
                starGlowPulseProvider = { starGlowPulse.value }
            )
        },
        homeContent = homeContent ?: {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF080B14))
            )
        }
    )
}

/**
 * Visual elements of the 3-second splash animation:
 * - Ambient central radial glow (Cyan, Warm Gold, Purple).
 * - Exact BibleNova AI logo centered with genuine transparency.
 * - Dynamic light sweep across open Bible.
 * - Golden star bloom and radial glow.
 *
 * Performance-engineered for 0-recomposition: accepts lambda providers
 * and performs scaling, alpha, and draw passes inside RenderNode/Draw layers.
 */
@Composable
private fun SplashVisualElements(
    progressProvider: () -> Float,
    refinedEaseOut: CubicBezierEasing,
    ambientBreathAlphaProvider: () -> Float,
    starGlowPulseProvider: () -> Float
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        // 1. Soft Ambient Central Glow (Cyan & Warm Gold Halo Behind Logo)
        Box(
            modifier = Modifier
                .size(340.dp)
                .drawWithContent {
                    val progress = progressProvider()
                    val glowProgress = (progress / 0.21f).coerceIn(0f, 1f)
                    val glowFade = refinedEaseOut.transform(glowProgress)
                    val activeHaloAlpha = (glowFade * (if (progress >= 0.9f) ambientBreathAlphaProvider() else 0.16f)).coerceIn(0f, 0.28f)

                    if (activeHaloAlpha > 0.005f) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF00F5FF).copy(alpha = activeHaloAlpha * 0.9f),
                                    Color(0xFFFFD54F).copy(alpha = activeHaloAlpha * 0.6f),
                                    Color(0xFF8A2BE2).copy(alpha = activeHaloAlpha * 0.3f),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.minDimension * 0.55f
                            )
                        )
                    }
                }
        )

        // 2. Centered BibleNova AI Logo with Light Sweep & Star Bloom Overlays
        // Cached path state for clipping sweeps to the rounded-square contour without per-frame allocations
        val roundRectCache = remember {
            object {
                var width: Float = 0f
                var height: Float = 0f
                val path: Path = Path()
            }
        }

        Box(
            modifier = Modifier
                .size(190.dp)
                .graphicsLayer {
                    val progress = progressProvider()
                    val logoRevealRaw = ((progress - 0.21f) / 0.33f).coerceIn(0f, 1f)
                    val logoRevealEased = refinedEaseOut.transform(logoRevealRaw)
                    val logoScale = 0.85f + (0.15f * logoRevealEased)
                    val logoAlpha = logoRevealEased

                    scaleX = logoScale
                    scaleY = logoScale
                    alpha = logoAlpha
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.biblenova_logo),
                contentDescription = "BibleNova AI",
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(52.dp))
                    .drawWithContent {
                        // Draw base logo asset
                        drawContent()

                        val progress = progressProvider()
                        val sweepRaw = ((progress - 0.54f) / 0.38f).coerceIn(0f, 1f)
                        val sweepProgress = refinedEaseOut.transform(sweepRaw)

                        val starRaw = ((progress - 0.58f) / 0.34f).coerceIn(0f, 1f)
                        val starGlowAlpha = refinedEaseOut.transform(starRaw)

                        val needsSweep = sweepProgress > 0.01f && sweepProgress < 0.99f
                        val needsStar = starGlowAlpha > 0.05f

                        if (needsSweep || needsStar) {
                            if (roundRectCache.width != size.width || roundRectCache.height != size.height) {
                                roundRectCache.width = size.width
                                roundRectCache.height = size.height
                                val cornerRadiusPx = size.width * 0.272f
                                roundRectCache.path.reset()
                                roundRectCache.path.addRoundRect(
                                    RoundRect(
                                        rect = Rect(0f, 0f, size.width, size.height),
                                        cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                                    )
                                )
                            }

                            // Strictly clip all light sheen and glow effects within the rounded-square contour
                            clipPath(roundRectCache.path) {
                                // Gentle Cinematic Light Sweep across open Bible (1.3s to 2.2s)
                                if (needsSweep) {
                                    val sweepWidth = size.width * 0.55f
                                    val sweepX = (-sweepWidth) + (size.width + sweepWidth * 2f) * sweepProgress
                                    drawRect(
                                        brush = Brush.linearGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color.White.copy(alpha = 0.22f * (1f - sweepProgress * 0.3f)),
                                                Color.Transparent
                                            ),
                                            start = Offset(sweepX - sweepWidth * 0.5f, 0f),
                                            end = Offset(sweepX + sweepWidth * 0.5f, size.height)
                                        ),
                                        blendMode = BlendMode.Screen
                                    )
                                }

                                // Golden Star Soft Illumination & Radial Bloom
                                if (needsStar) {
                                    val starPos = Offset(size.width * 0.50f, size.height * 0.27f)
                                    val effectiveStarPulse = if (progress >= 0.9f) starGlowPulseProvider() else 1.0f
                                    val starRadius = size.width * 0.24f * effectiveStarPulse

                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            colors = listOf(
                                                Color(0xFFFFF9C4).copy(alpha = 0.45f * starGlowAlpha),
                                                Color(0xFFFFD54F).copy(alpha = 0.28f * starGlowAlpha),
                                                Color.Transparent
                                            ),
                                            center = starPos,
                                            radius = starRadius
                                        ),
                                        center = starPos,
                                        radius = starRadius,
                                        blendMode = BlendMode.Screen
                                    )
                                }
                            }
                        }
                    }
            )
        }
    }
}

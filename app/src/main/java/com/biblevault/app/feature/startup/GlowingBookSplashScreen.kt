package com.biblevault.app.feature.startup

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.*

/**
 * High-End Modern Android Splash Screen Animation.
 *
 * Aesthetic:
 * - Ultra-minimalist, sleek, fintech/reading app elegance, zero noise.
 * - Pure deep obsidian vertical backdrop filling the entire screen.
 * - Book starts folded closed as a slender vertical line.
 * - Blossoms open into two glowing wings using fluid cubic-bezier easing (0.16, 1.0, 0.3, 1.0).
 * - Sharp golden star ignites above the spine with a luminous radial glow.
 * - Soft mirror reflection of the glowing book and star cast onto the dark glass floor beneath.
 * - Neon cyan rim snaps to full brightness with an understated shutter-bloom effect.
 * - Clean settlement into the final refined logo.
 */
@Composable
fun GlowingBookSplashScreen(
    modifier: Modifier = Modifier,
    onAnimationFinished: (() -> Unit)? = null
) {
    // Master Choreographed Timeline (0f to 1f over 2800ms for crisp, snappy modern app feel)
    val masterAnim = remember { Animatable(0f) }

    // Custom Cubic-Bezier Easing: (0.16, 1.0, 0.3, 1.0)
    val fluidEasing = remember { CubicBezierEasing(0.16f, 1.0f, 0.3f, 1.0f) }

    // Subtle idle hover breathing after settling
    val infiniteTransition = rememberInfiniteTransition(label = "IdleBreathing")
    val idleFloatY by infiniteTransition.animateFloat(
        initialValue = -3.5f,
        targetValue = 3.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "IdleFloatY"
    )

    val starIdlePulse by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "StarIdlePulse"
    )

    // Trigger Choreography
    LaunchedEffect(Unit) {
        // Run intro animation
        masterAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 2600, easing = LinearEasing)
        )
        // Dwell in settled state before auto-navigating to home
        if (onAnimationFinished != null) {
            delay(900)
            onAnimationFinished()
        }
    }

    val progress = masterAnim.value

    // Animation Stages:
    // 1. Initial Slender Line Entry: 0.00 to 0.20
    val lineEntryRaw = (progress / 0.20f).coerceIn(0f, 1f)
    val lineEntry = fluidEasing.transform(lineEntryRaw)

    // 2. Wing Blossom (Cubic-Bezier 0.16, 1, 0.3, 1): 0.18 to 0.65
    val blossomRaw = ((progress - 0.18f) / 0.47f).coerceIn(0f, 1f)
    val wingSpread = fluidEasing.transform(blossomRaw)

    // 3. Star Ignition: 0.50 to 0.78
    val starRaw = ((progress - 0.50f) / 0.28f).coerceIn(0f, 1f)
    val starIgnition = fluidEasing.transform(starRaw)

    // 4. Cyan Rim Shutter-Bloom Snap: 0.68 to 0.88
    val snapRaw = ((progress - 0.68f) / 0.20f).coerceIn(0f, 1f)
    // Fast spike then settle: 0 -> 1.5 -> 1.0
    val shutterBloom = when {
        snapRaw < 0.35f -> (snapRaw / 0.35f) * 1.6f
        snapRaw < 1.0f -> 1.6f - ((snapRaw - 0.35f) / 0.65f) * 0.6f
        else -> 1.0f
    }

    // 5. Final Settlement & Text Fade: 0.72 to 1.0
    val settleProg = ((progress - 0.72f) / 0.28f).coerceIn(0f, 1f)
    val textAlpha = fluidEasing.transform(settleProg)

    val isSettled = progress >= 0.95f
    val currentIdleY = if (isSettled) idleFloatY else 0f
    val currentStarPulse = if (isSettled) starIdlePulse else 1f

    // Pure Deep Obsidian Full Vertical Screen Container
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF04060A))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onAnimationFinished?.invoke()
            },
        contentAlignment = Alignment.Center
    ) {
        // Fullscreen Vertical Canvas: Renders Emblem, Radial Glow, and Dark Glass Floor Reflection
        Canvas(modifier = Modifier.fillMaxSize()) {
            val screenW = size.width
            val screenH = size.height

            // Center emblem at slightly above optical center (44% height) for high elegance
            val emblemCenter = Offset(screenW / 2f, screenH * 0.43f + currentIdleY)
            val floorY = screenH * 0.57f // Dark glass floor horizon line

            // 1. Subtle Radial Ambient Glow on Obsidian Backdrop
            if (wingSpread > 0.05f) {
                val ambientAlpha = (wingSpread * 0.18f + starIgnition * 0.12f).coerceIn(0f, 0.28f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFFFD54F).copy(alpha = ambientAlpha),
                            Color(0xFF00F5FF).copy(alpha = ambientAlpha * 0.35f),
                            Color.Transparent
                        ),
                        center = emblemCenter,
                        radius = screenW * 0.65f
                    ),
                    radius = screenW * 0.65f,
                    center = emblemCenter
                )
            }

            // 2. Dark Glass Floor Horizon & Surface Glow
            if (wingSpread > 0.1f) {
                val floorAlpha = (wingSpread * 0.15f).coerceIn(0f, 0.15f)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF00F5FF).copy(alpha = floorAlpha * 0.3f),
                            Color(0xFF060912),
                            Color(0xFF020306)
                        ),
                        startY = floorY - 10f,
                        endY = screenH
                    ),
                    topLeft = Offset(0f, floorY),
                    size = androidx.compose.ui.geometry.Size(screenW, screenH - floorY)
                )

                // Subtle Horizon Sheen Line
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xFF00F5FF).copy(alpha = 0.22f * wingSpread),
                            Color(0xFFFFD54F).copy(alpha = 0.35f * starIgnition),
                            Color(0xFF00F5FF).copy(alpha = 0.22f * wingSpread),
                            Color.Transparent
                        )
                    ),
                    start = Offset(screenW * 0.15f, floorY),
                    end = Offset(screenW * 0.85f, floorY),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // 3. Dark Glass Floor Mirror Reflection (Flipped Vertically with Soft Linear Falloff)
            if (wingSpread > 0.05f) {
                val reflectionOffsetY = (floorY - emblemCenter.y) * 2f
                val reflectionCenter = emblemCenter + Offset(0f, reflectionOffsetY)
                val reflectionAlpha = (0.28f * wingSpread).coerceIn(0f, 0.28f)

                drawEmblem(
                    center = reflectionCenter,
                    wingSpread = wingSpread,
                    lineEntry = lineEntry,
                    starIgnition = starIgnition,
                    shutterBloom = shutterBloom * 0.7f,
                    starPulse = currentStarPulse,
                    scale = 0.94f,
                    isReflection = true,
                    masterAlpha = reflectionAlpha
                )
            }

            // 4. Main Foreground Book & Radiant Star Emblem
            drawEmblem(
                center = emblemCenter,
                wingSpread = wingSpread,
                lineEntry = lineEntry,
                starIgnition = starIgnition,
                shutterBloom = shutterBloom,
                starPulse = currentStarPulse,
                scale = 1.0f,
                isReflection = false,
                masterAlpha = 1.0f
            )
        }

        // 5. Clean, Ultra-Minimalist Brand Typography Beneath Emblem
        if (textAlpha > 0f) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 58.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "B I B L E   V A U L T",
                    color = Color(0xFFF8FAFC).copy(alpha = textAlpha * 0.95f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 4.5.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "ILLUMINATING THE WORD",
                    color = Color(0xFF64748B).copy(alpha = textAlpha * 0.75f),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 2.5.sp
                )
            }
        }
    }
}

/**
 * Draws the high-elegance Book and Star Emblem.
 * Supports inverted reflection rendering with blurred gradient falloff.
 */
private fun DrawScope.drawEmblem(
    center: Offset,
    wingSpread: Float,
    lineEntry: Float,
    starIgnition: Float,
    shutterBloom: Float,
    starPulse: Float,
    scale: Float,
    isReflection: Boolean,
    masterAlpha: Float
) {
    val yFlip = if (isReflection) -1f else 1f
    val baseHeight = 90.dp.toPx() * scale
    val maxWingWidth = 68.dp.toPx() * scale
    val currentWingW = maxWingWidth * wingSpread

    // ==========================================
    // STAGE 1: Slender Vertical Line (Initial State)
    // ==========================================
    if (wingSpread < 0.98f) {
        val lineAlpha = ((1f - wingSpread * 1.5f).coerceIn(0f, 1f) * lineEntry * masterAlpha)
        if (lineAlpha > 0f) {
            val lineHeight = baseHeight * lineEntry
            val top = center.y - (lineHeight * 0.5f) * yFlip
            val bot = center.y + (lineHeight * 0.5f) * yFlip

            // Slender glowing line
            drawLine(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF00F5FF).copy(alpha = lineAlpha * 0.7f),
                        Color(0xFFFFF9C4).copy(alpha = lineAlpha),
                        Color(0xFFFFD54F).copy(alpha = lineAlpha * 0.85f),
                        Color(0xFF00F5FF).copy(alpha = lineAlpha * 0.7f)
                    ),
                    startY = min(top, bot),
                    endY = max(top, bot)
                ),
                start = Offset(center.x, top),
                end = Offset(center.x, bot),
                strokeWidth = (2.2.dp.toPx() * (1f - wingSpread * 0.7f)),
                cap = StrokeCap.Round
            )

            // Line glow
            drawLine(
                color = Color(0xFF00F5FF).copy(alpha = lineAlpha * 0.4f),
                start = Offset(center.x, top),
                end = Offset(center.x, bot),
                strokeWidth = 6.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }

    // ==========================================
    // STAGE 2: Blossoming Wings (Left & Right Pages)
    // ==========================================
    if (wingSpread > 0.02f) {
        val wingAlpha = (wingSpread * masterAlpha).coerceIn(0f, 1f)

        // Draw Left Wing (-1) and Right Wing (+1)
        drawWingPage(
            side = -1,
            center = center,
            wingW = currentWingW,
            baseH = baseHeight,
            wingSpread = wingSpread,
            shutterBloom = shutterBloom,
            yFlip = yFlip,
            alpha = wingAlpha,
            isReflection = isReflection
        )
        drawWingPage(
            side = 1,
            center = center,
            wingW = currentWingW,
            baseH = baseHeight,
            wingSpread = wingSpread,
            shutterBloom = shutterBloom,
            yFlip = yFlip,
            alpha = wingAlpha,
            isReflection = isReflection
        )

        // Spine Crease (slender core)
        val spineTop = center.y - (baseHeight * 0.48f) * yFlip
        val spineBot = center.y + (baseHeight * 0.48f) * yFlip
        drawLine(
            color = Color(0xFFFFF8E1).copy(alpha = wingAlpha * 0.9f),
            start = Offset(center.x, spineTop),
            end = Offset(center.x, spineBot),
            strokeWidth = 2.dp.toPx() * scale,
            cap = StrokeCap.Round
        )
    }

    // ==========================================
    // STAGE 3: Sharp Golden Star Above the Spine
    // ==========================================
    if (starIgnition > 0.05f) {
        val starCenter = center + Offset(0f, (-baseHeight * 0.58f) * yFlip)
        val starAlpha = (starIgnition * masterAlpha).coerceIn(0f, 1f)
        val effectiveScale = starIgnition * starPulse * scale

        drawSharpStar(
            center = starCenter,
            scale = effectiveScale,
            alpha = starAlpha,
            yFlip = yFlip,
            isReflection = isReflection
        )
    }
}

/**
 * Draws a single sculpted glowing wing page with subtle curvature and cyan rim.
 */
private fun DrawScope.drawWingPage(
    side: Int, // -1: left, +1: right
    center: Offset,
    wingW: Float,
    baseH: Float,
    wingSpread: Float,
    shutterBloom: Float,
    yFlip: Float,
    alpha: Float,
    isReflection: Boolean
) {
    val topCrease = Offset(center.x, center.y - (baseH * 0.46f) * yFlip)
    val botCrease = Offset(center.x, center.y + (baseH * 0.46f) * yFlip)

    // Outer tip positions
    val tipX = center.x + side * wingW
    val tipTopY = center.y - (baseH * 0.40f) * yFlip
    val tipBotY = center.y + (baseH * 0.40f) * yFlip

    // Wing arching curvature
    val archY = (16.dp.toPx() * wingSpread) * yFlip

    val pagePath = Path().apply {
        moveTo(topCrease.x, topCrease.y)
        // Top sweeping arch
        quadraticTo(
            center.x + side * (wingW * 0.52f),
            topCrease.y - archY,
            tipX,
            tipTopY
        )
        // Outer tip edge
        lineTo(tipX, tipBotY)
        // Bottom sweeping arch
        quadraticTo(
            center.x + side * (wingW * 0.52f),
            botCrease.y - archY,
            botCrease.x,
            botCrease.y
        )
        close()
    }

    // Interior Warm Golden Radiance
    val goldStart = min(center.x, tipX)
    val goldEnd = max(center.x, tipX)
    val pageFillBrush = Brush.horizontalGradient(
        colors = if (side == -1) listOf(
            Color(0xFF00F5FF).copy(alpha = alpha * 0.15f),
            Color(0xFFFFD54F).copy(alpha = alpha * 0.75f),
            Color(0xFFFFF9C4).copy(alpha = alpha * 0.95f)
        ) else listOf(
            Color(0xFFFFF9C4).copy(alpha = alpha * 0.95f),
            Color(0xFFFFD54F).copy(alpha = alpha * 0.75f),
            Color(0xFF00F5FF).copy(alpha = alpha * 0.15f)
        ),
        startX = goldStart,
        endX = goldEnd
    )
    drawPath(path = pagePath, brush = pageFillBrush)

    // Neon Cyan Outer Rim with Shutter-Bloom Snap
    val cyanRimAlpha = (alpha * shutterBloom).coerceIn(0f, 1f)
    val cyanColor = Color(0xFF00F5FF)

    // Crisp outer blade stroke
    drawLine(
        color = cyanColor.copy(alpha = cyanRimAlpha),
        start = Offset(tipX, tipTopY),
        end = Offset(tipX, tipBotY),
        strokeWidth = 2.4.dp.toPx(),
        cap = StrokeCap.Round
    )

    // Understated Shutter-Bloom Glow
    if (!isReflection && shutterBloom > 1.0f) {
        val bloomGlowAlpha = ((shutterBloom - 1.0f) * 0.6f * alpha).coerceIn(0f, 0.6f)
        drawLine(
            color = cyanColor.copy(alpha = bloomGlowAlpha),
            start = Offset(tipX, tipTopY),
            end = Offset(tipX, tipBotY),
            strokeWidth = 9.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

/**
 * Draws the sharp four-pointed star emblem with diamond core and subtle horizontal lens streak.
 */
private fun DrawScope.drawSharpStar(
    center: Offset,
    scale: Float,
    alpha: Float,
    yFlip: Float,
    isReflection: Boolean
) {
    val vSpike = 32.dp.toPx() * scale
    val hSpike = 22.dp.toPx() * scale
    val coreR = 5.2.dp.toPx() * scale

    // Horizontal Anamorphic Lens Flare Streak (Subtle, sleek)
    if (!isReflection) {
        val streakW = 60.dp.toPx() * scale
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0xFFFFD54F).copy(alpha = alpha * 0.35f),
                    Color(0xFFFFFFFF).copy(alpha = alpha * 0.9f),
                    Color(0xFFFFD54F).copy(alpha = alpha * 0.35f),
                    Color.Transparent
                ),
                startX = center.x - streakW,
                endX = center.x + streakW
            ),
            start = Offset(center.x - streakW, center.y),
            end = Offset(center.x + streakW, center.y),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }

    // Sharp Four-Pointed Star Path
    val starPath = Path().apply {
        moveTo(center.x, center.y - vSpike * yFlip)
        quadraticTo(center.x + coreR * 0.35f, center.y - (coreR * 0.35f) * yFlip, center.x + hSpike, center.y)
        quadraticTo(center.x + coreR * 0.35f, center.y + (coreR * 0.35f) * yFlip, center.x, center.y + vSpike * yFlip)
        quadraticTo(center.x - coreR * 0.35f, center.y + (coreR * 0.35f) * yFlip, center.x - hSpike, center.y)
        quadraticTo(center.x - coreR * 0.35f, center.y - (coreR * 0.35f) * yFlip, center.x, center.y - vSpike * yFlip)
        close()
    }

    // Radial Golden Core Fill
    drawPath(
        path = starPath,
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = alpha),
                Color(0xFFFFF9C4).copy(alpha = alpha * 0.95f),
                Color(0xFFFFD54F).copy(alpha = alpha * 0.85f),
                Color(0xFFFF8F00).copy(alpha = alpha * 0.6f)
            ),
            center = center,
            radius = vSpike
        )
    )

    // Diamond Center Prism Highlight
    val diamondPath = Path().apply {
        moveTo(center.x, center.y - (coreR * 1.3f) * yFlip)
        lineTo(center.x + coreR, center.y)
        lineTo(center.x, center.y + (coreR * 1.3f) * yFlip)
        lineTo(center.x - coreR, center.y)
        close()
    }
    drawPath(
        path = diamondPath,
        color = Color.White.copy(alpha = alpha)
    )
}

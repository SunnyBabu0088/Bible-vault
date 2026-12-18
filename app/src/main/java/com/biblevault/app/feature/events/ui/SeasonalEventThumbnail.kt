package com.biblevault.app.feature.events.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.biblevault.app.feature.events.model.SeasonalEvent

/**
 * A small, elegant, clickable festive thumbnail/pill positioned beside
 * the Scripture Library theme and search controls.
 *
 * Requirements:
 * - No text labels (pure festive Christmas symbols & Star icon).
 * - Glowing Star of Bethlehem with gentle breathing pulse.
 * - Subtle ambient starlight / snowfall sparkle background.
 * - Deep midnight navy & warm royal gold gradient background.
 * - Perfectly compact (36dp x 32dp) to fit smoothly across all Android phone sizes.
 */
@Composable
fun SeasonalEventThumbnail(
    event: SeasonalEvent,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "seasonal_thumbnail_fx")

    // Breathing glow for golden border
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow_alpha"
    )

    // Gentle star scale pulse
    val starScale by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.14f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = EaseInOutCubic),
            repeatMode = RepeatMode.Reverse
        ),
        label = "star_scale"
    )

    // Twinkling sparkle phase
    val sparklePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(3000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sparkle_phase"
    )

    val borderBrush = Brush.horizontalGradient(
        colors = listOf(
            event.primaryGold.copy(alpha = glowAlpha),
            event.secondaryAmber.copy(alpha = glowAlpha * 0.8f),
            event.primaryGold.copy(alpha = glowAlpha)
        )
    )

    val backgroundBrush = Brush.linearGradient(
        colors = listOf(
            event.deepNightNavy,
            Color(0xFF1E1328),
            Color(0xFF26190E)
        )
    )

    Surface(
        onClick = onClick,
        modifier = modifier
            .size(width = 38.dp, height = 32.dp),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, borderBrush),
        color = Color.Transparent,
        tonalElevation = 2.dp,
        shadowElevation = 2.dp
    ) {
        Box(
            modifier = Modifier
                .background(backgroundBrush)
                .fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            // Subtle starlight / snow sparkle canvas in background
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height

                // Sparkle 1 (white starlight)
                val s1Alpha = (Math.sin((sparklePhase * 2 * Math.PI) + 0.5).toFloat() * 0.5f + 0.5f).coerceIn(0.1f, 0.85f)
                drawCircle(
                    color = Color.White.copy(alpha = s1Alpha * 0.75f),
                    radius = 1.1.dp.toPx(),
                    center = Offset(w * 0.22f, h * 0.28f)
                )

                // Sparkle 2 (gold starlight)
                val s2Alpha = (Math.cos((sparklePhase * 2 * Math.PI) + 1.2).toFloat() * 0.5f + 0.5f).coerceIn(0.1f, 0.9f)
                drawCircle(
                    color = Color(0xFFFFE082).copy(alpha = s2Alpha * 0.85f),
                    radius = 1.0.dp.toPx(),
                    center = Offset(w * 0.78f, h * 0.72f)
                )

                // Sparkle 3 (ambient festive aura)
                val s3Alpha = (Math.sin((sparklePhase * 2 * Math.PI) + 2.1).toFloat() * 0.5f + 0.5f).coerceIn(0.1f, 0.7f)
                drawCircle(
                    color = Color(0xFFEF4444).copy(alpha = s3Alpha * 0.55f),
                    radius = 0.8.dp.toPx(),
                    center = Offset(w * 0.76f, h * 0.24f)
                )
            }

            // Glowing Star of Bethlehem Icon
            Box(contentAlignment = Alignment.Center) {
                // Soft golden aura behind star
                Canvas(modifier = Modifier.size(18.dp)) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFFFD700).copy(alpha = 0.55f),
                                Color.Transparent
                            )
                        ),
                        radius = size.width * 0.65f
                    )
                }

                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = "Christmas Event",
                    tint = event.primaryGold,
                    modifier = Modifier
                        .size(17.dp)
                        .scale(starScale)
                )
            }
        }
    }
}

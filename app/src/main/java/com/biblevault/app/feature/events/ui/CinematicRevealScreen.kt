package com.biblevault.app.feature.events.ui

import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.biblevault.app.R
import com.biblevault.app.feature.events.SeasonalEventManager
import com.biblevault.app.feature.events.model.SeasonalEvent
import kotlinx.coroutines.launch
import kotlin.math.*

/**
 * Snowflake particle model for procedural snowfall.
 */
private data class Snowflake(
    val initialXRatio: Float,
    val speed: Float,
    val sizeDp: Float,
    val baseAlpha: Float,
    val driftFrequency: Float,
    val driftAmplitude: Float,
    val isGoldTinged: Boolean = false
)

/**
 * Starburst explosion particle radiating outward during the divine transition.
 */
private data class BurstSparkle(
    val angleRad: Float,
    val speedMultiplier: Float,
    val sizeDp: Float,
    val isCoreWhite: Boolean
)

/**
 * Christmas tree decorative fairy light model.
 */
private data class TreeFairyLight(
    val tier: Int, // 1: bottom, 2: middle, 3: top
    val relX: Float,
    val relY: Float,
    val color: Color,
    val phase: Float
)

/**
 * Floating sparkle around the final MERRY CHRISTMAS greeting.
 */
private data class GreetingSparkle(
    val relX: Float,
    val relY: Float,
    val speed: Float,
    val sizeDp: Float,
    val phase: Float
)

/**
 * Ultra-Premium, 48-Second Full-Screen Edge-to-Edge Cinematic Christmas Experience.
 *
 * Requirements Met:
 * 1. Full-Screen Experience: Occupies entire display edge-to-edge. No black bars, no margins,
 *    no letterbox padding, no Skip or X buttons. Bottom navigation bar is hidden.
 * 2. Natural Nativity Continuation: Preserves the existing Star of Bethlehem, volumetric god rays,
 *    rolling Judean hills, and holy nativity stable silhouette.
 * 3. Divine Starburst: Star intensifies and radiates a spectacular golden shockwave and burst particles.
 * 4. 30-Second Extended Celebration:
 *    - Santa Claus and leaping reindeer gliding across the starry night sky with golden trails.
 *    - Majestic illuminated Christmas tree with progressively lighting tiers.
 *    - Opening colorful gift boxes with radiating light beams and floating magic sparkles.
 *    - Joyful children celebrating in the falling snow.
 * 5. Immersive Ending: Glowing golden "MERRY CHRISTMAS" with dancing sparkles. No large card or popup!
 * 6. Final Action: Small, elegant "Explore Events →" pill button appears gracefully at the bottom.
 */
@Composable
fun CinematicRevealScreen(
    event: SeasonalEvent,
    isTelugu: Boolean = false,
    onDismiss: () -> Unit,
    onExploreEvent: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val totalDurationSec = 48f

    // Hide bottom navigation bar and reset padding in host while animation is active
    DisposableEffect(Unit) {
        SeasonalEventManager.setCinematicActive(true)
        onDispose {
            SeasonalEventManager.setCinematicActive(false)
        }
    }

    // Ambient Christmas background music
    val mediaPlayer = remember {
        try {
            MediaPlayer.create(context, R.raw.christmas_bgm)?.apply {
                isLooping = true
                setVolume(0.75f, 0.75f)
            }
        } catch (_: Exception) {
            null
        }
    }

    DisposableEffect(Unit) {
        try { mediaPlayer?.start() } catch (_: Exception) {}
        onDispose {
            try {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            } catch (_: Exception) {}
        }
    }

    // Hardware back navigation dismisses safely
    BackHandler {
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        onDismiss()
    }

    // 48-Second Timeline Clock (0.0s to 48.0s)
    val timelineClock = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        timelineClock.animateTo(
            targetValue = totalDurationSec,
            animationSpec = tween(
                durationMillis = (totalDurationSec * 1000).toInt(),
                easing = LinearEasing
            )
        )
    }

    val t = timelineClock.value

    // Pre-allocated realistic snowflakes (44 particles)
    val snowflakes = remember {
        val rand = java.util.Random(101L)
        List(44) { i ->
            Snowflake(
                initialXRatio = rand.nextFloat(),
                speed = 0.05f + rand.nextFloat() * 0.09f,
                sizeDp = 1.0f + rand.nextFloat() * 2.8f,
                baseAlpha = 0.25f + rand.nextFloat() * 0.65f,
                driftFrequency = 1.2f + rand.nextFloat() * 2.2f,
                driftAmplitude = 10f + rand.nextFloat() * 22f,
                isGoldTinged = (i % 6 == 0)
            )
        }
    }

    // Pre-allocated starburst sparkles (42 particles)
    val burstSparkles = remember {
        val rand = java.util.Random(202L)
        List(42) { i ->
            val angle = (i.toFloat() / 42f) * 2f * PI.toFloat() + (rand.nextFloat() * 0.2f)
            BurstSparkle(
                angleRad = angle,
                speedMultiplier = 0.45f + rand.nextFloat() * 0.75f,
                sizeDp = 1.5f + rand.nextFloat() * 3.5f,
                isCoreWhite = (i % 3 == 0)
            )
        }
    }

    // Pre-allocated tree fairy lights across 3 tiers (32 lights)
    val treeLights = remember {
        val colors = listOf(
            Color(0xFFFFD700), // Gold
            Color(0xFFEF4444), // Ruby Red
            Color(0xFF06B6D4), // Cyan
            Color(0xFF10B981), // Emerald
            Color(0xFFF59E0B)  // Amber
        )
        val list = mutableListOf<TreeFairyLight>()
        val rand = java.util.Random(303L)

        // Tier 1: Bottom (14 lights)
        for (i in 0 until 14) {
            val frac = (i.toFloat() / 13f) * 2f - 1f // -1 to +1
            val sag = sin((frac + 1f) * PI.toFloat() / 2f) * 8f
            list.add(
                TreeFairyLight(
                    tier = 1,
                    relX = frac * 52f,
                    relY = 32f + sag + (rand.nextFloat() * 4f - 2f),
                    color = colors[i % colors.size],
                    phase = rand.nextFloat() * 6.28f
                )
            )
        }
        // Tier 2: Middle (11 lights)
        for (i in 0 until 11) {
            val frac = (i.toFloat() / 10f) * 2f - 1f
            val sag = sin((frac + 1f) * PI.toFloat() / 2f) * 6f
            list.add(
                TreeFairyLight(
                    tier = 2,
                    relX = frac * 38f,
                    relY = 0f + sag + (rand.nextFloat() * 3f - 1.5f),
                    color = colors[(i + 2) % colors.size],
                    phase = rand.nextFloat() * 6.28f
                )
            )
        }
        // Tier 3: Top (7 lights)
        for (i in 0 until 7) {
            val frac = (i.toFloat() / 6f) * 2f - 1f
            val sag = sin((frac + 1f) * PI.toFloat() / 2f) * 4f
            list.add(
                TreeFairyLight(
                    tier = 3,
                    relX = frac * 22f,
                    relY = -30f + sag + (rand.nextFloat() * 3f - 1.5f),
                    color = colors[(i + 4) % colors.size],
                    phase = rand.nextFloat() * 6.28f
                )
            )
        }
        list
    }

    // Pre-allocated greeting sparkles (28 particles)
    val greetingSparkles = remember {
        val rand = java.util.Random(404L)
        List(28) {
            GreetingSparkle(
                relX = (rand.nextFloat() - 0.5f) * 280f,
                relY = (rand.nextFloat() - 0.5f) * 110f,
                speed = 0.8f + rand.nextFloat() * 1.5f,
                sizeDp = 1.2f + rand.nextFloat() * 2.8f,
                phase = rand.nextFloat() * 6.28f
            )
        }
    }

    // ── Continuous Camera Choreography ────────────────────────────────
    val cameraScale by remember(t) {
        derivedStateOf {
            when {
                t < 4.5f -> 0.98f + (t / 4.5f) * 0.04f
                t < 9.5f -> 1.02f + ((t - 4.5f) / 5.0f) * 0.04f
                t < 18.0f -> 1.06f - ((t - 9.5f) / 8.5f) * 0.04f
                t < 25.0f -> 1.02f + ((t - 18.0f) / 7.0f) * 0.03f
                else -> 1.02f
            }
        }
    }

    val cameraOffsetY by remember(t) {
        derivedStateOf {
            when {
                t < 4.5f -> 15f * (1f - (t / 4.5f))
                t < 9.5f -> -30f * ((t - 4.5f) / 5.0f)
                t < 18.0f -> -30f + 30f * ((t - 9.5f) / 8.5f)
                t < 26.0f -> 0f
                t < 36.0f -> 8f * ((t - 26.0f) / 10.0f)
                else -> 8f
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF02040A))
    ) {
        // ── Full-Screen Skia Canvas ──────────────────────────────────
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = cameraScale
                    scaleY = cameraScale
                    translationY = cameraOffsetY
                }
        ) {
            val w = size.width
            val h = size.height

            // 1. Deep Midnight Twilight Gradient (Full Bleed)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF020308),
                        Color(0xFF050816),
                        Color(0xFF090E26),
                        Color(0xFF0F122C)
                    ),
                    startY = 0f,
                    endY = h
                )
            )

            // 2. Distant Twinkling Celestial Stars
            drawDistantStars(w, h, t)

            // Star coordinates & Manger coordinates
            val starCenterX = w * 0.5f
            val starCenterY = h * 0.22f
            val mangerCenterX = w * 0.5f
            val mangerCenterY = h * 0.77f

            // Star of Bethlehem radiance factor
            val starIntensity = when {
                t < 3.0f -> (t / 3.0f) * 0.25f
                t < 5.5f -> 0.25f + ((t - 3.0f) / 2.5f) * 0.75f
                t < 18.0f -> 1.0f + sin((t - 5.5f) * 2.5f) * 0.08f
                t < 20.5f -> 1.0f + ((t - 18.0f) / 2.5f) * 1.8f // Supernova surge!
                t < 25.0f -> 2.8f - ((t - 20.5f) / 4.5f) * 1.8f // Soften after burst
                else -> 0.95f + sin((t - 25.0f) * 2f) * 0.08f
            }

            // Volumetric God Rays (Act 2 through Act 3)
            val godRayAlpha = when {
                t < 4.5f -> 0f
                t < 7.0f -> (t - 4.5f) / 2.5f
                t < 18.5f -> 1f
                t < 21.0f -> 1f - (t - 18.5f) / 2.5f
                else -> 0f
            }
            if (godRayAlpha > 0.01f) {
                drawVolumetricGodRays(
                    starX = starCenterX,
                    starY = starCenterY,
                    targetX = mangerCenterX,
                    targetY = mangerCenterY,
                    intensity = starIntensity * godRayAlpha,
                    screenWidth = w,
                    screenHeight = h
                )
            }

            // Star of Bethlehem (Center Zenith)
            if (t > 2.5f) {
                drawStarOfBethlehem(
                    centerX = starCenterX,
                    centerY = starCenterY,
                    intensity = starIntensity,
                    time = t
                )
            }

            // Spectacular Golden Starburst (19.5s – 25.0s)
            if (t in 19.5f..25.0f) {
                val burstT = (t - 19.5f) / 5.5f
                drawStarburstExplosion(
                    centerX = starCenterX,
                    centerY = starCenterY,
                    progress = burstT,
                    sparkles = burstSparkles,
                    w = w,
                    h = h
                )
            }

            // Nativity Landscape & Stable (0.0s – 21.5s, with natural transition)
            val nativityAlpha = when {
                t < 8.0f -> 0f
                t < 10.5f -> (t - 8.0f) / 2.5f
                t < 19.5f -> 1f
                t < 22.0f -> 1f - (t - 19.5f) / 2.5f
                else -> 0f
            }
            if (nativityAlpha > 0.01f) {
                drawBethlehemNativity(
                    w = w,
                    h = h,
                    alpha = nativityAlpha,
                    mangerX = mangerCenterX,
                    mangerY = mangerCenterY
                )
            }

            // Santa's Flying Sleigh with Reindeer (21.0s – 27.5s)
            if (t in 20.8f..27.8f) {
                val sleighProgress = ((t - 20.8f) / 7.0f).coerceIn(0f, 1f)
                drawFlyingSantaSleigh(
                    w = w,
                    h = h,
                    progress = sleighProgress,
                    t = t
                )
            }

            // Festive Snowy Ground, Christmas Tree & Opening Gifts (25.0s – 48.0s)
            val festiveAlpha = when {
                t < 25.0f -> 0f
                t < 27.5f -> (t - 25.0f) / 2.5f
                else -> 1f
            }
            if (festiveAlpha > 0.01f) {
                val treeX = w * 0.5f
                val treeBaseY = h * 0.78f

                drawFestiveWinterLandscape(
                    w = w,
                    h = h,
                    alpha = festiveAlpha,
                    treeX = treeX,
                    treeBaseY = treeBaseY
                )

                // Illuminated Christmas Tree with Progressive Lighting
                drawIlluminatedChristmasTree(
                    treeX = treeX,
                    treeBaseY = treeBaseY,
                    alpha = festiveAlpha,
                    t = t,
                    treeLights = treeLights
                )

                // Opening Gift Boxes under the Tree
                drawOpeningGiftBoxes(
                    treeX = treeX,
                    treeBaseY = treeBaseY,
                    alpha = festiveAlpha,
                    t = t
                )

                // Celebrating Children in the Snow
                drawCelebratingChildren(
                    treeX = treeX,
                    treeBaseY = treeBaseY,
                    alpha = festiveAlpha,
                    t = t
                )
            }

            // Continuous Crystalline Snowfall System (Full Bleed)
            drawSnowfall(
                snowflakes = snowflakes,
                w = w,
                h = h,
                t = t,
                starX = starCenterX,
                starY = starCenterY,
                boostGlow = t > 26.0f
            )

            // Animated Golden Sparkles around Final Greeting (35.0s – 48.0s)
            if (t > 35.0f) {
                val sparkleAlpha = ((t - 35.0f) / 2.5f).coerceIn(0f, 1f)
                drawGreetingSparkles(
                    centerX = w * 0.5f,
                    centerY = h * 0.44f,
                    sparkles = greetingSparkles,
                    alpha = sparkleAlpha,
                    t = t
                )
            }
        }

        // ── Synchronized Narrative Subtitles (No Obscuring Cards) ─────
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            // Act 1: Midnight Stillness (0.8s – 4.2s)
            val act1Alpha = when {
                t in 0.8f..1.8f -> (t - 0.8f) / 1.0f
                t in 1.8f..3.6f -> 1f
                t in 3.6f..4.4f -> 1f - (t - 3.6f) / 0.8f
                else -> 0f
            }
            if (act1Alpha > 0f) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.graphicsLayer { alpha = act1Alpha }
                ) {
                    Text(
                        text = "In the silent stillness of the night...",
                        style = MaterialTheme.typography.titleMedium.copy(
                            letterSpacing = 2.5.sp,
                            fontSize = 17.sp
                        ),
                        fontWeight = FontWeight.Light,
                        color = Color(0xFFE2E8F0),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Heaven prepared to unveil its greatest gift",
                        style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 1.2.sp),
                        color = Color(0xFFFBBF24).copy(alpha = 0.85f),
                        textAlign = TextAlign.Center
                    )
                }
            }

            // Act 2: Star of Bethlehem (5.0s – 8.8s)
            val act2Alpha = when {
                t in 5.0f..6.2f -> (t - 5.0f) / 1.2f
                t in 6.2f..7.8f -> 1f
                t in 7.8f..9.0f -> 1f - (t - 7.8f) / 1.2f
                else -> 0f
            }
            if (act2Alpha > 0f) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.graphicsLayer { alpha = act2Alpha }
                ) {
                    Text(
                        text = "THE STAR OF BETHLEHEM",
                        style = MaterialTheme.typography.titleLarge.copy(
                            letterSpacing = 3.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = Color(0xFFFFE082),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "A celestial beacon shining across eternity",
                        style = MaterialTheme.typography.bodyMedium.copy(letterSpacing = 1.sp),
                        color = Color(0xFFF1F5F9).copy(alpha = 0.9f),
                        textAlign = TextAlign.Center
                    )
                }
            }

            // Act 3: Nativity (9.8s – 17.0s) — Pure English as requested
            val act3Alpha = when {
                t in 9.8f..11.0f -> (t - 9.8f) / 1.2f
                t in 11.0f..15.5f -> 1f
                t in 15.5f..17.2f -> 1f - (t - 15.5f) / 1.7f
                else -> 0f
            }
            if (act3Alpha > 0f) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .padding(top = 160.dp)
                        .graphicsLayer { alpha = act3Alpha }
                ) {
                    Text(
                        text = "A SAVIOR IS BORN",
                        style = MaterialTheme.typography.titleLarge.copy(
                            letterSpacing = 2.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp
                        ),
                        color = Color(0xFFFFD700),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "The Word became flesh and dwelt among us.",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            letterSpacing = 0.5.sp,
                            fontSize = 14.sp
                        ),
                        color = Color(0xFFF8FAFC),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "John 1:14",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.2.sp,
                            fontSize = 13.sp
                        ),
                        color = Color(0xFFFBBF24),
                        textAlign = TextAlign.Center
                    )
                }
            }

            // Act 6 Finale: Glowing MERRY CHRISTMAS (35.5s – 48.0s)
            val finaleAlpha = when {
                t in 35.5f..37.5f -> (t - 35.5f) / 2.0f
                t > 37.5f -> 1f
                else -> 0f
            }
            if (finaleAlpha > 0f) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .padding(bottom = 120.dp)
                        .graphicsLayer {
                            alpha = finaleAlpha
                            scaleX = 0.94f + (finaleAlpha * 0.06f)
                            scaleY = 0.94f + (finaleAlpha * 0.06f)
                        }
                ) {
                    Text(
                        text = "MERRY CHRISTMAS",
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 3.5.sp,
                            fontSize = 32.sp
                        ),
                        color = Color(0xFFFFE082),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "May the joy, peace, and eternal light of Christ bless your home.",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            letterSpacing = 0.8.sp,
                            fontSize = 14.sp,
                            lineHeight = 22.sp
                        ),
                        color = Color(0xFFF1F5F9).copy(alpha = 0.92f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }

        // ── Final Action: Small Elegant "Explore Events →" Button ──────
        // Appears gracefully at bottom after MERRY CHRISTMAS animation (39.5s onward)
        val exploreBtnAlpha = when {
            t < 39.5f -> 0f
            t < 41.5f -> (t - 39.5f) / 2.0f
            else -> 1f
        }
        if (exploreBtnAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 44.dp)
                    .graphicsLayer { alpha = exploreBtnAlpha },
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    onClick = {
                        try { mediaPlayer?.stop() } catch (_: Exception) {}
                        onExploreEvent()
                    },
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xFFD97706),
                    border = BorderStroke(1.5.dp, Color(0xFFFFE082).copy(alpha = 0.8f)),
                    shadowElevation = 8.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Explore Events",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────
// Skia Canvas Procedural Drawing Functions
// ─────────────────────────────────────────────────────────────

private fun DrawScope.drawDistantStars(w: Float, h: Float, t: Float) {
    val starCoords = listOf(
        Offset(w * 0.10f, h * 0.10f),
        Offset(w * 0.24f, h * 0.07f),
        Offset(w * 0.74f, h * 0.09f),
        Offset(w * 0.90f, h * 0.14f),
        Offset(w * 0.15f, h * 0.28f),
        Offset(w * 0.86f, h * 0.26f),
        Offset(w * 0.35f, h * 0.16f),
        Offset(w * 0.65f, h * 0.18f),
        Offset(w * 0.06f, h * 0.42f),
        Offset(w * 0.94f, h * 0.38f),
        Offset(w * 0.48f, h * 0.08f)
    )

    starCoords.forEachIndexed { i, pos ->
        val twinkle = (sin(t * 2.8f + i * 1.4f) * 0.5f + 0.5f).coerceIn(0.2f, 0.95f)
        drawCircle(
            color = Color.White.copy(alpha = twinkle * 0.75f),
            radius = 1.3.dp.toPx(),
            center = pos
        )
    }
}

private fun DrawScope.drawVolumetricGodRays(
    starX: Float,
    starY: Float,
    targetX: Float,
    targetY: Float,
    intensity: Float,
    screenWidth: Float,
    screenHeight: Float
) {
    val beamPath = Path().apply {
        moveTo(starX - 8.dp.toPx(), starY)
        lineTo(starX + 8.dp.toPx(), starY)
        lineTo(targetX + 68.dp.toPx(), targetY)
        lineTo(targetX - 68.dp.toPx(), targetY)
        close()
    }

    drawPath(
        path = beamPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                Color(0xFFFFD700).copy(alpha = 0.45f * intensity),
                Color(0xFFFBBF24).copy(alpha = 0.26f * intensity),
                Color(0xFFFEF3C7).copy(alpha = 0.10f * intensity),
                Color.Transparent
            ),
            startY = starY,
            endY = targetY + 30.dp.toPx()
        )
    )

    val leftBeam = Path().apply {
        moveTo(starX, starY)
        lineTo(0f, screenHeight * 0.85f)
        lineTo(0f, screenHeight)
        close()
    }
    drawPath(
        path = leftBeam,
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFFFFD700).copy(alpha = 0.12f * intensity), Color.Transparent),
            center = Offset(starX, starY),
            radius = screenHeight * 0.9f
        )
    )

    val rightBeam = Path().apply {
        moveTo(starX, starY)
        lineTo(screenWidth, screenHeight * 0.85f)
        lineTo(screenWidth, screenHeight)
        close()
    }
    drawPath(
        path = rightBeam,
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFFFFD700).copy(alpha = 0.12f * intensity), Color.Transparent),
            center = Offset(starX, starY),
            radius = screenHeight * 0.9f
        )
    )
}

private fun DrawScope.drawStarOfBethlehem(
    centerX: Float,
    centerY: Float,
    intensity: Float,
    time: Float
) {
    val pulse = 1f + sin(time * 3f) * 0.08f

    // 1. Concentric Radial Halos
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFFFFFBEB).copy(alpha = (0.85f * intensity).coerceIn(0f, 1f)),
                Color(0xFFFFD700).copy(alpha = (0.45f * intensity).coerceIn(0f, 1f)),
                Color(0xFFF59E0B).copy(alpha = (0.18f * intensity).coerceIn(0f, 1f)),
                Color.Transparent
            ),
            center = Offset(centerX, centerY),
            radius = 110.dp.toPx() * pulse
        ),
        radius = 110.dp.toPx() * pulse,
        center = Offset(centerX, centerY)
    )

    // 2. Horizontal Anamorphic Lens Flare
    val flareWidth = 320.dp.toPx() * pulse
    val flareHeight = 2.5.dp.toPx()
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color(0xFF67E8F9).copy(alpha = (0.25f * intensity).coerceIn(0f, 1f)),
                Color(0xFFFFFBEB).copy(alpha = (0.90f * intensity).coerceIn(0f, 1f)),
                Color(0xFFFFD700).copy(alpha = (0.85f * intensity).coerceIn(0f, 1f)),
                Color(0xFF67E8F9).copy(alpha = (0.25f * intensity).coerceIn(0f, 1f)),
                Color.Transparent
            ),
            startX = centerX - flareWidth / 2f,
            endX = centerX + flareWidth / 2f
        ),
        topLeft = Offset(centerX - flareWidth / 2f, centerY - flareHeight / 2f),
        size = Size(flareWidth, flareHeight)
    )

    // 3. Mathematical 8-Point Star with Elongated Downward Guiding Beam
    val verticalBeamLength = 48.dp.toPx() * pulse
    val downwardBeamLength = 76.dp.toPx() * pulse
    val horizontalBeamLength = 38.dp.toPx() * pulse
    val diagonalBeamLength = 22.dp.toPx() * pulse
    val coreThickness = 6.dp.toPx()

    val starPath = Path().apply {
        moveTo(centerX, centerY - verticalBeamLength)
        lineTo(centerX + coreThickness, centerY - coreThickness)
        lineTo(centerX + diagonalBeamLength, centerY - diagonalBeamLength)
        lineTo(centerX + coreThickness, centerY)
        lineTo(centerX + horizontalBeamLength, centerY)
        lineTo(centerX + coreThickness, centerY + coreThickness)
        lineTo(centerX + diagonalBeamLength, centerY + diagonalBeamLength)
        lineTo(centerX, centerY + coreThickness)
        lineTo(centerX, centerY + downwardBeamLength)
        lineTo(centerX - coreThickness, centerY + coreThickness)
        lineTo(centerX - diagonalBeamLength, centerY + diagonalBeamLength)
        lineTo(centerX - coreThickness, centerY)
        lineTo(centerX - horizontalBeamLength, centerY)
        lineTo(centerX - coreThickness, centerY - coreThickness)
        lineTo(centerX - diagonalBeamLength, centerY - diagonalBeamLength)
        lineTo(centerX, centerY - coreThickness)
        close()
    }

    drawPath(
        path = starPath,
        brush = Brush.radialGradient(
            colors = listOf(Color.White, Color(0xFFFFFBEB), Color(0xFFFFD700)),
            center = Offset(centerX, centerY),
            radius = 35.dp.toPx()
        )
    )

    // Brilliant white focal nucleus
    drawCircle(
        color = Color.White.copy(alpha = (0.95f * intensity).coerceIn(0f, 1f)),
        radius = 4.dp.toPx() * pulse,
        center = Offset(centerX, centerY)
    )
}

/**
 * Spectacular Golden Starburst with expanding shockwave and sparkling particles.
 */
private fun DrawScope.drawStarburstExplosion(
    centerX: Float,
    centerY: Float,
    progress: Float,
    sparkles: List<BurstSparkle>,
    w: Float,
    h: Float
) {
    val ringAlpha = (1f - progress).coerceIn(0f, 1f)
    val ringRadius = (w * 0.95f) * sqrt(progress)

    // Expanding golden shockwave ring
    drawCircle(
        color = Color(0xFFFFD700).copy(alpha = ringAlpha * 0.45f),
        radius = ringRadius,
        center = Offset(centerX, centerY),
        style = Stroke(width = (6.dp.toPx() * (1f - progress * 0.7f)))
    )
    drawCircle(
        color = Color.White.copy(alpha = ringAlpha * 0.6f),
        radius = ringRadius * 0.96f,
        center = Offset(centerX, centerY),
        style = Stroke(width = 2.dp.toPx())
    )

    // 36 Radiant bursts spikes
    val spikeCount = 36
    val maxSpikeLen = (w * 0.65f) * progress
    for (i in 0 until spikeCount) {
        val angle = (i.toFloat() / spikeCount.toFloat()) * 2f * PI.toFloat()
        val cosA = cos(angle)
        val sinA = sin(angle)
        val startR = 15.dp.toPx()
        val endR = startR + maxSpikeLen * (if (i % 2 == 0) 1.0f else 0.7f)
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(Color.White.copy(alpha = ringAlpha * 0.8f), Color.Transparent),
                start = Offset(centerX + cosA * startR, centerY + sinA * startR),
                end = Offset(centerX + cosA * endR, centerY + sinA * endR)
            ),
            start = Offset(centerX + cosA * startR, centerY + sinA * startR),
            end = Offset(centerX + cosA * endR, centerY + sinA * endR),
            strokeWidth = if (i % 4 == 0) 2.5.dp.toPx() else 1.2.dp.toPx()
        )
    }

    // Exploding sparkles radiating outward
    sparkles.forEach { sp ->
        val dist = (w * 0.75f) * progress * sp.speedMultiplier
        val sx = centerX + cos(sp.angleRad) * dist
        val sy = centerY + sin(sp.angleRad) * dist
        val pAlpha = (1f - progress * 0.9f).coerceIn(0f, 1f)
        val pColor = if (sp.isCoreWhite) Color.White.copy(alpha = pAlpha) else Color(0xFFFFE082).copy(alpha = pAlpha)

        drawCircle(
            color = pColor,
            radius = sp.sizeDp.dp.toPx() * (1f - progress * 0.4f),
            center = Offset(sx, sy)
        )
    }
}

private fun DrawScope.drawBethlehemNativity(
    w: Float,
    h: Float,
    alpha: Float,
    mangerX: Float,
    mangerY: Float
) {
    // Rolling hills of Judea
    val hillPath = Path().apply {
        moveTo(0f, h * 0.74f)
        cubicTo(w * 0.25f, h * 0.71f, w * 0.35f, h * 0.77f, w * 0.5f, h * 0.75f)
        cubicTo(w * 0.65f, h * 0.73f, w * 0.8f, h * 0.79f, w, h * 0.75f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    drawPath(path = hillPath, color = Color(0xFF060914).copy(alpha = alpha))

    // Warm heavenly pool of illumination around Manger
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFFFFD54F).copy(alpha = 0.45f * alpha),
                Color(0xFFF59E0B).copy(alpha = 0.22f * alpha),
                Color.Transparent
            ),
            center = Offset(mangerX, mangerY),
            radius = 120.dp.toPx()
        ),
        radius = 120.dp.toPx(),
        center = Offset(mangerX, mangerY)
    )

    val silColor = Color(0xFF03050A).copy(alpha = alpha)

    // Palm trees
    val p1Base = Offset(w * 0.16f, h * 0.74f)
    drawLine(color = silColor, start = p1Base, end = Offset(p1Base.x - 4.dp.toPx(), p1Base.y - 42.dp.toPx()), strokeWidth = 3.dp.toPx())
    drawCircle(color = silColor, radius = 12.dp.toPx(), center = Offset(p1Base.x - 4.dp.toPx(), p1Base.y - 44.dp.toPx()))

    val p2Base = Offset(w * 0.84f, h * 0.76f)
    drawLine(color = silColor, start = p2Base, end = Offset(p2Base.x + 6.dp.toPx(), p2Base.y - 46.dp.toPx()), strokeWidth = 3.dp.toPx())
    drawCircle(color = silColor, radius = 14.dp.toPx(), center = Offset(p2Base.x + 6.dp.toPx(), p2Base.y - 48.dp.toPx()))

    // Nativity Stable Silhouette
    val stableWidth = 110.dp.toPx()
    val stableHeight = 65.dp.toPx()
    val stableLeft = mangerX - stableWidth / 2f
    val stableTop = mangerY - stableHeight

    val roofPath = Path().apply {
        moveTo(mangerX, stableTop - 8.dp.toPx())
        lineTo(stableLeft - 10.dp.toPx(), stableTop + 24.dp.toPx())
        lineTo(stableLeft + stableWidth + 10.dp.toPx(), stableTop + 24.dp.toPx())
        close()
    }
    drawPath(path = roofPath, color = silColor)

    // Stable Pillars
    drawLine(color = silColor, start = Offset(stableLeft + 6.dp.toPx(), stableTop + 20.dp.toPx()), end = Offset(stableLeft + 6.dp.toPx(), mangerY + 10.dp.toPx()), strokeWidth = 4.dp.toPx())
    drawLine(color = silColor, start = Offset(stableLeft + stableWidth - 6.dp.toPx(), stableTop + 20.dp.toPx()), end = Offset(stableLeft + stableWidth - 6.dp.toPx(), mangerY + 10.dp.toPx()), strokeWidth = 4.dp.toPx())

    // Manger Crib
    val cribW = 32.dp.toPx()
    val cribH = 16.dp.toPx()
    drawRect(color = silColor, topLeft = Offset(mangerX - cribW / 2f, mangerY - 8.dp.toPx()), size = Size(cribW, cribH))

    // Infant Jesus Swaddling Glow
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color.White.copy(alpha = 0.95f * alpha), Color(0xFFFFD54F).copy(alpha = 0.6f * alpha), Color.Transparent),
            center = Offset(mangerX, mangerY - 4.dp.toPx()),
            radius = 16.dp.toPx()
        ),
        radius = 16.dp.toPx(),
        center = Offset(mangerX, mangerY - 4.dp.toPx())
    )

    // Mary Kneeling
    val maryX = mangerX - 26.dp.toPx()
    val maryY = mangerY + 2.dp.toPx()
    drawCircle(color = silColor, radius = 5.dp.toPx(), center = Offset(maryX, maryY - 22.dp.toPx()))
    val maryBody = Path().apply {
        moveTo(maryX, maryY - 17.dp.toPx())
        lineTo(maryX + 12.dp.toPx(), maryY)
        lineTo(maryX - 12.dp.toPx(), maryY)
        close()
    }
    drawPath(path = maryBody, color = silColor)

    // Joseph Standing holding staff
    val josephX = mangerX + 28.dp.toPx()
    val josephY = mangerY + 2.dp.toPx()
    drawCircle(color = silColor, radius = 6.dp.toPx(), center = Offset(josephX, josephY - 34.dp.toPx()))
    val josephBody = Path().apply {
        moveTo(josephX, josephY - 28.dp.toPx())
        lineTo(josephX + 14.dp.toPx(), josephY)
        lineTo(josephX - 10.dp.toPx(), josephY)
        close()
    }
    drawPath(path = josephBody, color = silColor)
    drawLine(color = silColor, start = Offset(josephX + 16.dp.toPx(), josephY - 36.dp.toPx()), end = Offset(josephX + 16.dp.toPx(), josephY), strokeWidth = 2.dp.toPx())
}

/**
 * Santa Claus flying in his magical sleigh with galloping reindeer across starry night sky.
 */
private fun DrawScope.drawFlyingSantaSleigh(
    w: Float,
    h: Float,
    progress: Float,
    t: Float
) {
    val startX = -w * 0.3f
    val endX = w * 1.3f
    val currentX = startX + (endX - startX) * progress
    val bobY = sin(progress * 14f) * 12.dp.toPx()
    val currentY = h * 0.32f + bobY

    val silColor = Color(0xFF1E293B).copy(alpha = 0.92f)
    val goldTrail = Color(0xFFFFD700)

    // 1. Golden Fairy Dust Trail streaming behind the sleigh
    val trailCount = 20
    for (i in 0 until trailCount) {
        val frac = i.toFloat() / trailCount.toFloat()
        val tx = currentX - 25.dp.toPx() - (frac * 110.dp.toPx())
        val ty = currentY + 6.dp.toPx() + sin(t * 8f + i) * 6.dp.toPx()
        val tAlpha = (1f - frac) * 0.75f
        drawCircle(
            color = goldTrail.copy(alpha = tAlpha),
            radius = (2.2.dp.toPx() * (1f - frac * 0.6f)),
            center = Offset(tx, ty)
        )
    }

    // 2. Santa's Sleigh Silhouette
    val sleighPath = Path().apply {
        // Curved runner
        moveTo(currentX - 22.dp.toPx(), currentY + 12.dp.toPx())
        cubicTo(currentX, currentY + 12.dp.toPx(), currentX + 14.dp.toPx(), currentY + 10.dp.toPx(), currentX + 22.dp.toPx(), currentY + 2.dp.toPx())
        // Sleigh body
        moveTo(currentX - 18.dp.toPx(), currentY + 10.dp.toPx())
        lineTo(currentX - 18.dp.toPx(), currentY - 2.dp.toPx())
        lineTo(currentX - 6.dp.toPx(), currentY - 2.dp.toPx())
        lineTo(currentX + 10.dp.toPx(), currentY + 2.dp.toPx())
        lineTo(currentX + 18.dp.toPx(), currentY + 8.dp.toPx())
        close()
    }
    drawPath(path = sleighPath, color = silColor)

    // Toy bag in the back
    drawCircle(color = silColor, radius = 7.dp.toPx(), center = Offset(currentX - 12.dp.toPx(), currentY - 4.dp.toPx()))

    // Santa figure
    drawCircle(color = silColor, radius = 5.dp.toPx(), center = Offset(currentX + 2.dp.toPx(), currentY - 8.dp.toPx()))
    // Santa hat pom-pom
    drawCircle(color = Color.White.copy(alpha = 0.85f), radius = 2.dp.toPx(), center = Offset(currentX - 2.dp.toPx(), currentY - 12.dp.toPx()))

    // Reins
    drawLine(
        color = Color(0xFFFFD700).copy(alpha = 0.65f),
        start = Offset(currentX + 8.dp.toPx(), currentY - 4.dp.toPx()),
        end = Offset(currentX + 54.dp.toPx(), currentY - 6.dp.toPx()),
        strokeWidth = 1.dp.toPx()
    )

    // 3. Leaping Reindeer (2 staggered silhouettes)
    listOf(Offset(currentX + 54.dp.toPx(), currentY - 4.dp.toPx()), Offset(currentX + 88.dp.toPx(), currentY - 8.dp.toPx())).forEachIndexed { idx, pos ->
        val legAnim = sin(t * 12f + idx * 2f) * 4.dp.toPx()
        // Torso
        drawOval(
            color = silColor,
            topLeft = Offset(pos.x - 10.dp.toPx(), pos.y - 4.dp.toPx()),
            size = Size(18.dp.toPx(), 9.dp.toPx())
        )
        // Neck & Head
        drawCircle(color = silColor, radius = 4.dp.toPx(), center = Offset(pos.x + 10.dp.toPx(), pos.y - 8.dp.toPx()))
        // Antlers
        drawLine(color = silColor, start = Offset(pos.x + 10.dp.toPx(), pos.y - 8.dp.toPx()), end = Offset(pos.x + 8.dp.toPx(), pos.y - 16.dp.toPx()), strokeWidth = 1.5.dp.toPx())
        drawLine(color = silColor, start = Offset(pos.x + 9.dp.toPx(), pos.y - 12.dp.toPx()), end = Offset(pos.x + 13.dp.toPx(), pos.y - 15.dp.toPx()), strokeWidth = 1.2.dp.toPx())
        // Front & Back Leaping Legs
        drawLine(color = silColor, start = Offset(pos.x + 6.dp.toPx(), pos.y + 2.dp.toPx()), end = Offset(pos.x + 14.dp.toPx(), pos.y + 12.dp.toPx() + legAnim), strokeWidth = 1.8.dp.toPx())
        drawLine(color = silColor, start = Offset(pos.x - 6.dp.toPx(), pos.y + 2.dp.toPx()), end = Offset(pos.x - 14.dp.toPx(), pos.y + 10.dp.toPx() - legAnim), strokeWidth = 1.8.dp.toPx())
    }
}

/**
 * Snowy landscape with warm illumination for the festive celebration.
 */
private fun DrawScope.drawFestiveWinterLandscape(
    w: Float,
    h: Float,
    alpha: Float,
    treeX: Float,
    treeBaseY: Float
) {
    // Soft snow-covered hill
    val snowHill = Path().apply {
        moveTo(0f, h * 0.74f)
        cubicTo(w * 0.3f, h * 0.71f, w * 0.7f, h * 0.77f, w, h * 0.74f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    drawPath(path = snowHill, color = Color(0xFF090E1F).copy(alpha = alpha))

    // Warm festive golden pool under the Christmas Tree
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFFFFD54F).copy(alpha = 0.40f * alpha),
                Color(0xFFF59E0B).copy(alpha = 0.18f * alpha),
                Color.Transparent
            ),
            center = Offset(treeX, treeBaseY),
            radius = 140.dp.toPx()
        ),
        radius = 140.dp.toPx(),
        center = Offset(treeX, treeBaseY)
    )
}

/**
 * Magnificent Multi-Tiered Christmas Tree with Progressively Illuminating Fairy Lights.
 */
private fun DrawScope.drawIlluminatedChristmasTree(
    treeX: Float,
    treeBaseY: Float,
    alpha: Float,
    t: Float,
    treeLights: List<TreeFairyLight>
) {
    val treeColor = Color(0xFF05170E).copy(alpha = alpha) // Deep evergreen pine

    // Tree Trunk
    drawRect(
        color = Color(0xFF1E130B).copy(alpha = alpha),
        topLeft = Offset(treeX - 6.dp.toPx(), treeBaseY - 14.dp.toPx()),
        size = Size(12.dp.toPx(), 16.dp.toPx())
    )

    // Tier 1 (Bottom wide tier)
    val tier1Path = Path().apply {
        moveTo(treeX, treeBaseY - 60.dp.toPx())
        lineTo(treeX + 54.dp.toPx(), treeBaseY - 12.dp.toPx())
        cubicTo(treeX + 30.dp.toPx(), treeBaseY - 8.dp.toPx(), treeX - 30.dp.toPx(), treeBaseY - 8.dp.toPx(), treeX - 54.dp.toPx(), treeBaseY - 12.dp.toPx())
        close()
    }
    drawPath(path = tier1Path, color = treeColor)

    // Tier 2 (Middle tier)
    val tier2Path = Path().apply {
        moveTo(treeX, treeBaseY - 95.dp.toPx())
        lineTo(treeX + 42.dp.toPx(), treeBaseY - 50.dp.toPx())
        cubicTo(treeX + 22.dp.toPx(), treeBaseY - 46.dp.toPx(), treeX - 22.dp.toPx(), treeBaseY - 46.dp.toPx(), treeX - 42.dp.toPx(), treeBaseY - 50.dp.toPx())
        close()
    }
    drawPath(path = tier2Path, color = treeColor)

    // Tier 3 (Top tier)
    val tier3Path = Path().apply {
        moveTo(treeX, treeBaseY - 130.dp.toPx())
        lineTo(treeX + 28.dp.toPx(), treeBaseY - 85.dp.toPx())
        cubicTo(treeX + 14.dp.toPx(), treeBaseY - 82.dp.toPx(), treeX - 14.dp.toPx(), treeBaseY - 82.dp.toPx(), treeX - 28.dp.toPx(), treeBaseY - 85.dp.toPx())
        close()
    }
    drawPath(path = tier3Path, color = treeColor)

    // ── Progressive Illumination of Fairy Lights ─────────────────────
    // Tier 1 turns on at 27.5s, Tier 2 at 29.0s, Tier 3 at 30.5s
    treeLights.forEach { light ->
        val turnOnTime = when (light.tier) {
            1 -> 27.5f
            2 -> 29.0f
            else -> 30.5f
        }

        if (t >= turnOnTime) {
            val lightTurnProgress = ((t - turnOnTime) / 1.0f).coerceIn(0f, 1f)
            val twinkle = (sin(t * 4.5f + light.phase) * 0.35f + 0.65f) * lightTurnProgress
            val lx = treeX + light.relX.dp.toPx()
            val ly = (treeBaseY - 50.dp.toPx()) + light.relY.dp.toPx()

            // Soft glowing aura
            drawCircle(
                color = light.color.copy(alpha = twinkle * 0.35f * alpha),
                radius = 6.dp.toPx(),
                center = Offset(lx, ly)
            )
            // Crisp bright light bulb
            drawCircle(
                color = light.color.copy(alpha = twinkle * 0.95f * alpha),
                radius = 2.5.dp.toPx(),
                center = Offset(lx, ly)
            )
        }
    }

    // Brilliant Golden Star Topper (lights at 31.5s)
    if (t >= 31.0f) {
        val starApexProgress = ((t - 31.0f) / 1.2f).coerceIn(0f, 1f)
        val apexPulse = 1f + sin(t * 3f) * 0.08f
        val apexX = treeX
        val apexY = treeBaseY - 134.dp.toPx()

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFFFD700).copy(alpha = 0.8f * starApexProgress * alpha), Color.Transparent),
                center = Offset(apexX, apexY),
                radius = 18.dp.toPx() * apexPulse
            ),
            radius = 18.dp.toPx() * apexPulse,
            center = Offset(apexX, apexY)
        )

        // 5-Point Topper Star
        drawCircle(
            color = Color.White.copy(alpha = 0.95f * starApexProgress * alpha),
            radius = 3.5.dp.toPx() * apexPulse,
            center = Offset(apexX, apexY)
        )
    }
}

/**
 * Colorful Gift Boxes opening with animated vertical light rays and floating sparkles.
 */
private fun DrawScope.drawOpeningGiftBoxes(
    treeX: Float,
    treeBaseY: Float,
    alpha: Float,
    t: Float
) {
    if (t < 28.5f) return
    val boxAlpha = ((t - 28.5f) / 1.5f).coerceIn(0f, 1f) * alpha

    // Gift 1: Crimson Red with Gold Ribbon (Left)
    val g1X = treeX - 32.dp.toPx()
    val g1Y = treeBaseY - 4.dp.toPx()
    val g1W = 18.dp.toPx()
    val g1H = 14.dp.toPx()

    // Gift 2: Royal Gold with Ruby Ribbon (Center)
    val g2X = treeX + 4.dp.toPx()
    val g2Y = treeBaseY - 2.dp.toPx()
    val g2W = 16.dp.toPx()
    val g2H = 12.dp.toPx()

    // Gift 3: Emerald Green with Silver Ribbon (Right)
    val g3X = treeX + 24.dp.toPx()
    val g3Y = treeBaseY - 5.dp.toPx()
    val g3W = 14.dp.toPx()
    val g3H = 15.dp.toPx()

    // Base boxes
    drawRect(color = Color(0xFFDC2626).copy(alpha = boxAlpha), topLeft = Offset(g1X, g1Y), size = Size(g1W, g1H))
    drawRect(color = Color(0xFFD97706).copy(alpha = boxAlpha), topLeft = Offset(g2X, g2Y), size = Size(g2W, g2H))
    drawRect(color = Color(0xFF059669).copy(alpha = boxAlpha), topLeft = Offset(g3X, g3Y), size = Size(g3W, g3H))

    // Vertical Ribbons
    drawRect(color = Color(0xFFFFD700).copy(alpha = boxAlpha), topLeft = Offset(g1X + g1W / 2f - 1.5.dp.toPx(), g1Y), size = Size(3.dp.toPx(), g1H))
    drawRect(color = Color(0xFFDC2626).copy(alpha = boxAlpha), topLeft = Offset(g2X + g2W / 2f - 1.5.dp.toPx(), g2Y), size = Size(3.dp.toPx(), g2H))
    drawRect(color = Color(0xFFF1F5F9).copy(alpha = boxAlpha), topLeft = Offset(g3X + g3W / 2f - 1.5.dp.toPx(), g3Y), size = Size(3.dp.toPx(), g3H))

    // Open Lids and Light Beams (at 31.0s)
    if (t >= 31.0f) {
        val openProgress = ((t - 31.0f) / 1.5f).coerceIn(0f, 1f)
        val lidLift = 6.dp.toPx() * openProgress

        // Gift 1 Lid popping open
        drawRect(
            color = Color(0xFFB91C1C).copy(alpha = boxAlpha),
            topLeft = Offset(g1X - 2.dp.toPx(), g1Y - 4.dp.toPx() - lidLift),
            size = Size(g1W + 4.dp.toPx(), 4.dp.toPx())
        )
        // Gift 2 Lid
        drawRect(
            color = Color(0xFFB45309).copy(alpha = boxAlpha),
            topLeft = Offset(g2X - 2.dp.toPx(), g2Y - 4.dp.toPx() - lidLift),
            size = Size(g2W + 4.dp.toPx(), 4.dp.toPx())
        )

        // Radiating Golden Magic Beams shooting upwards from boxes
        val beamH = 45.dp.toPx() * openProgress
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color(0xFFFFD700).copy(alpha = 0.5f * openProgress * boxAlpha)),
                startY = g1Y - beamH,
                endY = g1Y
            ),
            topLeft = Offset(g1X + 2.dp.toPx(), g1Y - beamH),
            size = Size(g1W - 4.dp.toPx(), beamH)
        )
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color(0xFFFFE082).copy(alpha = 0.5f * openProgress * boxAlpha)),
                startY = g2Y - beamH,
                endY = g2Y
            ),
            topLeft = Offset(g2X + 2.dp.toPx(), g2Y - beamH),
            size = Size(g2W - 4.dp.toPx(), beamH)
        )
    }
}

/**
 * Silhouettes of Children celebrating in the falling snow around the tree.
 */
private fun DrawScope.drawCelebratingChildren(
    treeX: Float,
    treeBaseY: Float,
    alpha: Float,
    t: Float
) {
    if (t < 30.0f) return
    val childAlpha = ((t - 30.0f) / 2.0f).coerceIn(0f, 1f) * alpha
    val silColor = Color(0xFF03050A).copy(alpha = childAlpha)

    // Child 1 (Left of tree, raising arms in celebration)
    val c1X = treeX - 68.dp.toPx()
    val c1Y = treeBaseY + 2.dp.toPx()
    val bob = sin(t * 5f) * 2.dp.toPx()

    drawCircle(color = silColor, radius = 4.5.dp.toPx(), center = Offset(c1X, c1Y - 26.dp.toPx() + bob))
    val body1 = Path().apply {
        moveTo(c1X, c1Y - 21.dp.toPx() + bob)
        lineTo(c1X + 8.dp.toPx(), c1Y + bob)
        lineTo(c1X - 8.dp.toPx(), c1Y + bob)
        close()
    }
    drawPath(path = body1, color = silColor)
    // Left & Right raised arms
    drawLine(color = silColor, start = Offset(c1X - 4.dp.toPx(), c1Y - 18.dp.toPx() + bob), end = Offset(c1X - 12.dp.toPx(), c1Y - 28.dp.toPx() + bob), strokeWidth = 2.dp.toPx())
    drawLine(color = silColor, start = Offset(c1X + 4.dp.toPx(), c1Y - 18.dp.toPx() + bob), end = Offset(c1X + 12.dp.toPx(), c1Y - 28.dp.toPx() + bob), strokeWidth = 2.dp.toPx())

    // Child 2 (Right of tree, dancing with joyous gesture)
    val c2X = treeX + 66.dp.toPx()
    val c2Y = treeBaseY + 3.dp.toPx()
    val bob2 = cos(t * 5f) * 2.dp.toPx()

    drawCircle(color = silColor, radius = 4.5.dp.toPx(), center = Offset(c2X, c2Y - 24.dp.toPx() + bob2))
    val body2 = Path().apply {
        moveTo(c2X, c2Y - 19.dp.toPx() + bob2)
        lineTo(c2X + 7.dp.toPx(), c2Y + bob2)
        lineTo(c2X - 7.dp.toPx(), c2Y + bob2)
        close()
    }
    drawPath(path = body2, color = silColor)
    drawLine(color = silColor, start = Offset(c2X - 4.dp.toPx(), c2Y - 16.dp.toPx() + bob2), end = Offset(c2X - 10.dp.toPx(), c2Y - 25.dp.toPx() + bob2), strokeWidth = 2.dp.toPx())
    drawLine(color = silColor, start = Offset(c2X + 4.dp.toPx(), c2Y - 16.dp.toPx() + bob2), end = Offset(c2X + 11.dp.toPx(), c2Y - 23.dp.toPx() + bob2), strokeWidth = 2.dp.toPx())
}

/**
 * Dancing golden sparkles around the MERRY CHRISTMAS greeting.
 */
private fun DrawScope.drawGreetingSparkles(
    centerX: Float,
    centerY: Float,
    sparkles: List<GreetingSparkle>,
    alpha: Float,
    t: Float
) {
    sparkles.forEach { sp ->
        val twinkle = (sin(t * sp.speed * 4f + sp.phase) * 0.5f + 0.5f).coerceIn(0.1f, 1f)
        val sx = centerX + sp.relX.dp.toPx() + cos(t * sp.speed + sp.phase) * 6.dp.toPx()
        val sy = centerY + sp.relY.dp.toPx() + sin(t * sp.speed + sp.phase) * 6.dp.toPx()

        drawCircle(
            color = Color(0xFFFFD700).copy(alpha = twinkle * 0.85f * alpha),
            radius = sp.sizeDp.dp.toPx(),
            center = Offset(sx, sy)
        )
    }
}

private fun DrawScope.drawSnowfall(
    snowflakes: List<Snowflake>,
    w: Float,
    h: Float,
    t: Float,
    starX: Float,
    starY: Float,
    boostGlow: Boolean
) {
    snowflakes.forEach { flake ->
        val y = ((flake.initialXRatio * h) + (t * flake.speed * h)) % h
        val drift = sin(t * flake.driftFrequency + flake.initialXRatio * 10f) * flake.driftAmplitude
        val x = ((flake.initialXRatio * w) + drift) % w

        val distToStar = sqrt((x - starX).pow(2) + (y - starY).pow(2))
        val isNearBeam = distToStar < (w * 0.45f)

        val flakeColor = when {
            boostGlow && flake.isGoldTinged -> Color(0xFFFFE082).copy(alpha = (flake.baseAlpha * 1.1f).coerceIn(0.3f, 0.95f))
            flake.isGoldTinged || isNearBeam -> Color(0xFFFEF3C7).copy(alpha = flake.baseAlpha.coerceIn(0.2f, 0.9f))
            else -> Color.White.copy(alpha = (flake.baseAlpha * 0.8f).coerceIn(0.15f, 0.85f))
        }

        drawCircle(
            color = flakeColor,
            radius = flake.sizeDp.dp.toPx(),
            center = Offset(x, y)
        )
    }
}

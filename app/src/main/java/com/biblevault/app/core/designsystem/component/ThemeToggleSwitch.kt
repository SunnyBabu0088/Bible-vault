package com.biblevault.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Premium compact Light/Dark mode pill toggle switch.
 *
 * LIGHT MODE:
 * ┌─────────────────┐
 * │  ☀        ●     │
 * └─────────────────┘
 *
 * DARK MODE:
 * ┌─────────────────┐
 * │  ●        ☾     │
 * └─────────────────┘
 *
 * Visual specifications:
 * - Width: 56dp, Height: 30dp, fully rounded pill
 * - White circular thumb: 24dp diameter with subtle elevation
 * - Light Mode: Soft gray track, sun icon on left, thumb on right
 * - Dark Mode: Dark charcoal/black track, thumb on left, moon icon on right
 * - Smooth 380ms animation without bounce, flicker, or layout shift
 */
@Composable
fun ThemeToggleSwitch(
    isDark: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animDuration = 380
    val easing = FastOutSlowInEasing

    val targetDescription = if (isDark) "Switch to light mode" else "Switch to dark mode"

    // Track background: soft gray in Light Mode, dark charcoal/black in Dark Mode
    val trackBgColor by animateColorAsState(
        targetValue = if (isDark) Color(0xFF14171E) else Color(0xFFE2E4E9),
        animationSpec = tween(durationMillis = animDuration, easing = easing),
        label = "trackBgColor"
    )

    val trackBorderColor by animateColorAsState(
        targetValue = if (isDark) Color(0xFF282F3D) else Color(0xFFD0D5DD),
        animationSpec = tween(durationMillis = animDuration, easing = easing),
        label = "trackBorderColor"
    )

    // Thumb slide offset:
    // When Dark: thumb is on the left at x = 3dp
    // When Light: thumb is on the right at x = (56 - 24 - 3) = 29dp
    val thumbOffset by animateDpAsState(
        targetValue = if (isDark) 3.dp else 29.dp,
        animationSpec = tween(durationMillis = animDuration, easing = easing),
        label = "thumbOffset"
    )

    // Sun icon animation (left side, visible in Light Mode)
    val sunAlpha by animateFloatAsState(
        targetValue = if (isDark) 0f else 1f,
        animationSpec = tween(durationMillis = animDuration, easing = easing),
        label = "sunAlpha"
    )
    val sunScale by animateFloatAsState(
        targetValue = if (isDark) 0.75f else 1f,
        animationSpec = tween(durationMillis = animDuration, easing = easing),
        label = "sunScale"
    )

    // Moon icon animation (right side, visible in Dark Mode)
    val moonAlpha by animateFloatAsState(
        targetValue = if (isDark) 1f else 0f,
        animationSpec = tween(durationMillis = animDuration, easing = easing),
        label = "moonAlpha"
    )
    val moonScale by animateFloatAsState(
        targetValue = if (isDark) 1f else 0.75f,
        animationSpec = tween(durationMillis = animDuration, easing = easing),
        label = "moonScale"
    )

    // Outer touch container (accessible 44dp height touch target without inflating visual pill)
    Box(
        modifier = modifier
            .size(width = 56.dp, height = 44.dp)
            .semantics {
                role = Role.Switch
                contentDescription = targetDescription
            }
            .clip(RoundedCornerShape(22.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle
            ),
        contentAlignment = Alignment.Center
    ) {
        // Visual pill track
        Box(
            modifier = Modifier
                .size(width = 56.dp, height = 30.dp)
                .clip(CircleShape)
                .background(trackBgColor)
                .border(BorderStroke(1.dp, trackBorderColor), CircleShape)
        ) {
            // Sun icon (Left side, visible in Light Mode)
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .align(Alignment.CenterStart)
                    .padding(start = 7.dp)
                    .alpha(sunAlpha)
                    .scale(sunScale),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.LightMode,
                    contentDescription = null,
                    tint = Color(0xFFF59E0B),
                    modifier = Modifier.size(15.dp)
                )
            }

            // Moon icon (Right side, visible in Dark Mode)
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .align(Alignment.CenterEnd)
                    .padding(end = 7.dp)
                    .alpha(moonAlpha)
                    .scale(moonScale),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.DarkMode,
                    contentDescription = null,
                    tint = Color(0xFF94A3B8),
                    modifier = Modifier.size(14.dp)
                )
            }

            // Sliding White Circular Thumb
            Surface(
                shape = CircleShape,
                color = Color.White,
                shadowElevation = 2.dp,
                tonalElevation = 1.dp,
                modifier = Modifier
                    .offset(x = thumbOffset, y = 3.dp)
                    .size(24.dp)
            ) {}
        }
    }
}

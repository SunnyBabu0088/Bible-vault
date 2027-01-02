package com.biblevault.app.core.designsystem.theme

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// ════════════════════════════════════════════════════════════════
// Color Scheme Mappings for all 8 Themes
// ════════════════════════════════════════════════════════════════

// 1. Bible Classic
private val ClassicLightScheme = lightColorScheme(
    primary = ClassicPrimaryLight,
    onPrimary = ClassicOnPrimaryLight,
    primaryContainer = ClassicPrimaryContainerLight,
    onPrimaryContainer = ClassicOnPrimaryContainerLight,
    secondary = ClassicSecondaryLight,
    onSecondary = ClassicOnSecondaryLight,
    secondaryContainer = ClassicSecondaryContainerLight,
    onSecondaryContainer = ClassicOnSecondaryContainerLight,
    tertiary = ClassicTertiaryLight,
    onTertiary = ClassicOnTertiaryLight,
    tertiaryContainer = ClassicTertiaryContainerLight,
    onTertiaryContainer = ClassicOnTertiaryContainerLight,
    background = ClassicBackgroundLight,
    onBackground = ClassicOnBackgroundLight,
    surface = ClassicSurfaceLight,
    onSurface = ClassicOnSurfaceLight,
    surfaceVariant = ClassicSurfaceVariantLight,
    onSurfaceVariant = ClassicOnSurfaceVariantLight
)
private val ClassicDarkScheme = darkColorScheme(
    primary = ClassicPrimaryDark,
    onPrimary = ClassicOnPrimaryDark,
    primaryContainer = ClassicPrimaryContainerDark,
    onPrimaryContainer = ClassicOnPrimaryContainerDark,
    secondary = ClassicSecondaryDark,
    onSecondary = ClassicOnSecondaryDark,
    secondaryContainer = ClassicSecondaryContainerDark,
    onSecondaryContainer = ClassicOnSecondaryContainerDark,
    tertiary = ClassicTertiaryDark,
    onTertiary = ClassicOnTertiaryDark,
    tertiaryContainer = ClassicTertiaryContainerDark,
    onTertiaryContainer = ClassicOnTertiaryContainerDark,
    background = ClassicBackgroundDark,
    onBackground = ClassicOnBackgroundDark,
    surface = ClassicSurfaceDark,
    onSurface = ClassicOnSurfaceDark,
    surfaceVariant = ClassicSurfaceVariantDark,
    onSurfaceVariant = ClassicOnSurfaceVariantDark
)

// 2. Midnight
private val MidnightLightScheme = lightColorScheme(
    primary = MidnightPrimaryLight,
    onPrimary = MidnightOnPrimaryLight,
    primaryContainer = MidnightPrimaryContainerLight,
    onPrimaryContainer = MidnightOnPrimaryContainerLight,
    secondary = MidnightSecondaryLight,
    onSecondary = MidnightOnSecondaryLight,
    secondaryContainer = MidnightSecondaryContainerLight,
    onSecondaryContainer = MidnightOnSecondaryContainerLight,
    tertiary = MidnightTertiaryLight,
    onTertiary = MidnightOnTertiaryLight,
    tertiaryContainer = MidnightTertiaryContainerLight,
    onTertiaryContainer = MidnightOnTertiaryContainerLight,
    background = MidnightBackgroundLight,
    onBackground = MidnightOnBackgroundLight,
    surface = MidnightSurfaceLight,
    onSurface = MidnightOnSurfaceLight,
    surfaceVariant = MidnightSurfaceVariantLight,
    onSurfaceVariant = MidnightOnSurfaceVariantLight
)
private val MidnightDarkScheme = darkColorScheme(
    primary = MidnightPrimaryDark,
    onPrimary = MidnightOnPrimaryDark,
    primaryContainer = MidnightPrimaryContainerDark,
    onPrimaryContainer = MidnightOnPrimaryContainerDark,
    secondary = MidnightSecondaryDark,
    onSecondary = MidnightOnSecondaryDark,
    secondaryContainer = MidnightSecondaryContainerDark,
    onSecondaryContainer = MidnightOnSecondaryContainerDark,
    tertiary = MidnightTertiaryDark,
    onTertiary = MidnightOnTertiaryDark,
    tertiaryContainer = MidnightTertiaryContainerDark,
    onTertiaryContainer = MidnightOnTertiaryContainerDark,
    background = MidnightBackgroundDark,
    onBackground = MidnightOnBackgroundDark,
    surface = MidnightSurfaceDark,
    onSurface = MidnightOnSurfaceDark,
    surfaceVariant = MidnightSurfaceVariantDark,
    onSurfaceVariant = MidnightOnSurfaceVariantDark
)

// 3. Ocean
private val OceanLightScheme = lightColorScheme(
    primary = OceanPrimaryLight,
    onPrimary = OceanOnPrimaryLight,
    primaryContainer = OceanPrimaryContainerLight,
    onPrimaryContainer = OceanOnPrimaryContainerLight,
    secondary = OceanSecondaryLight,
    onSecondary = OceanOnSecondaryLight,
    secondaryContainer = OceanSecondaryContainerLight,
    onSecondaryContainer = OceanOnSecondaryContainerLight,
    tertiary = OceanTertiaryLight,
    onTertiary = OceanOnTertiaryLight,
    tertiaryContainer = OceanTertiaryContainerLight,
    onTertiaryContainer = OceanOnTertiaryContainerLight,
    background = OceanBackgroundLight,
    onBackground = OceanOnBackgroundLight,
    surface = OceanSurfaceLight,
    onSurface = OceanOnSurfaceLight,
    surfaceVariant = OceanSurfaceVariantLight,
    onSurfaceVariant = OceanOnSurfaceVariantLight
)
private val OceanDarkScheme = darkColorScheme(
    primary = OceanPrimaryDark,
    onPrimary = OceanOnPrimaryDark,
    primaryContainer = OceanPrimaryContainerDark,
    onPrimaryContainer = OceanOnPrimaryContainerDark,
    secondary = OceanSecondaryDark,
    onSecondary = OceanOnSecondaryDark,
    secondaryContainer = OceanSecondaryContainerDark,
    onSecondaryContainer = OceanOnSecondaryContainerDark,
    tertiary = OceanTertiaryDark,
    onTertiary = OceanOnTertiaryDark,
    tertiaryContainer = OceanTertiaryContainerDark,
    onTertiaryContainer = OceanOnTertiaryContainerDark,
    background = OceanBackgroundDark,
    onBackground = OceanOnBackgroundDark,
    surface = OceanSurfaceDark,
    onSurface = OceanOnSurfaceDark,
    surfaceVariant = OceanSurfaceVariantDark,
    onSurfaceVariant = OceanOnSurfaceVariantDark
)

// 4. Forest
private val ForestLightScheme = lightColorScheme(
    primary = ForestPrimaryLight,
    onPrimary = ForestOnPrimaryLight,
    primaryContainer = ForestPrimaryContainerLight,
    onPrimaryContainer = ForestOnPrimaryContainerLight,
    secondary = ForestSecondaryLight,
    onSecondary = ForestOnSecondaryLight,
    secondaryContainer = ForestSecondaryContainerLight,
    onSecondaryContainer = ForestOnSecondaryContainerLight,
    tertiary = ForestTertiaryLight,
    onTertiary = ForestOnTertiaryLight,
    tertiaryContainer = ForestTertiaryContainerLight,
    onTertiaryContainer = ForestOnTertiaryContainerLight,
    background = ForestBackgroundLight,
    onBackground = ForestOnBackgroundLight,
    surface = ForestSurfaceLight,
    onSurface = ForestOnSurfaceLight,
    surfaceVariant = ForestSurfaceVariantLight,
    onSurfaceVariant = ForestOnSurfaceVariantLight
)
private val ForestDarkScheme = darkColorScheme(
    primary = ForestPrimaryDark,
    onPrimary = ForestOnPrimaryDark,
    primaryContainer = ForestPrimaryContainerDark,
    onPrimaryContainer = ForestOnPrimaryContainerDark,
    secondary = ForestSecondaryDark,
    onSecondary = ForestOnSecondaryDark,
    secondaryContainer = ForestSecondaryContainerDark,
    onSecondaryContainer = ForestOnSecondaryContainerDark,
    tertiary = ForestTertiaryDark,
    onTertiary = ForestOnTertiaryDark,
    tertiaryContainer = ForestTertiaryContainerDark,
    onTertiaryContainer = ForestOnTertiaryContainerDark,
    background = ForestBackgroundDark,
    onBackground = ForestOnBackgroundDark,
    surface = ForestSurfaceDark,
    onSurface = ForestOnSurfaceDark,
    surfaceVariant = ForestSurfaceVariantDark,
    onSurfaceVariant = ForestOnSurfaceVariantDark
)

// 5. Royal
private val RoyalLightScheme = lightColorScheme(
    primary = RoyalPrimaryLight,
    onPrimary = RoyalOnPrimaryLight,
    primaryContainer = RoyalPrimaryContainerLight,
    onPrimaryContainer = RoyalOnPrimaryContainerLight,
    secondary = RoyalSecondaryLight,
    onSecondary = RoyalOnSecondaryLight,
    secondaryContainer = RoyalSecondaryContainerLight,
    onSecondaryContainer = RoyalOnSecondaryContainerLight,
    tertiary = RoyalTertiaryLight,
    onTertiary = RoyalOnTertiaryLight,
    tertiaryContainer = RoyalTertiaryContainerLight,
    onTertiaryContainer = RoyalOnTertiaryContainerLight,
    background = RoyalBackgroundLight,
    onBackground = RoyalOnBackgroundLight,
    surface = RoyalSurfaceLight,
    onSurface = RoyalOnSurfaceLight,
    surfaceVariant = RoyalSurfaceVariantLight,
    onSurfaceVariant = RoyalOnSurfaceVariantLight
)
private val RoyalDarkScheme = darkColorScheme(
    primary = RoyalPrimaryDark,
    onPrimary = RoyalOnPrimaryDark,
    primaryContainer = RoyalPrimaryContainerDark,
    onPrimaryContainer = RoyalOnPrimaryContainerDark,
    secondary = RoyalSecondaryDark,
    onSecondary = RoyalOnSecondaryDark,
    secondaryContainer = RoyalSecondaryContainerDark,
    onSecondaryContainer = RoyalOnSecondaryContainerDark,
    tertiary = RoyalTertiaryDark,
    onTertiary = RoyalOnTertiaryDark,
    tertiaryContainer = RoyalTertiaryContainerDark,
    onTertiaryContainer = RoyalOnTertiaryContainerDark,
    background = RoyalBackgroundDark,
    onBackground = RoyalOnBackgroundDark,
    surface = RoyalSurfaceDark,
    onSurface = RoyalOnSurfaceDark,
    surfaceVariant = RoyalSurfaceVariantDark,
    onSurfaceVariant = RoyalOnSurfaceVariantDark
)

// 6. Rose
private val RoseLightScheme = lightColorScheme(
    primary = RosePrimaryLight,
    onPrimary = RoseOnPrimaryLight,
    primaryContainer = RosePrimaryContainerLight,
    onPrimaryContainer = RoseOnPrimaryContainerLight,
    secondary = RoseSecondaryLight,
    onSecondary = RoseOnSecondaryLight,
    secondaryContainer = RoseSecondaryContainerLight,
    onSecondaryContainer = RoseOnSecondaryContainerLight,
    tertiary = RoseTertiaryLight,
    onTertiary = RoseOnTertiaryLight,
    tertiaryContainer = RoseTertiaryContainerLight,
    onTertiaryContainer = RoseOnTertiaryContainerLight,
    background = RoseBackgroundLight,
    onBackground = RoseOnBackgroundLight,
    surface = RoseSurfaceLight,
    onSurface = RoseOnSurfaceLight,
    surfaceVariant = RoseSurfaceVariantLight,
    onSurfaceVariant = RoseOnSurfaceVariantLight
)
private val RoseDarkScheme = darkColorScheme(
    primary = RosePrimaryDark,
    onPrimary = RoseOnPrimaryDark,
    primaryContainer = RosePrimaryContainerDark,
    onPrimaryContainer = RoseOnPrimaryContainerDark,
    secondary = RoseSecondaryDark,
    onSecondary = RoseOnSecondaryDark,
    secondaryContainer = RoseSecondaryContainerDark,
    onSecondaryContainer = RoseOnSecondaryContainerDark,
    tertiary = RoseTertiaryDark,
    onTertiary = RoseOnTertiaryDark,
    tertiaryContainer = RoseTertiaryContainerDark,
    onTertiaryContainer = RoseOnTertiaryContainerDark,
    background = RoseBackgroundDark,
    onBackground = RoseOnBackgroundDark,
    surface = RoseSurfaceDark,
    onSurface = RoseOnSurfaceDark,
    surfaceVariant = RoseSurfaceVariantDark,
    onSurfaceVariant = RoseOnSurfaceVariantDark
)

// 7. Sand
private val SandLightScheme = lightColorScheme(
    primary = SandPrimaryLight,
    onPrimary = SandOnPrimaryLight,
    primaryContainer = SandPrimaryContainerLight,
    onPrimaryContainer = SandOnPrimaryContainerLight,
    secondary = SandSecondaryLight,
    onSecondary = SandOnSecondaryLight,
    secondaryContainer = SandSecondaryContainerLight,
    onSecondaryContainer = SandOnSecondaryContainerLight,
    tertiary = SandTertiaryLight,
    onTertiary = SandOnTertiaryLight,
    tertiaryContainer = SandTertiaryContainerLight,
    onTertiaryContainer = SandOnTertiaryContainerLight,
    background = SandBackgroundLight,
    onBackground = SandOnBackgroundLight,
    surface = SandSurfaceLight,
    onSurface = SandOnSurfaceLight,
    surfaceVariant = SandSurfaceVariantLight,
    onSurfaceVariant = SandOnSurfaceVariantLight
)
private val SandDarkScheme = darkColorScheme(
    primary = SandPrimaryDark,
    onPrimary = SandOnPrimaryDark,
    primaryContainer = SandPrimaryContainerDark,
    onPrimaryContainer = SandOnPrimaryContainerDark,
    secondary = SandSecondaryDark,
    onSecondary = SandOnSecondaryDark,
    secondaryContainer = SandSecondaryContainerDark,
    onSecondaryContainer = SandOnSecondaryContainerDark,
    tertiary = SandTertiaryDark,
    onTertiary = SandOnTertiaryDark,
    tertiaryContainer = SandTertiaryContainerDark,
    onTertiaryContainer = SandOnTertiaryContainerDark,
    background = SandBackgroundDark,
    onBackground = SandOnBackgroundDark,
    surface = SandSurfaceDark,
    onSurface = SandOnSurfaceDark,
    surfaceVariant = SandSurfaceVariantDark,
    onSurfaceVariant = SandOnSurfaceVariantDark
)

// 8. Lavender
private val LavenderLightScheme = lightColorScheme(
    primary = LavenderPrimaryLight,
    onPrimary = LavenderOnPrimaryLight,
    primaryContainer = LavenderPrimaryContainerLight,
    onPrimaryContainer = LavenderOnPrimaryContainerLight,
    secondary = LavenderSecondaryLight,
    onSecondary = LavenderOnSecondaryLight,
    secondaryContainer = LavenderSecondaryContainerLight,
    onSecondaryContainer = LavenderOnSecondaryContainerLight,
    tertiary = LavenderTertiaryLight,
    onTertiary = LavenderOnTertiaryLight,
    tertiaryContainer = LavenderTertiaryContainerLight,
    onTertiaryContainer = LavenderOnTertiaryContainerLight,
    background = LavenderBackgroundLight,
    onBackground = LavenderOnBackgroundLight,
    surface = LavenderSurfaceLight,
    onSurface = LavenderOnSurfaceLight,
    surfaceVariant = LavenderSurfaceVariantLight,
    onSurfaceVariant = LavenderOnSurfaceVariantLight
)
private val LavenderDarkScheme = darkColorScheme(
    primary = LavenderPrimaryDark,
    onPrimary = LavenderOnPrimaryDark,
    primaryContainer = LavenderPrimaryContainerDark,
    onPrimaryContainer = LavenderOnPrimaryContainerDark,
    secondary = LavenderSecondaryDark,
    onSecondary = LavenderOnSecondaryDark,
    secondaryContainer = LavenderSecondaryContainerDark,
    onSecondaryContainer = LavenderOnSecondaryContainerDark,
    tertiary = LavenderTertiaryDark,
    onTertiary = LavenderOnTertiaryDark,
    tertiaryContainer = LavenderTertiaryContainerDark,
    onTertiaryContainer = LavenderOnTertiaryContainerDark,
    background = LavenderBackgroundDark,
    onBackground = LavenderOnBackgroundDark,
    surface = LavenderSurfaceDark,
    onSurface = LavenderOnSurfaceDark,
    surfaceVariant = LavenderSurfaceVariantDark,
    onSurfaceVariant = LavenderOnSurfaceVariantDark
)

fun getColorSchemeForTheme(theme: ColorTheme, isDark: Boolean): ColorScheme {
    return when (theme) {
        ColorTheme.BIBLE_CLASSIC -> if (isDark) ClassicDarkScheme else ClassicLightScheme
        ColorTheme.MIDNIGHT -> if (isDark) MidnightDarkScheme else MidnightLightScheme
        ColorTheme.OCEAN -> if (isDark) OceanDarkScheme else OceanLightScheme
        ColorTheme.FOREST -> if (isDark) ForestDarkScheme else ForestLightScheme
        ColorTheme.ROYAL -> if (isDark) RoyalDarkScheme else RoyalLightScheme
        ColorTheme.ROSE -> if (isDark) RoseDarkScheme else RoseLightScheme
        ColorTheme.SAND -> if (isDark) SandDarkScheme else SandLightScheme
        ColorTheme.LAVENDER -> if (isDark) LavenderDarkScheme else LavenderLightScheme
    }
}

object BibleVaultThemeTokens {
    val highlightYellow: Color
        @Composable
        @ReadOnlyComposable
        get() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VerseHighlightYellowDark else VerseHighlightYellowLight

    val highlightIconGold: Color
        @Composable
        @ReadOnlyComposable
        get() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) HighlightGoldDark else HighlightGoldLight

    val highlightPulse: Color
        @Composable
        @ReadOnlyComposable
        get() = VerseHighlightPulse

    val selectedTint: Color
        @Composable
        @ReadOnlyComposable
        get() = VerseSelectedTint
}

@Composable
fun BibleVaultTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    colorTheme: ColorTheme = ColorTheme.BIBLE_CLASSIC,
    content: @Composable () -> Unit
) {
    val isSystemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val targetScheme = getColorSchemeForTheme(colorTheme, isDark)

    // Smooth transition animations for theme changes (approx 350ms)
    val animDuration = 350
    val animEasing = androidx.compose.animation.core.FastOutSlowInEasing
    val animatedPrimary by animateColorAsState(targetScheme.primary, tween(animDuration, easing = animEasing), label = "primary")
    val animatedOnPrimary by animateColorAsState(targetScheme.onPrimary, tween(animDuration, easing = animEasing), label = "onPrimary")
    val animatedPrimaryContainer by animateColorAsState(targetScheme.primaryContainer, tween(animDuration, easing = animEasing), label = "primaryContainer")
    val animatedOnPrimaryContainer by animateColorAsState(targetScheme.onPrimaryContainer, tween(animDuration, easing = animEasing), label = "onPrimaryContainer")
    val animatedBackground by animateColorAsState(targetScheme.background, tween(animDuration, easing = animEasing), label = "bg")
    val animatedOnBackground by animateColorAsState(targetScheme.onBackground, tween(animDuration, easing = animEasing), label = "onBg")
    val animatedSurface by animateColorAsState(targetScheme.surface, tween(animDuration, easing = animEasing), label = "surface")
    val animatedOnSurface by animateColorAsState(targetScheme.onSurface, tween(animDuration, easing = animEasing), label = "onSurface")
    val animatedSurfaceVariant by animateColorAsState(targetScheme.surfaceVariant, tween(animDuration, easing = animEasing), label = "surfaceVariant")
    val animatedOnSurfaceVariant by animateColorAsState(targetScheme.onSurfaceVariant, tween(animDuration, easing = animEasing), label = "onSurfaceVariant")
    val animatedSecondary by animateColorAsState(targetScheme.secondary, tween(animDuration, easing = animEasing), label = "secondary")
    val animatedOnSecondary by animateColorAsState(targetScheme.onSecondary, tween(animDuration, easing = animEasing), label = "onSecondary")
    val animatedTertiary by animateColorAsState(targetScheme.tertiary, tween(animDuration, easing = animEasing), label = "tertiary")
    val animatedOnTertiary by animateColorAsState(targetScheme.onTertiary, tween(animDuration, easing = animEasing), label = "onTertiary")

    val colorScheme = targetScheme.copy(
        primary = animatedPrimary,
        onPrimary = animatedOnPrimary,
        primaryContainer = animatedPrimaryContainer,
        onPrimaryContainer = animatedOnPrimaryContainer,
        background = animatedBackground,
        onBackground = animatedOnBackground,
        surface = animatedSurface,
        onSurface = animatedOnSurface,
        surfaceVariant = animatedSurfaceVariant,
        onSurfaceVariant = animatedOnSurfaceVariant,
        secondary = animatedSecondary,
        onSecondary = animatedOnSecondary,
        tertiary = animatedTertiary,
        onTertiary = animatedOnTertiary
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                window.statusBarColor = Color.Transparent.toArgb()
                window.navigationBarColor = Color.Transparent.toArgb()
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = true
            }
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !isDark
            insetsController.isAppearanceLightNavigationBars = !isDark
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}

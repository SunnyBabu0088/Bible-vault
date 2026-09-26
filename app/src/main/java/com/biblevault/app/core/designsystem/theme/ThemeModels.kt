package com.biblevault.app.core.designsystem.theme

enum class ThemeMode(val title: String) {
    SYSTEM("System Default"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class ColorTheme(val id: String, val displayName: String) {
    BIBLE_CLASSIC("bible_classic", "Bible Classic"),
    MIDNIGHT("midnight", "Midnight"),
    OCEAN("ocean", "Ocean"),
    FOREST("forest", "Forest"),
    ROYAL("royal", "Royal"),
    ROSE("rose", "Rose"),
    SAND("sand", "Sand"),
    LAVENDER("lavender", "Lavender")
}

data class ThemeManager(
    val isDark: Boolean,
    val themeMode: ThemeMode,
    val toggleTheme: () -> Unit,
    val setMode: (ThemeMode) -> Unit
)

val LocalThemeManager = androidx.compose.runtime.staticCompositionLocalOf<ThemeManager> {
    ThemeManager(
        isDark = false,
        themeMode = ThemeMode.SYSTEM,
        toggleTheme = {},
        setMode = {}
    )
}


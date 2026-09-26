package com.biblevault.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import dagger.hilt.android.AndroidEntryPoint
import com.biblevault.app.core.designsystem.theme.BibleVaultTheme
import com.biblevault.app.core.designsystem.theme.LocalThemeManager
import com.biblevault.app.core.designsystem.theme.ThemeManager
import com.biblevault.app.core.designsystem.theme.ThemeMode
import com.biblevault.app.core.designsystem.theme.ThemeViewModel
import com.biblevault.app.core.navigation.BibleVaultApp

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val themeViewModel: ThemeViewModel = hiltViewModel()
            val themeMode by themeViewModel.themeMode.collectAsState()
            val colorTheme by themeViewModel.colorTheme.collectAsState()

            val isSystemDark = isSystemInDarkTheme()
            val isDark = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            val themeManager = remember(isDark, themeMode) {
                ThemeManager(
                    isDark = isDark,
                    themeMode = themeMode,
                    toggleTheme = { themeViewModel.toggleDarkLight(isDark) },
                    setMode = { mode -> themeViewModel.setThemeMode(mode) }
                )
            }

            CompositionLocalProvider(LocalThemeManager provides themeManager) {
                BibleVaultTheme(
                    themeMode = themeMode,
                    colorTheme = colorTheme
                ) {
                    BibleVaultApp()
                }
            }
        }
    }
}

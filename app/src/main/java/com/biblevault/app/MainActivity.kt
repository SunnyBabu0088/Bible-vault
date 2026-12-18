package com.biblevault.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.core.ads.ConsentManager
import com.biblevault.app.core.billing.BillingManager
import com.biblevault.app.core.designsystem.theme.BibleVaultTheme
import com.biblevault.app.core.designsystem.theme.LocalThemeManager
import com.biblevault.app.core.designsystem.theme.ThemeManager
import com.biblevault.app.core.designsystem.theme.ThemeMode
import com.biblevault.app.core.designsystem.theme.ThemeViewModel
import com.biblevault.app.core.navigation.BibleVaultApp

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var billingManager: BillingManager

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Seamless handoff from Android 12+ system splash to custom Compose splash
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashScreenView ->
                splashScreenView.remove()
            }
        }

        // Initialize Google Mobile Ads and privacy consent
        ConsentManager.requestConsent(this) {
            AdManager.initialize(this)
        }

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

    override fun onResume() {
        super.onResume()
        // Google Play Billing: Refresh subscription entitlement whenever app is resumed
        billingManager.queryPurchases()
    }
}

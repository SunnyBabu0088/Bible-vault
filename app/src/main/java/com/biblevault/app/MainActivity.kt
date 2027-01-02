package com.biblevault.app

import android.os.Bundle
import com.biblevault.app.core.privacy.AgeBand
import com.biblevault.app.core.privacy.AgeBandCalculator
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

        // Apply conservative privacy/ad defaults until age band & consent are resolved
        com.biblevault.app.core.ads.AdManager.applyAgePolicy(
            this,
            com.biblevault.app.core.privacy.AgePolicyState.currentPolicy
        )
        com.biblevault.app.core.privacy.AnalyticsConsentHelper.applyPolicy(
            this,
            com.biblevault.app.core.privacy.AgePolicyState.currentPolicy
        )
        runCatching {
            if (com.google.firebase.FirebaseApp.getApps(this).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().addAuthStateListener(adAccountListener)
            }
        }

        setContent {
            val themeViewModel: ThemeViewModel = hiltViewModel()
            val agePolicyViewModel: com.biblevault.app.feature.privacy.AgePolicyViewModel = hiltViewModel()
            val themeMode by themeViewModel.themeMode.collectAsState()
            val colorTheme by themeViewModel.colorTheme.collectAsState()
            val ageBand by agePolicyViewModel.ageBand.collectAsState()
            val ready by agePolicyViewModel.entryReady.collectAsState()
            val declared by agePolicyViewModel.declaredBand.collectAsState()
            val verified by agePolicyViewModel.verifiedBand.collectAsState()

            val freeUid by AdManager.freeAccount.collectAsState()
            val status by agePolicyViewModel.verificationStatus.collectAsState()
            val adAgeEligible by com.biblevault.app.core.privacy.AgePolicyState.adAgeEligible.collectAsState()
            androidx.compose.runtime.LaunchedEffect(ready, ageBand, status, freeUid, adAgeEligible) {
                if (ready && freeUid != null && adAgeEligible) {
                    agePolicyViewModel.maybeRequestConsentForCurrentBand(this@MainActivity)
                } else {
                    ConsentManager.resetSession()
                    AdManager.invalidateAdCache()
                }
            }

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
                    val adult = AgeBand.ADULT_18_PLUS
                    val unknown = AgeBand.UNKNOWN
                    when {
                        !ready -> androidx.compose.material3.LinearProgressIndicator()
                        (verified != null && verified != adult) ||
                            (declared != unknown && declared != adult) -> {
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { finish() },
                                title = { androidx.compose.material3.Text("BibleNovaAI is for adults only") },
                                text = { androidx.compose.material3.Text("You must be 18 or older. If your age record is incorrect, contact support for a correction.") },
                                confirmButton = {
                                    androidx.compose.material3.TextButton(onClick = { finish() }) {
                                        androidx.compose.material3.Text("Exit")
                                    }
                                },
                                dismissButton = {
                                    androidx.compose.material3.TextButton(onClick = {
                                        startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO,
                                            android.net.Uri.parse("mailto:support@biblenovaai.website"))
                                            .let { android.content.Intent.createChooser(it, "Request age correction") })
                                    }) { androidx.compose.material3.Text("Contact support") }
                                }
                            )
                        }
                        declared == adult || verified == adult -> BibleVaultApp()
                        else -> {
                            var dob by remember { mutableStateOf("") }
                            var error by remember { mutableStateOf<String?>(null) }
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { finish() },
                                title = { androidx.compose.material3.Text("Enter your date of birth") },
                                text = {
                                    androidx.compose.foundation.layout.Column {
                                        androidx.compose.material3.Text("Only your age group is saved. Your birth date stays on this device.")
                                        androidx.compose.material3.OutlinedTextField(
                                            value = dob,
                                            onValueChange = {
                                                dob = AgeBandCalculator.formatInput(it)
                                                error = null
                                            },
                                            singleLine = true,
                                            label = { androidx.compose.material3.Text("DD/MM/YYYY") },
                                            isError = error != null
                                        )
                                        error?.let { androidx.compose.material3.Text(it) }
                                    }
                                },
                                confirmButton = {
                                    androidx.compose.material3.TextButton(onClick = {
                                        when (val parsed = AgeBandCalculator.parseAndClassify(dob)) {
                                            is AgeBandCalculator.DobParseResult.Valid -> {
                                                dob = ""
                                                agePolicyViewModel.selectAgeBand(parsed.ageBand, this@MainActivity)
                                            }
                                            is AgeBandCalculator.DobParseResult.Invalid -> error = parsed.message
                                        }
                                    }) { androidx.compose.material3.Text("Continue") }
                                },
                                dismissButton = {
                                    androidx.compose.material3.TextButton(onClick = { finish() }) {
                                        androidx.compose.material3.Text("Exit")
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    private val adAccountListener = com.google.firebase.auth.FirebaseAuth.AuthStateListener {
        if (AdManager.freeAccount.value != it.currentUser?.uid || it.currentUser == null) {
            AdManager.closeAdGate()
            if (it.currentUser != null) billingManager.queryPurchases()
        }
    }

    override fun onDestroy() {
        runCatching {
            if (com.google.firebase.FirebaseApp.getApps(this).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().removeAuthStateListener(adAccountListener)
            }
        }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // Google Play Billing: Refresh subscription entitlement whenever app is resumed
        billingManager.queryPurchases()
    }
}

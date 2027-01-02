package com.biblevault.app.debug

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.biblevault.app.BuildConfig
import com.biblevault.app.core.privacy.AgeBand
import com.biblevault.app.core.privacy.AgePolicyState
import com.biblevault.app.core.privacy.AgeVerificationStatus
import com.biblevault.app.core.privacy.ServerAgePolicy
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * DEBUG-ONLY isolated age-verification scenario switcher.
 *
 * Strictly placed under `src/debug/` — the `src/release/` counterpart is a pure no-op
 * so NO test overrides or simulated states are compiled into release APK/AAB builds.
 * Never modifies production Firebase, Render, or stored preferences.
 */
enum class DebugAgeScenario(val label: String) {
    VERIFIED_ADULT_FREE("Verified Free"),
    VERIFIED_ADULT_PRO("Verified Pro"),
    PENDING_REVIEW("Pending"),
    UNDER_18("Under 18"),
    REJECTED("Rejected"),
    REVOKED("Revoked"),
    PROVIDER_UNAVAILABLE("Provider Down")
}

object DebugAgeVerificationFixtures {

    @Volatile
    private var activeScenario: DebugAgeScenario? = null

    private fun isLocalLoopbackStaging(): Boolean {
        val base = BuildConfig.BASE_URL.trim().lowercase()
        return base.startsWith("http://127.0.0.1") || base.startsWith("http://localhost")
    }

    fun applyScenario(scenario: DebugAgeScenario): String {
        if (!isLocalLoopbackStaging()) {
            return "Debug scenario overrides are disabled while connected to production HTTPS backend."
        }
        activeScenario = scenario
        syncScenarioToLocalStaging(scenario)
        return when (scenario) {
            DebugAgeScenario.VERIFIED_ADULT_FREE -> {
                AgePolicyState.setBackendSyncIssue(null)
                AgePolicyState.updateFromServer(
                    ServerAgePolicy(
                        declaredAgeBand = AgeBand.ADULT_18_PLUS,
                        verifiedAgeBand = AgeBand.ADULT_18_PLUS,
                        effectiveEligibilityBand = AgeBand.ADULT_18_PLUS,
                        verificationStatus = AgeVerificationStatus.VERIFIED,
                        verificationSource = "DEBUG_FIXTURE",
                        isAgeVerified = true,
                        requiresAgeVerification = false,
                        aiAgeEligible = true,
                        adAgeEligible = true
                    )
                )
                "[SIMULATED] Verified adult Free (2 Live AI, 5 Bible Answers, 3 Stories; rewarded test ads)."
            }
            DebugAgeScenario.VERIFIED_ADULT_PRO -> {
                AgePolicyState.setBackendSyncIssue(null)
                AgePolicyState.updateFromServer(
                    ServerAgePolicy(
                        declaredAgeBand = AgeBand.ADULT_18_PLUS,
                        verifiedAgeBand = AgeBand.ADULT_18_PLUS,
                        effectiveEligibilityBand = AgeBand.ADULT_18_PLUS,
                        verificationStatus = AgeVerificationStatus.VERIFIED,
                        verificationSource = "DEBUG_FIXTURE",
                        isAgeVerified = true,
                        requiresAgeVerification = false,
                        aiAgeEligible = true,
                        adAgeEligible = false
                    )
                )
                "[SIMULATED] Verified adult Pro (30 Live AI, unlimited prepared content, zero ads)."
            }
            DebugAgeScenario.PENDING_REVIEW -> {
                AgePolicyState.setBackendSyncIssue(null)
                AgePolicyState.updateFromServer(
                    ServerAgePolicy(
                        declaredAgeBand = AgeBand.ADULT_18_PLUS,
                        verifiedAgeBand = null,
                        effectiveEligibilityBand = AgeBand.UNKNOWN,
                        verificationStatus = AgeVerificationStatus.PENDING_REVIEW,
                        verificationSource = "NONE",
                        isAgeVerified = false
                    )
                )
                "[SIMULATED] Pending review (eligible for independent AgeKey without duplicate manual request)."
            }
            DebugAgeScenario.UNDER_18 -> {
                AgePolicyState.setBackendSyncIssue(null)
                AgePolicyState.updateFromServer(
                    ServerAgePolicy(
                        declaredAgeBand = AgeBand.AGE_13_15,
                        verifiedAgeBand = null,
                        effectiveEligibilityBand = AgeBand.AGE_13_15,
                        verificationStatus = AgeVerificationStatus.UNVERIFIED,
                        verificationSource = "NONE",
                        isAgeVerified = false
                    )
                )
                "[SIMULATED] Under 18 (Live AI, ads, and subscriptions blocked; offline Bible available)."
            }
            DebugAgeScenario.REJECTED -> {
                AgePolicyState.setBackendSyncIssue(null)
                AgePolicyState.updateFromServer(
                    ServerAgePolicy(
                        declaredAgeBand = AgeBand.ADULT_18_PLUS,
                        verifiedAgeBand = null,
                        effectiveEligibilityBand = AgeBand.UNKNOWN,
                        verificationStatus = AgeVerificationStatus.REJECTED,
                        verificationSource = "NONE",
                        isAgeVerified = false
                    )
                )
                "[SIMULATED] Rejected (new manual review request allowed; AgeKey blocked)."
            }
            DebugAgeScenario.REVOKED -> {
                AgePolicyState.setBackendSyncIssue(null)
                AgePolicyState.updateFromServer(
                    ServerAgePolicy(
                        declaredAgeBand = AgeBand.ADULT_18_PLUS,
                        verifiedAgeBand = null,
                        effectiveEligibilityBand = AgeBand.UNKNOWN,
                        verificationStatus = AgeVerificationStatus.REVOKED,
                        verificationSource = "NONE",
                        isAgeVerified = false
                    )
                )
                "[SIMULATED] Revoked (requires administrator review; AI and ads disabled)."
            }
            DebugAgeScenario.PROVIDER_UNAVAILABLE -> {
                AgePolicyState.updateFromServer(
                    ServerAgePolicy(
                        declaredAgeBand = AgeBand.UNKNOWN,
                        verifiedAgeBand = null,
                        effectiveEligibilityBand = AgeBand.UNKNOWN,
                        verificationStatus = AgeVerificationStatus.UNVERIFIED,
                        verificationSource = "NONE",
                        isAgeVerified = false
                    )
                )
                AgePolicyState.setBackendSyncIssue(
                    "[SIMULATED] Age verification provider/database temporarily unavailable. No ad or quota required."
                )
                "[SIMULATED] Provider unavailable (503 fail-closed)."
            }
        }
    }

    private fun syncScenarioToLocalStaging(scenario: DebugAgeScenario) {
        val base = BuildConfig.BASE_URL
        if (!base.startsWith("http://127.0.0.1") && !base.startsWith("http://localhost")) return
        val backendKey = when (scenario) {
            DebugAgeScenario.VERIFIED_ADULT_FREE -> "verified_free"
            DebugAgeScenario.VERIFIED_ADULT_PRO -> "verified_pro"
            DebugAgeScenario.PENDING_REVIEW -> "pending_review"
            DebugAgeScenario.UNDER_18 -> "under_18"
            DebugAgeScenario.REJECTED -> "rejected"
            DebugAgeScenario.REVOKED -> "revoked"
            DebugAgeScenario.PROVIDER_UNAVAILABLE -> "provider_unavailable"
        }
        thread(isDaemon = true) {
            runCatching {
                val conn = (URL("${base.trimEnd('/')}/__staging/scenario").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 2500
                    readTimeout = 2500
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { out ->
                    out.write("""{"uid":"staging-device-user","scenario":"$backendKey"}""".toByteArray(Charsets.UTF_8))
                }
                conn.responseCode
                conn.disconnect()
            }
        }
    }

    fun clear() {
        activeScenario = null
    }
}

/**
 * DEBUG-ONLY mock SSV completion invoked strictly AFTER Google test rewarded ad completion
 * and strictly when `BuildConfig.BASE_URL` targets isolated loopback staging (`127.0.0.1` / `localhost`).
 * Production builds compile against the empty no-op in `src/release/` and production backend routes
 * contain zero mock verification endpoints.
 */
object DebugStagingMockSsv {
    fun completeRewardIfLocalStaging(
        userId: String,
        rewardNonce: String,
        onDone: () -> Unit
    ) {
        val base = BuildConfig.BASE_URL
        if (!base.startsWith("http://127.0.0.1") && !base.startsWith("http://localhost")) {
            onDone()
            return
        }
        val mainHandler = Handler(Looper.getMainLooper())
        thread(isDaemon = true) {
            runCatching {
                val conn = (URL("${base.trimEnd('/')}/__staging/complete-mock-ssv").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 3000
                    readTimeout = 3000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("x-staging-uid", userId.ifBlank { "staging-device-user" })
                }
                conn.outputStream.use { out ->
                    out.write("""{"rewardNonce":"$rewardNonce"}""".toByteArray(Charsets.UTF_8))
                }
                conn.responseCode
                conn.disconnect()
            }
            mainHandler.post { onDone() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DebugAgeScenarioControls(
    onStatusChanged: (String) -> Unit
) {
    val isLocalStaging = remember {
        val base = BuildConfig.BASE_URL.trim().lowercase()
        base.startsWith("http://127.0.0.1") || base.startsWith("http://localhost")
    }
    if (!isLocalStaging) return

    var selected by remember { mutableStateOf<DebugAgeScenario?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Text(
            text = "Debug Test Scenarios (local only — excluded from release)",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            DebugAgeScenario.entries.forEach { scenario ->
                FilterChip(
                    selected = selected == scenario,
                    onClick = {
                        selected = scenario
                        onStatusChanged(DebugAgeVerificationFixtures.applyScenario(scenario))
                    },
                    label = {
                        Text(
                            text = scenario.label,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
            }
        }
    }
}

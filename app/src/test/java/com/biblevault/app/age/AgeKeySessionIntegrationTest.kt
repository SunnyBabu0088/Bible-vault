package com.biblevault.app.age

import com.biblevault.app.BuildConfig
import com.biblevault.app.core.privacy.AgeBand
import com.biblevault.app.core.privacy.AgePolicyState
import com.biblevault.app.core.privacy.AgeVerificationStatus
import com.biblevault.app.core.privacy.ServerAgePolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Isolated unit & security-contract tests for local AgeKey OIDC integration.
 * Covers disabled default, account switching, incorrect state, cancellation,
 * malformed callback, reset, expired challenge, pending user, success,
 * false threshold, and revoked state. Zero network or production writes.
 */
class AgeKeySessionIntegrationTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("..", relativePath))
        return candidates.firstOrNull { it.exists() } ?: File(relativePath)
    }

    @After
    fun tearDown() {
        AgePolicyState.resetToUnknown()
    }

    @Test
    fun `agekey callback url defaults to disabled empty string until host is registered`() {
        assertEquals("", BuildConfig.AGEKEY_CALLBACK_URL)
        assertTrue(BuildConfig.AGEKEY_CALLBACK_URL.isBlank())
    }

    @Test
    fun `session rejects disabled empty callback, blank uid, and short state or nonce`() {
        val disabledSession = AgeKeySession("")
        val valid43 = "A".repeat(43)
        assertNull(disabledSession.begin("uid-1", "https://api.agekey.org/v1/oidc/use", valid43, valid43))

        val session = AgeKeySession("https://verify.example.org/agekey/callback")
        assertNull(session.begin("", "https://api.agekey.org/v1/oidc/use", valid43, valid43))
        assertNull(session.begin("uid-1", "https://api.agekey.org/v1/oidc/use", "short", valid43))
        assertNull(session.begin("uid-1", "https://api.agekey.org/v1/oidc/use", valid43, "short"))
        session.clear()
    }

    private fun stripComments(src: String): String {
        return src
            .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            .replace(Regex("//.*"), "")
    }

    @Test
    fun `agekey helper, callback activity, manifest, and viewmodel enforce all security invariants`() {
        val sessionSrc = stripComments(resolveProjectFile("app/src/main/java/com/biblevault/app/age/AgeKeySession.kt").readText())
        assertTrue(sessionSrc.contains("https://api.agekey.org") || sessionSrc.contains("api.agekey.org"))
        assertTrue(sessionSrc.contains("/v1/oidc/use"))
        assertTrue(sessionSrc.contains("response_mode") && sessionSrc.contains("fragment"))
        assertTrue(sessionSrc.contains("300000L")) // 5-minute expiry check
        assertTrue(sessionSrc.contains("uid != p.uid")) // Account-switch protection
        assertTrue(sessionSrc.contains("\"error\" in fields.queryParameterNames")) // Cancellation / error handling
        assertTrue(sessionSrc.contains("clear()")) // Single-use & reset cleanup
        assertFalse(sessionSrc.contains("Log."))

        val callbackSrc = stripComments(resolveProjectFile("app/src/main/java/com/biblevault/app/age/AgeKeyCallbackActivity.kt").readText())
        assertTrue(callbackSrc.contains("incoming?.data = null"))
        assertTrue(callbackSrc.contains("incoming?.clipData = null"))
        assertTrue(callbackSrc.contains("finishAndRemoveTask()"))
        assertFalse(callbackSrc.contains("WebView"))
        assertFalse(callbackSrc.contains("ClipboardManager"))
        assertFalse(callbackSrc.contains("Log."))

        val manifestSrc = resolveProjectFile("app/src/main/AndroidManifest.xml").readText()
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        val callbackXml = manifestSrc.substringAfter(".age.AgeKeyCallbackActivity", "").substringBefore("</activity>")
        assertTrue(callbackXml.contains("<intent-filter android:autoVerify="))
        assertTrue(callbackXml.contains("android.intent.category.BROWSABLE"))
        assertTrue(callbackXml.contains("android.intent.action.VIEW"))
        assertTrue(callbackXml.contains("/agekey/callback"))
        assertTrue(manifestSrc.contains("AgeKeyCallbackActivity"))
        assertTrue(manifestSrc.contains("android:noHistory=\"true\""))
        assertTrue(manifestSrc.contains("android:excludeFromRecents=\"true\""))
        assertTrue(manifestSrc.contains("android:scheme=\"https\""))
        assertTrue(manifestSrc.contains("android:path=\"/agekey/callback\""))
        assertTrue(manifestSrc.contains("android:exported=\"\${ageKeyCallbackExported}\""))

        val vmSrc = stripComments(resolveProjectFile("app/src/main/java/com/biblevault/app/feature/privacy/AgePolicyViewModel.kt").readText())
        assertTrue(vmSrc.contains("CustomTabsIntent"))
        assertTrue(vmSrc.contains("createAgeKeyChallenge()"))
        assertTrue(vmSrc.contains("verifyAgeKeyAssertion(payload)"))
        assertTrue(vmSrc.contains("ageKeySession.clear()"))
        assertTrue(vmSrc.contains("override fun onCleared()"))
        assertTrue(vmSrc.contains("fetchAgeVerificationProviders()"))
        assertTrue(vmSrc.contains("fetchDailyQuota("))
        assertFalse(vmSrc.contains("WebView"))
        assertFalse(vmSrc.contains("Log."))

        val settingsSrc = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/settings/SettingsScreen.kt").readText()
        assertTrue(settingsSrc.contains("if (ageKeyAvailable)"))
        assertTrue(settingsSrc.contains("startAgeKeyVerification"))
        assertTrue(settingsSrc.contains("Refresh Status"))
    }

    @Test
    fun `server verification outcomes keep ads and analytics off for AgeKey and block negative threshold and revoked`() {
        // Success (verified 18+ via AGEKEY_OIDC, NO automatic ads/analytics/personalization)
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = AgeBand.ADULT_18_PLUS,
                effectiveEligibilityBand = AgeBand.ADULT_18_PLUS,
                verificationStatus = AgeVerificationStatus.VERIFIED,
                verificationSource = "AGEKEY_OIDC",
                isAgeVerified = true,
                requiresAgeVerification = false,
                aiAgeEligible = true,
                adAgeEligible = false,
                analyticsAgeEligible = false,
                personalizationAllowed = false
            )
        )
        assertTrue(AgePolicyState.currentPolicy.allowAiAccess)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)
        assertFalse(AgePolicyState.currentPolicy.allowAnalyticsCollection)
        assertFalse(AgePolicyState.currentPolicy.allowPersonalizedAds)

        // False threshold (rejected) leaves all restrictions active
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.UNKNOWN,
                verifiedAgeBand = null,
                effectiveEligibilityBand = AgeBand.UNKNOWN,
                verificationStatus = AgeVerificationStatus.REJECTED,
                verificationSource = "NONE",
                isAgeVerified = false,
                aiAgeEligible = false,
                adAgeEligible = false
            )
        )
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)

        // Pending user remains restricted and reports pending review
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
        assertEquals(AgeVerificationStatus.PENDING_REVIEW, AgePolicyState.verificationStatus.value)
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)

        // Release stub MUST remain a strict no-op (zero debug overrides or simulated states)
        val releaseStub = resolveProjectFile("app/src/release/java/com/biblevault/app/debug/DebugAgeVerificationFixtures.kt").readText()
        assertFalse(releaseStub.contains("updateFromServer"))
        assertFalse(releaseStub.contains("DEBUG_FIXTURE"))
        assertFalse(releaseStub.contains("VERIFIED_ADULT"))
        assertFalse(releaseStub.contains("complete-mock-ssv"))
        assertFalse(releaseStub.contains("__staging"))
        assertFalse(releaseStub.contains("127.0.0.1"))

        // Pending-review users must be eligible for independent AgeKey completion without duplicate request
        val vmFile = resolveProjectFile("app/src/main/java/com/biblevault/app/feature/privacy/AgePolicyViewModel.kt").readText()
        assertTrue(vmFile.contains("AgeVerificationStatus.PENDING_REVIEW"))

        // Revoked account immediately drops eligibility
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
        assertEquals(AgeVerificationStatus.REVOKED, AgePolicyState.verificationStatus.value)
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)

        // Account switch / logout reset clears everything cleanly
        AgePolicyState.resetToUnknown()
        assertEquals(AgeBand.UNKNOWN, AgePolicyState.currentBand)
        assertEquals(AgeVerificationStatus.UNVERIFIED, AgePolicyState.verificationStatus.value)
    }
}

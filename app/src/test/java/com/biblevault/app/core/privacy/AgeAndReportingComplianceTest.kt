package com.biblevault.app.core.privacy

import com.biblevault.app.core.ads.AdManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AgeAndReportingComplianceTest {

    @Before
    fun setUp() {
        AdManager.resetForTesting()
        AgePolicyState.resetToUnknown()
    }

    @Test
    fun agePolicy_appliesConservativeRestrictionsForAllNonVerifiedAdultBands() {
        // UNKNOWN
        val unknown = AgePolicy.resolve(AgeBand.UNKNOWN)
        assertTrue(unknown.requiresUnderAgeOfConsentTag)
        assertFalse(unknown.allowAdsAtAll)
        assertFalse(unknown.allowAiAccess)
        assertFalse(unknown.allowSubscriptionPurchases)
        assertFalse(unknown.allowAnalyticsCollection)

        // UNDER_13
        val under13 = AgePolicy.resolve(AgeBand.UNDER_13)
        assertTrue(under13.requiresChildDirectedTag)
        assertFalse(under13.allowAdsAtAll)
        assertFalse(under13.allowAiAccess)
        assertFalse(under13.allowSubscriptionPurchases)
        assertEquals(AdContentRatingPolicy.G, under13.maxAdContentRating)

        // AGE_13_15 & AGE_16_17
        for (teen in listOf(AgeBand.AGE_13_15, AgeBand.AGE_16_17)) {
            val policy = AgePolicy.resolve(teen)
            assertTrue(policy.requiresUnderAgeOfConsentTag)
            assertFalse(policy.allowAdsAtAll)
            assertFalse(policy.allowAiAccess)
            assertFalse(policy.allowSubscriptionPurchases)
            assertFalse(policy.allowAnalyticsCollection)
        }

        // Unverified self-declared ADULT_18_PLUS stays restricted (UNKNOWN)
        val unverifiedAdult = AgePolicy.resolve(AgeBand.ADULT_18_PLUS)
        assertEquals(AgeBand.UNKNOWN, unverifiedAdult.ageBand)
        assertFalse(unverifiedAdult.allowAiAccess)
        assertFalse(unverifiedAdult.allowAdsAtAll)
        assertFalse(unverifiedAdult.allowSubscriptionPurchases)

        // Independently verified ADULT_18_PLUS WITHOUT ad consent: AI allowed, ads/analytics OFF
        val aiOnlyAdult = AgePolicy.resolve(
            declaredBand = AgeBand.ADULT_18_PLUS,
            verifiedBand = AgeBand.ADULT_18_PLUS,
            verificationStatus = AgeVerificationStatus.VERIFIED,
            verificationSource = "ADMIN_MANUAL_REVIEW",
            adAgeEligible = false,
            analyticsAgeEligible = false
        )
        assertTrue(aiOnlyAdult.allowAiAccess)
        assertTrue(aiOnlyAdult.allowSubscriptionPurchases)
        assertFalse(aiOnlyAdult.allowAdsAtAll)
        assertFalse(aiOnlyAdult.allowAnalyticsCollection)

        // PLAY_AGE_SIGNALS MUST NEVER enable ads, analytics, or personalization
        val playSignalAdult = AgePolicy.resolve(
            declaredBand = AgeBand.ADULT_18_PLUS,
            verifiedBand = AgeBand.ADULT_18_PLUS,
            verificationStatus = AgeVerificationStatus.VERIFIED,
            verificationSource = "PLAY_AGE_SIGNALS",
            adAgeEligible = true,
            analyticsAgeEligible = true,
            personalizationAllowed = true
        )
        assertTrue(playSignalAdult.allowAiAccess)
        assertFalse(playSignalAdult.allowAdsAtAll)
        assertFalse(playSignalAdult.allowPersonalizedAds)
        assertFalse(playSignalAdult.allowAnalyticsCollection)
        assertFalse(playSignalAdult.allowAnalyticsAdSignals)
        assertTrue(playSignalAdult.requiresUnderAgeOfConsentTag)

        // Independently verified adult WITH separate ad/analytics consent unlocks both
        val fullAdult = AgePolicy.resolve(
            declaredBand = AgeBand.ADULT_18_PLUS,
            verifiedBand = AgeBand.ADULT_18_PLUS,
            verificationStatus = AgeVerificationStatus.VERIFIED,
            verificationSource = "ADMIN_MANUAL_REVIEW",
            adAgeEligible = true,
            analyticsAgeEligible = true,
            personalizationAllowed = true
        )
        assertTrue(fullAdult.allowAiAccess)
        assertTrue(fullAdult.allowAdsAtAll)
        assertTrue(fullAdult.allowPersonalizedAds)
        assertTrue(fullAdult.allowAnalyticsCollection)
        assertFalse(fullAdult.requiresUnderAgeOfConsentTag)
    }

    @Test
    fun ageBandParsing_defaultsUnknownOnInvalidStoredValue() {
        assertEquals(AgeBand.UNKNOWN, AgeBand.fromStored(null))
        assertEquals(AgeBand.UNKNOWN, AgeBand.fromStored("GARBAGE"))
        assertEquals(AgeBand.AGE_13_15, AgeBand.fromStored("AGE_13_15"))
        assertEquals(AgeBand.ADULT_18_PLUS, AgeBand.fromStored("adult_18_plus"))
        assertEquals(AgeVerificationStatus.REVOKED, AgeVerificationStatus.fromStored("revoked"))
    }

    @Test
    fun verifiedAdult_downgradesOnRestrictiveDeclarationAndRevocation() {
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = AgeBand.ADULT_18_PLUS,
                effectiveEligibilityBand = AgeBand.ADULT_18_PLUS,
                verificationStatus = AgeVerificationStatus.VERIFIED,
                verificationSource = "ADMIN_MANUAL_REVIEW",
                isAgeVerified = true,
                requiresAgeVerification = false,
                aiAgeEligible = true,
                adAgeEligible = true,
                analyticsAgeEligible = true,
                personalizationAllowed = false
            )
        )
        assertTrue(AgePolicyState.currentPolicy.allowAdsAtAll)
        assertTrue(AgePolicyState.currentPolicy.allowAiAccess)

        // Revocation from server immediately disables AI, ads, purchases, and analytics
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = null,
                effectiveEligibilityBand = AgeBand.UNKNOWN,
                verificationStatus = AgeVerificationStatus.REVOKED,
                verificationSource = "NONE",
                isAgeVerified = false,
                requiresAgeVerification = true
            )
        )
        assertEquals(AgeBand.UNKNOWN, AgePolicyState.currentBand)
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)
        assertFalse(AgePolicyState.currentPolicy.allowSubscriptionPurchases)
        assertFalse(AgePolicyState.currentPolicy.allowAnalyticsCollection)
    }

    @Test
    fun accountSwitchAndLogout_clearVerifiedAdultStateAndCachedAds() {
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = AgeBand.ADULT_18_PLUS,
                effectiveEligibilityBand = AgeBand.ADULT_18_PLUS,
                verificationStatus = AgeVerificationStatus.VERIFIED,
                verificationSource = "ADMIN_MANUAL_REVIEW",
                isAgeVerified = true,
                requiresAgeVerification = false,
                aiAgeEligible = true,
                adAgeEligible = true,
                analyticsAgeEligible = true,
                personalizationAllowed = true
            )
        )
        AdManager.applyAgePolicy(null, AgePolicyState.currentPolicy)
        assertTrue(AgePolicyState.currentPolicy.allowAdsAtAll)
        AdManager.setCompletedResponsesForTesting(2)

        AgePolicyState.resetToUnknown()
        AdManager.applyAgePolicy(null, AgePolicyState.currentPolicy)
        assertEquals(AgeBand.UNKNOWN, AgePolicyState.currentBand)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)
        assertFalse(AdManager.canShowInterstitial())
        assertEquals(0, AdManager.getCompletedResponsesCount())

        // Self-declared adult remains restricted
        AgePolicyState.updateLocalDeclaration(AgeBand.ADULT_18_PLUS)
        assertEquals(AgeBand.UNKNOWN, AgePolicyState.currentBand)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)
    }
}

package com.biblevault.app.feature.ask

import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.core.privacy.AgeBand
import com.biblevault.app.core.privacy.AgeBandCalculator
import com.biblevault.app.core.privacy.AgePolicy
import com.biblevault.app.core.privacy.AgePolicyState
import com.biblevault.app.core.privacy.AgeVerificationStatus
import com.biblevault.app.core.privacy.ServerAgePolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ClosedAdultTestIntegrationTest {

    @After
    fun tearDown() {
        AgePolicyState.resetToUnknown()
        AdManager.resetForTesting()
    }

    @Test
    fun dobBoundaries_matchClosedTestRequirements() {
        val today = LocalDate.of(2027, 1, 2)
        assertEquals(AgeBand.ADULT_18_PLUS, (AgeBandCalculator.parseAndClassify("02/01/2009", today) as AgeBandCalculator.DobParseResult.Valid).ageBand)
        assertEquals(AgeBand.AGE_16_17, (AgeBandCalculator.parseAndClassify("03/01/2009", today) as AgeBandCalculator.DobParseResult.Valid).ageBand)
        assertEquals(AgeBand.AGE_13_15, (AgeBandCalculator.parseAndClassify("02/01/2014", today) as AgeBandCalculator.DobParseResult.Valid).ageBand)
        assertEquals(AgeBand.UNDER_13, (AgeBandCalculator.parseAndClassify("03/01/2014", today) as AgeBandCalculator.DobParseResult.Valid).ageBand)
        assertTrue(AgeBandCalculator.parseAndClassify("29/02/2011", today) is AgeBandCalculator.DobParseResult.Invalid)
        assertTrue(AgeBandCalculator.parseAndClassify("03/01/2027", today) is AgeBandCalculator.DobParseResult.Invalid)
        assertTrue(AgeBandCalculator.parseAndClassify("", today) is AgeBandCalculator.DobParseResult.Invalid)
    }

    @Test
    fun closedAdultTestBasis_unlocksAiOnlyForServerApprovedTesterWithZeroAnalyticsOrPersonalization() {
        val aiOnlyTester = AgePolicy.resolve(
            declaredBand = AgeBand.ADULT_18_PLUS,
            verifiedBand = null,
            verificationStatus = AgeVerificationStatus.UNVERIFIED,
            verificationSource = "NONE",
            aiEligibilityBasis = "closed_adult_test",
            adAgeEligible = false
        )
        assertTrue(aiOnlyTester.allowAiAccess)
        assertFalse(aiOnlyTester.isAgeVerified)
        assertFalse(aiOnlyTester.allowAdsAtAll)
        assertFalse(aiOnlyTester.allowPersonalizedAds)
        assertFalse(aiOnlyTester.allowAnalyticsCollection)

        val adEligibleTester = AgePolicy.resolve(
            declaredBand = AgeBand.ADULT_18_PLUS,
            verifiedBand = null,
            verificationStatus = AgeVerificationStatus.UNVERIFIED,
            verificationSource = "NONE",
            aiEligibilityBasis = "closed_adult_test",
            adAgeEligible = true
        )
        assertTrue(adEligibleTester.allowAiAccess)
        assertTrue(adEligibleTester.allowAdsAtAll)
        assertFalse(adEligibleTester.allowPersonalizedAds)
        assertFalse(adEligibleTester.allowAnalyticsCollection)

        // Pending/revoked/minor MUST stay blocked even if closed_adult_test basis were somehow passed
        val pendingBlocked = AgePolicy.resolve(
            declaredBand = AgeBand.ADULT_18_PLUS,
            verifiedBand = null,
            verificationStatus = AgeVerificationStatus.PENDING_REVIEW,
            verificationSource = "NONE",
            aiEligibilityBasis = "closed_adult_test",
            adAgeEligible = true
        )
        assertFalse(pendingBlocked.allowAiAccess)
        assertFalse(pendingBlocked.allowAdsAtAll)

        val minorBlocked = AgePolicy.resolve(
            declaredBand = AgeBand.AGE_16_17,
            verifiedBand = null,
            verificationStatus = AgeVerificationStatus.UNVERIFIED,
            verificationSource = "NONE",
            aiEligibilityBasis = "closed_adult_test",
            adAgeEligible = true
        )
        assertFalse(minorBlocked.allowAiAccess)
        assertFalse(minorBlocked.allowAdsAtAll)
    }

    @Test
    fun proUser_neverShowsAdsAndCloseAdGateWorks() {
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
                adAgeEligible = true
            )
        )
        AdManager.isProUser = true
        assertFalse(AdManager.mayShowAds())
        assertFalse(AdManager.canShowInterstitial())
    }
}

package com.biblevault.app.core.privacy

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Isolated unit tests for local-only DD/MM/YYYY DOB classification and
 * age-verification status workflows (verified adult, minor, pending, rejected,
 * revoked, and unverified self-declared adult).
 *
 * No production Firebase records or bypasses are used.
 */
class AgeDobAndWorkflowTest {

    private val fixedToday = LocalDate.of(2026, 12, 29)

    @After
    fun tearDown() {
        AgePolicyState.resetToUnknown()
    }

    @Test
    fun `dob calculator classifies exact 18th birthday boundary accurately`() {
        val exactly18 = AgeBandCalculator.parseAndClassify("29/12/2008", fixedToday)
        assertTrue(exactly18 is AgeBandCalculator.DobParseResult.Valid)
        exactly18 as AgeBandCalculator.DobParseResult.Valid
        assertEquals(18, exactly18.ageYears)
        assertEquals(AgeBand.ADULT_18_PLUS, exactly18.ageBand)

        val oneDayBefore18 = AgeBandCalculator.parseAndClassify("30/12/2008", fixedToday)
        assertTrue(oneDayBefore18 is AgeBandCalculator.DobParseResult.Valid)
        oneDayBefore18 as AgeBandCalculator.DobParseResult.Valid
        assertEquals(17, oneDayBefore18.ageYears)
        assertEquals(AgeBand.AGE_16_17, oneDayBefore18.ageBand)
    }

    @Test
    fun `dob calculator covers under 13, 13-15, 16-17, adult, and leap year`() {
        val age12 = AgeBandCalculator.parseAndClassify("30/12/2013", fixedToday) as AgeBandCalculator.DobParseResult.Valid
        assertEquals(AgeBand.UNDER_13, age12.ageBand)

        val age13 = AgeBandCalculator.parseAndClassify("29/12/2013", fixedToday) as AgeBandCalculator.DobParseResult.Valid
        assertEquals(AgeBand.AGE_13_15, age13.ageBand)

        val age15 = AgeBandCalculator.parseAndClassify("30/12/2010", fixedToday) as AgeBandCalculator.DobParseResult.Valid
        assertEquals(AgeBand.AGE_13_15, age15.ageBand)

        val age16 = AgeBandCalculator.parseAndClassify("29/12/2010", fixedToday) as AgeBandCalculator.DobParseResult.Valid
        assertEquals(AgeBand.AGE_16_17, age16.ageBand)

        val leapYearValid = AgeBandCalculator.parseAndClassify("29/02/2008", fixedToday) as AgeBandCalculator.DobParseResult.Valid
        assertEquals(18, leapYearValid.ageYears)
        assertEquals(AgeBand.ADULT_18_PLUS, leapYearValid.ageBand)
    }

    @Test
    fun `dob calculator rejects invalid dates, non-leap feb 29, future dates, and bad formats`() {
        assertTrue(AgeBandCalculator.parseAndClassify("31/02/2000", fixedToday) is AgeBandCalculator.DobParseResult.Invalid)
        assertTrue(AgeBandCalculator.parseAndClassify("29/02/2009", fixedToday) is AgeBandCalculator.DobParseResult.Invalid)
        assertTrue(AgeBandCalculator.parseAndClassify("30/12/2026", fixedToday) is AgeBandCalculator.DobParseResult.Invalid)
        assertTrue(AgeBandCalculator.parseAndClassify("01/01/1899", fixedToday) is AgeBandCalculator.DobParseResult.Invalid)
        assertTrue(AgeBandCalculator.parseAndClassify("1/2/2000", fixedToday) is AgeBandCalculator.DobParseResult.Invalid)
        assertTrue(AgeBandCalculator.parseAndClassify("not-a-date", fixedToday) is AgeBandCalculator.DobParseResult.Invalid)
        assertTrue(AgeBandCalculator.parseAndClassify("", fixedToday) is AgeBandCalculator.DobParseResult.Invalid)
    }

    @Test
    fun `dob input formatter inserts slashes cleanly without cursor overflow`() {
        assertEquals("", AgeBandCalculator.formatInput(""))
        assertEquals("15", AgeBandCalculator.formatInput("15"))
        assertEquals("15/06", AgeBandCalculator.formatInput("1506"))
        assertEquals("15/06/2000", AgeBandCalculator.formatInput("15062000"))
        assertEquals("15/06/2000", AgeBandCalculator.formatInput("15/06/200099"))
    }

    @Test
    fun `isolated workflow fixtures cover adult, minor, pending, rejected, revoked, and unverified`() {
        // 1. Unverified self-declared adult (must stay strictly fail-closed)
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = null,
                effectiveEligibilityBand = AgeBand.UNKNOWN,
                verificationStatus = AgeVerificationStatus.UNVERIFIED,
                isAgeVerified = false,
                aiAgeEligible = false
            )
        )
        assertEquals("Unverified", AgePolicyState.verificationStatus.value.displayLabel(AgePolicyState.verifiedBand.value))
        assertEquals(AgeBand.UNKNOWN, AgePolicyState.currentBand)
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)

        // 2. Minor fixture (AGE_16_17)
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.AGE_16_17,
                verifiedAgeBand = null,
                effectiveEligibilityBand = AgeBand.AGE_16_17,
                verificationStatus = AgeVerificationStatus.UNVERIFIED,
                isAgeVerified = false
            )
        )
        assertEquals(AgeBand.AGE_16_17, AgePolicyState.currentBand)
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)
        assertFalse(AgePolicyState.currentPolicy.allowSubscriptionPurchases)

        // 3. Pending review fixture
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = null,
                effectiveEligibilityBand = AgeBand.UNKNOWN,
                verificationStatus = AgeVerificationStatus.PENDING_REVIEW,
                isAgeVerified = false
            )
        )
        assertEquals("Pending Review", AgePolicyState.verificationStatus.value.displayLabel(AgePolicyState.verifiedBand.value))
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)
        assertTrue(AgePolicyState.restrictionMessage().contains("pending manual review", ignoreCase = true))

        // 4. Rejected fixture
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = null,
                effectiveEligibilityBand = AgeBand.UNKNOWN,
                verificationStatus = AgeVerificationStatus.REJECTED,
                isAgeVerified = false
            )
        )
        assertEquals("Rejected", AgePolicyState.verificationStatus.value.displayLabel(AgePolicyState.verifiedBand.value))
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)
        assertTrue(AgePolicyState.restrictionMessage().contains("not approved", ignoreCase = true))

        // 5. Verified Adult fixture (isolated in-memory test fixture only)
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = AgeBand.ADULT_18_PLUS,
                effectiveEligibilityBand = AgeBand.ADULT_18_PLUS,
                verificationStatus = AgeVerificationStatus.VERIFIED,
                verificationSource = "MANUAL_ADMIN",
                isAgeVerified = true,
                requiresAgeVerification = false,
                aiAgeEligible = true,
                adAgeEligible = true,
                analyticsAgeEligible = false,
                personalizationAllowed = false
            )
        )
        assertEquals("Verified Adult", AgePolicyState.verificationStatus.value.displayLabel(AgePolicyState.verifiedBand.value))
        assertEquals(AgeBand.ADULT_18_PLUS, AgePolicyState.currentBand)
        assertTrue(AgePolicyState.currentPolicy.allowAiAccess)
        assertTrue(AgePolicyState.currentPolicy.allowAdsAtAll)
        assertFalse(AgePolicyState.currentPolicy.allowPersonalizedAds)

        // 6. Revoked fixture (must immediately drop privileges)
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = null,
                effectiveEligibilityBand = AgeBand.UNKNOWN,
                verificationStatus = AgeVerificationStatus.REVOKED,
                isAgeVerified = false,
                aiAgeEligible = false,
                adAgeEligible = false
            )
        )
        assertEquals("Revoked", AgePolicyState.verificationStatus.value.displayLabel(AgePolicyState.verifiedBand.value))
        assertEquals(AgeBand.UNKNOWN, AgePolicyState.currentBand)
        assertFalse(AgePolicyState.currentPolicy.allowAiAccess)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)
        assertTrue(AgePolicyState.restrictionMessage().contains("revoked", ignoreCase = true))
    }

    @Test
    fun `verified adult from Play Age Signals never enables ads or analytics`() {
        AgePolicyState.updateFromServer(
            ServerAgePolicy(
                declaredAgeBand = AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = AgeBand.ADULT_18_PLUS,
                effectiveEligibilityBand = AgeBand.ADULT_18_PLUS,
                verificationStatus = AgeVerificationStatus.VERIFIED,
                verificationSource = "PLAY_AGE_SIGNALS",
                isAgeVerified = true,
                aiAgeEligible = true,
                adAgeEligible = true,
                analyticsAgeEligible = true,
                personalizationAllowed = true
            )
        )
        assertTrue(AgePolicyState.currentPolicy.allowAiAccess)
        assertFalse(AgePolicyState.currentPolicy.allowAdsAtAll)
        assertFalse(AgePolicyState.currentPolicy.allowAnalyticsCollection)
        assertFalse(AgePolicyState.currentPolicy.allowPersonalizedAds)
    }
}

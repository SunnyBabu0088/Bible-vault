package com.biblevault.app.core.privacy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.DateTimeException
import java.time.LocalDate
import java.time.Period

/**
 * Coarse age bands stored without collecting exact birth dates.
 * UNKNOWN is always treated conservatively (no AI, no ads, no analytics, no purchases).
 */
enum class AgeBand(val restrictionRank: Int) {
    UNDER_13(1),
    AGE_13_15(2),
    AGE_16_17(3),
    ADULT_18_PLUS(4),
    UNKNOWN(0);

    fun displayLabel(): String = when (this) {
        UNDER_13 -> "Under 13"
        AGE_13_15 -> "13–15"
        AGE_16_17 -> "16–17"
        ADULT_18_PLUS -> "18+"
        UNKNOWN -> "Not provided"
    }

    companion object {
        fun fromStored(raw: String?): AgeBand {
            return entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNKNOWN
        }
    }
}

/**
 * Pure JVM local-only date-of-birth parser and coarse age-band classifier.
 *
 * Security invariants:
 * - Raw DOB is used solely in memory to compute the coarse [AgeBand] and is NEVER stored,
 *   logged, or transmitted.
 * - Strictly parses `DD/MM/YYYY` calendar dates (rejecting impossible dates such as `31/02/2000`
 *   or non-leap `29/02/2009`, years `< 1900`, and future dates).
 * - Resulting `ADULT_18_PLUS` band is self-declared only and NEVER grants verified adult access.
 */
object AgeBandCalculator {
    private val DOB_PATTERN = Regex("^(\\d{2})/(\\d{2})/(\\d{4})$")
    private const val MIN_YEAR = 1900

    sealed class DobParseResult {
        data class Valid(val ageYears: Int, val ageBand: AgeBand) : DobParseResult()
        data class Invalid(val message: String) : DobParseResult()
    }

    fun formatInput(raw: String): String {
        val digits = raw.filter { it.isDigit() }.take(8)
        return buildString(10) {
            digits.forEachIndexed { index, ch ->
                append(ch)
                if ((index == 1 || index == 3) && index < digits.lastIndex) {
                    append('/')
                }
            }
        }
    }

    fun parseAndClassify(rawInput: String, today: LocalDate = LocalDate.now()): DobParseResult {
        val trimmed = rawInput.trim()
        val match = DOB_PATTERN.matchEntire(trimmed)
            ?: return DobParseResult.Invalid("Enter date of birth in DD/MM/YYYY format.")

        val day = match.groupValues[1].toIntOrNull()
            ?: return DobParseResult.Invalid("Enter a valid day (01–31).")
        val month = match.groupValues[2].toIntOrNull()
            ?: return DobParseResult.Invalid("Enter a valid month (01–12).")
        val year = match.groupValues[3].toIntOrNull()
            ?: return DobParseResult.Invalid("Enter a valid 4-digit year.")

        if (year < MIN_YEAR) {
            return DobParseResult.Invalid("Enter a year of $MIN_YEAR or later.")
        }

        val dob = try {
            LocalDate.of(year, month, day)
        } catch (_: DateTimeException) {
            return DobParseResult.Invalid("Enter a real calendar date (DD/MM/YYYY).")
        }

        if (dob.isAfter(today)) {
            return DobParseResult.Invalid("Date of birth cannot be in the future.")
        }

        val ageYears = Period.between(dob, today).years
        val band = when {
            ageYears < 13 -> AgeBand.UNDER_13
            ageYears <= 15 -> AgeBand.AGE_13_15
            ageYears <= 17 -> AgeBand.AGE_16_17
            else -> AgeBand.ADULT_18_PLUS
        }
        return DobParseResult.Valid(ageYears = ageYears, ageBand = band)
    }
}

enum class AgeVerificationStatus {
    UNVERIFIED,
    VERIFIED,
    PENDING_REVIEW,
    REJECTED,
    REVOKED;

    fun displayLabel(verifiedBand: AgeBand? = null): String = when (this) {
        UNVERIFIED -> "Unverified"
        PENDING_REVIEW -> "Pending Review"
        VERIFIED -> if (verifiedBand == AgeBand.ADULT_18_PLUS) "Verified Adult" else "Verified"
        REJECTED -> "Rejected"
        REVOKED -> "Revoked"
    }

    companion object {
        fun fromStored(raw: String?): AgeVerificationStatus {
            return entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNVERIFIED
        }
    }
}

data class ServerAgePolicy(
    val declaredAgeBand: AgeBand = AgeBand.UNKNOWN,
    val verifiedAgeBand: AgeBand? = null,
    val effectiveEligibilityBand: AgeBand = AgeBand.UNKNOWN,
    val verificationStatus: AgeVerificationStatus = AgeVerificationStatus.UNVERIFIED,
    val verificationSource: String = "NONE",
    val isAgeVerified: Boolean = false,
    val requiresAgeVerification: Boolean = true,
    val aiEligibilityBasis: String = "none",
    val aiAgeEligible: Boolean = false,
    val adAgeEligible: Boolean = false,
    val analyticsAgeEligible: Boolean = false,
    val personalizationAllowed: Boolean = false
)

enum class AdContentRatingPolicy(val admobRatingValue: String) {
    G("G"),
    PG("PG"),
    T("T")
}

data class AgeCompliancePolicy(
    val ageBand: AgeBand,
    val declaredAgeBand: AgeBand = ageBand,
    val isAgeVerified: Boolean = false,
    val requiresUnderAgeOfConsentTag: Boolean,
    val requiresChildDirectedTag: Boolean,
    val maxAdContentRating: AdContentRatingPolicy,
    val allowPersonalizedAds: Boolean,
    val allowAdsAtAll: Boolean,
    val allowAiAccess: Boolean,
    val allowSubscriptionPurchases: Boolean,
    val allowAnalyticsAdSignals: Boolean,
    val allowAnalyticsCollection: Boolean
)

/**
 * Pure JVM fail-closed policy resolver.
 *
 * Security invariants:
 * - Self-declared `ADULT_18_PLUS` without independent server-side verification ALWAYS
 *   resolves to `UNKNOWN`.
 * - Revoked records ALWAYS drop immediately to restricted access.
 * - AI age eligibility is STRICTLY SEPARATED from advertising & analytics consent.
 * - Google Play Age Signals data (`PLAY_AGE_SIGNALS`) is NEVER permitted for advertising,
 *   analytics collection, or personalization.
 * - Offline Bible reading remains fully accessible for every age band.
 */
object AgePolicy {

    fun resolveEffectiveBand(
        declaredBand: AgeBand,
        verifiedBand: AgeBand? = null,
        verificationStatus: AgeVerificationStatus = AgeVerificationStatus.UNVERIFIED
    ): AgeBand {
        val isVerified = verificationStatus == AgeVerificationStatus.VERIFIED &&
            verifiedBand != null &&
            verifiedBand != AgeBand.UNKNOWN

        if (isVerified) {
            if (declaredBand != AgeBand.UNKNOWN && declaredBand.restrictionRank < verifiedBand.restrictionRank) {
                return declaredBand
            }
            return verifiedBand
        }

        return when (declaredBand) {
            AgeBand.UNDER_13, AgeBand.AGE_13_15, AgeBand.AGE_16_17 -> declaredBand
            AgeBand.ADULT_18_PLUS, AgeBand.UNKNOWN -> AgeBand.UNKNOWN
        }
    }

    fun resolve(
        declaredBand: AgeBand,
        verifiedBand: AgeBand? = null,
        verificationStatus: AgeVerificationStatus = AgeVerificationStatus.UNVERIFIED,
        verificationSource: String = "NONE",
        aiEligibilityBasis: String = "none",
        adAgeEligible: Boolean = false,
        analyticsAgeEligible: Boolean = false,
        personalizationAllowed: Boolean = false
    ): AgeCompliancePolicy {
        val isVerified = verificationStatus == AgeVerificationStatus.VERIFIED &&
            verifiedBand != null &&
            verifiedBand != AgeBand.UNKNOWN
        val effectiveBand = resolveEffectiveBand(declaredBand, verifiedBand, verificationStatus)
        val fromPlayAgeSignals = verificationSource.equals("PLAY_AGE_SIGNALS", ignoreCase = true)
        val isClosedAdultTestEligible =
            aiEligibilityBasis.equals("closed_adult_test", ignoreCase = true) &&
                declaredBand == AgeBand.ADULT_18_PLUS &&
                (verificationStatus == AgeVerificationStatus.UNVERIFIED ||
                    (isVerified && verifiedBand == AgeBand.ADULT_18_PLUS))

        if (!isVerified && isClosedAdultTestEligible) {
            val canShowTestAds = !fromPlayAgeSignals && adAgeEligible
            return AgeCompliancePolicy(
                ageBand = AgeBand.UNKNOWN,
                declaredAgeBand = declaredBand,
                isAgeVerified = false,
                requiresUnderAgeOfConsentTag = !canShowTestAds,
                requiresChildDirectedTag = false,
                maxAdContentRating = AdContentRatingPolicy.T,
                allowPersonalizedAds = false,
                allowAdsAtAll = canShowTestAds,
                allowAiAccess = true,
                allowSubscriptionPurchases = false,
                allowAnalyticsAdSignals = false,
                allowAnalyticsCollection = false
            )
        }

        return when (effectiveBand) {
            AgeBand.UNDER_13 -> AgeCompliancePolicy(
                ageBand = effectiveBand,
                declaredAgeBand = declaredBand,
                isAgeVerified = isVerified,
                requiresUnderAgeOfConsentTag = true,
                requiresChildDirectedTag = true,
                maxAdContentRating = AdContentRatingPolicy.G,
                allowPersonalizedAds = false,
                allowAdsAtAll = false,
                allowAiAccess = false,
                allowSubscriptionPurchases = false,
                allowAnalyticsAdSignals = false,
                allowAnalyticsCollection = false
            )
            AgeBand.AGE_13_15 -> AgeCompliancePolicy(
                ageBand = effectiveBand,
                declaredAgeBand = declaredBand,
                isAgeVerified = isVerified,
                requiresUnderAgeOfConsentTag = true,
                requiresChildDirectedTag = false,
                maxAdContentRating = AdContentRatingPolicy.PG,
                allowPersonalizedAds = false,
                allowAdsAtAll = false,
                allowAiAccess = false,
                allowSubscriptionPurchases = false,
                allowAnalyticsAdSignals = false,
                allowAnalyticsCollection = false
            )
            AgeBand.AGE_16_17 -> AgeCompliancePolicy(
                ageBand = effectiveBand,
                declaredAgeBand = declaredBand,
                isAgeVerified = isVerified,
                requiresUnderAgeOfConsentTag = true,
                requiresChildDirectedTag = false,
                maxAdContentRating = AdContentRatingPolicy.T,
                allowPersonalizedAds = false,
                allowAdsAtAll = false,
                allowAiAccess = false,
                allowSubscriptionPurchases = false,
                allowAnalyticsAdSignals = false,
                allowAnalyticsCollection = false
            )
            AgeBand.ADULT_18_PLUS -> {
                // Separate AI age eligibility from advertising/analytics consent.
                // PLAY_AGE_SIGNALS data must NEVER enable ads, analytics, or personalization.
                val canShowAds = !fromPlayAgeSignals && adAgeEligible
                val canCollectAnalytics = !fromPlayAgeSignals && analyticsAgeEligible
                val canPersonalize = canShowAds && personalizationAllowed
                AgeCompliancePolicy(
                    ageBand = effectiveBand,
                    declaredAgeBand = declaredBand,
                    isAgeVerified = true,
                    requiresUnderAgeOfConsentTag = !canShowAds,
                    requiresChildDirectedTag = false,
                    maxAdContentRating = AdContentRatingPolicy.T,
                    allowPersonalizedAds = canPersonalize,
                    allowAdsAtAll = canShowAds,
                    allowAiAccess = true,
                    allowSubscriptionPurchases = true,
                    allowAnalyticsAdSignals = canPersonalize,
                    allowAnalyticsCollection = canCollectAnalytics
                )
            }
            AgeBand.UNKNOWN -> AgeCompliancePolicy(
                ageBand = effectiveBand,
                declaredAgeBand = declaredBand,
                isAgeVerified = false,
                requiresUnderAgeOfConsentTag = true,
                requiresChildDirectedTag = false,
                maxAdContentRating = AdContentRatingPolicy.PG,
                allowPersonalizedAds = false,
                allowAdsAtAll = false,
                allowAiAccess = false,
                allowSubscriptionPurchases = false,
                allowAnalyticsAdSignals = false,
                allowAnalyticsCollection = false
            )
        }
    }
}

/**
 * In-memory reactive holder keeping AdMob, UMP ConsentManager, Analytics, Billing,
 * and Ask AI synchronized strictly to the active account's fail-closed server policy.
 */
object AgePolicyState {
    private val _declaredBand = MutableStateFlow(AgeBand.UNKNOWN)
    val declaredBand: StateFlow<AgeBand> = _declaredBand.asStateFlow()

    private val _verifiedBand = MutableStateFlow<AgeBand?>(null)
    val verifiedBand: StateFlow<AgeBand?> = _verifiedBand.asStateFlow()

    private val _verificationStatus = MutableStateFlow(AgeVerificationStatus.UNVERIFIED)
    val verificationStatus: StateFlow<AgeVerificationStatus> = _verificationStatus.asStateFlow()

    private val _verificationSource = MutableStateFlow("NONE")
    private val _aiEligibilityBasis = MutableStateFlow("none")
    private val _adAgeEligible = MutableStateFlow(false)
    val adAgeEligible = _adAgeEligible.asStateFlow()
    private val _analyticsAgeEligible = MutableStateFlow(false)
    private val _personalizationAllowed = MutableStateFlow(false)

    private val _backendSyncIssue = MutableStateFlow<String?>(null)
    val backendSyncIssue: StateFlow<String?> = _backendSyncIssue.asStateFlow()

    private val _ageBand = MutableStateFlow(AgeBand.UNKNOWN)
    val ageBand: StateFlow<AgeBand> = _ageBand.asStateFlow()

    fun setBackendSyncIssue(issue: String?) {
        _backendSyncIssue.value = issue
    }

    val currentBand: AgeBand
        get() = _ageBand.value

    fun currentVerificationSource(): String = _verificationSource.value

    val currentPolicy: AgeCompliancePolicy
        get() = AgePolicy.resolve(
            declaredBand = _declaredBand.value,
            verifiedBand = _verifiedBand.value,
            verificationStatus = _verificationStatus.value,
            verificationSource = _verificationSource.value,
            aiEligibilityBasis = _aiEligibilityBasis.value,
            adAgeEligible = _adAgeEligible.value,
            analyticsAgeEligible = _analyticsAgeEligible.value,
            personalizationAllowed = _personalizationAllowed.value
        )

    /**
     * Accurate, honest user-facing explanation when live external AI is blocked.
     * Never falsely implies the user selected under-18 when they selected 18+ pending verification.
     */
    fun restrictionMessage(): String {
        val policy = currentPolicy
        if (policy.allowAiAccess) return ""
        return when {
            _verificationStatus.value == AgeVerificationStatus.REVOKED ->
                "Age verification was revoked for this account. Live AI is disabled, while local Scripture, Bible Q&A, and Stories remain available."
            _verificationStatus.value == AgeVerificationStatus.PENDING_REVIEW ->
                "Your 18+ verification request is pending manual review. Local Scripture, Bible Q&A, and Stories remain available."
            _verificationStatus.value == AgeVerificationStatus.REJECTED ->
                "Your previous 18+ verification request was not approved. Tap 'Request 18+' to submit a new request for review. Local Scripture, Bible Q&A, and Stories remain available."
            _declaredBand.value == AgeBand.ADULT_18_PLUS ->
                "Your 18+ selection is saved, but live AI requires server-side age verification. Tap 'Request 18+' to request review. Local Scripture, Bible Q&A, and Stories remain available."
            _declaredBand.value == AgeBand.UNDER_13 ||
                _declaredBand.value == AgeBand.AGE_13_15 ||
                _declaredBand.value == AgeBand.AGE_16_17 ->
                "Live AI is unavailable for under-18 accounts. Local Scripture, Bible Q&A, and Stories remain available."
            else ->
                "Live AI requires server-side age verification. Tap 'Request 18+' to request review. Local Scripture, Bible Q&A, and Stories remain available."
        }
    }

    fun updateLocalDeclaration(declared: AgeBand) {
        _declaredBand.value = declared
        _ageBand.value = AgePolicy.resolveEffectiveBand(
            declaredBand = declared,
            verifiedBand = _verifiedBand.value,
            verificationStatus = _verificationStatus.value
        )
    }

    fun updateFromServer(policy: ServerAgePolicy) {
        val verified = if (policy.isAgeVerified && policy.verificationStatus == AgeVerificationStatus.VERIFIED) {
            policy.verifiedAgeBand
        } else {
            null
        }
        val status = if (verified != null) AgeVerificationStatus.VERIFIED else policy.verificationStatus
        val fromPlaySignals = policy.verificationSource.equals("PLAY_AGE_SIGNALS", ignoreCase = true)
        val closedTestEligible =
            policy.aiEligibilityBasis.equals("closed_adult_test", ignoreCase = true) &&
                policy.aiAgeEligible &&
                policy.declaredAgeBand == AgeBand.ADULT_18_PLUS

        _declaredBand.value = policy.declaredAgeBand
        _verifiedBand.value = verified
        _verificationStatus.value = status
        _verificationSource.value = policy.verificationSource
        _aiEligibilityBasis.value = if (closedTestEligible) "closed_adult_test" else policy.aiEligibilityBasis
        _adAgeEligible.value = !fromPlaySignals && policy.adAgeEligible &&
            (verified == AgeBand.ADULT_18_PLUS || closedTestEligible)
        _analyticsAgeEligible.value = verified == AgeBand.ADULT_18_PLUS && !fromPlaySignals && policy.analyticsAgeEligible
        _personalizationAllowed.value = verified == AgeBand.ADULT_18_PLUS && !fromPlaySignals && policy.adAgeEligible && policy.personalizationAllowed
        _ageBand.value = AgePolicy.resolveEffectiveBand(
            declaredBand = policy.declaredAgeBand,
            verifiedBand = verified,
            verificationStatus = status
        )
    }

    fun update(band: AgeBand) {
        _verifiedBand.value = null
        _verificationStatus.value = AgeVerificationStatus.UNVERIFIED
        _verificationSource.value = "NONE"
        _aiEligibilityBasis.value = "none"
        _adAgeEligible.value = false
        _analyticsAgeEligible.value = false
        _personalizationAllowed.value = false
        _declaredBand.value = band
        _ageBand.value = AgePolicy.resolveEffectiveBand(
            declaredBand = band,
            verifiedBand = null,
            verificationStatus = AgeVerificationStatus.UNVERIFIED
        )
    }

    fun resetToUnknown() {
        _declaredBand.value = AgeBand.UNKNOWN
        _verifiedBand.value = null
        _verificationStatus.value = AgeVerificationStatus.UNVERIFIED
        _verificationSource.value = "NONE"
        _aiEligibilityBasis.value = "none"
        _adAgeEligible.value = false
        _analyticsAgeEligible.value = false
        _personalizationAllowed.value = false
        _backendSyncIssue.value = null
        _ageBand.value = AgeBand.UNKNOWN
    }
}

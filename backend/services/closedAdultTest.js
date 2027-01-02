'use strict';

// Separate access decision for an invite-only adult test, never a verification write.
// Only server-side operators manage the tester and independent ad-eligibility rosters.
function closedAdultTest(env = process.env) {
    const enabled = env.CLOSED_ADULT_TEST === 'true';
    const ids = key => new Set((env[key] || '').split(',').map(id => id.trim()).filter(Boolean));
    const adults = ids('CLOSED_ADULT_TEST_UIDS');
    const ads = ids('CLOSED_AD_TEST_UIDS');
    return function evaluate(uid, policy) {
        if (!enabled) return policy;
        const enrolled = adults.has(uid) && !policy.storeUnavailable &&
            !policy.hasConflictingAgeRecord && !policy.requiresMandatoryVerification &&
            policy.declaredAgeBand === 'ADULT_18_PLUS' &&
            (policy.verificationStatus === 'unverified' ||
                (policy.verificationStatus === 'verified' && policy.verifiedAgeBand === 'ADULT_18_PLUS'));
        const eligibleForAds = enrolled && ads.has(uid) &&
            policy.verificationSource !== 'PLAY_AGE_SIGNALS' &&
            (policy.isAgeVerified ? policy.adAgeEligible === true : policy.verificationSource === 'NONE');
        return {
            ...policy,
            effectiveEligibilityBand: enrolled ? policy.effectiveEligibilityBand :
                (policy.effectiveEligibilityBand === 'ADULT_18_PLUS' ? 'UNKNOWN' : policy.effectiveEligibilityBand),
            aiAgeEligible: enrolled,
            aiEligibilityBasis: enrolled ? 'closed_adult_test' : 'none',
            adAgeEligible: eligibleForAds,
            analyticsAgeEligible: false, personalizationAllowed: false
        };
    };
}
module.exports = {closedAdultTest};

'use strict';
/**
 * Isolated Regression Tests — ADULT_POLICY_MODE (manual_review vs store_gated_18_plus)
 * Zero production Firebase or Render writes.
 */
process.env.NODE_ENV = 'test';

const assert = require('node:assert/strict');
const { AgePolicyService } = require('./services/agePolicyService');

async function run() {
    // 1. Default mode is strictly manual_review (even with invalid strings)
    const defSvc = new AgePolicyService({ mode: 'memory' });
    assert.equal(defSvc.adultPolicyMode, 'manual_review');
    const badSvc = new AgePolicyService({ mode: 'memory', adultPolicyMode: 'auto_approve_all' });
    assert.equal(badSvc.adultPolicyMode, 'manual_review');

    // 2. manual_review blocks self-declared ADULT_18_PLUS
    await defSvc.setDeclaredAgeBand({ userId: 'u-self', declaredAgeBand: 'ADULT_18_PLUS' });
    const manualPol = await defSvc.getPolicy('u-self');
    assert.equal(manualPol.isAgeVerified, false);
    assert.equal(manualPol.verifiedAgeBand, null);
    assert.equal(manualPol.aiAgeEligible, false);
    assert.equal(manualPol.aiEligibilityBasis, 'none');
    assert.equal(manualPol.adAgeEligible, false);

    // 3. store_gated_18_plus allows AI for declared ADULT_18_PLUS while keeping
    //    isAgeVerified=false, verifiedAgeBand=null, and ads/analytics STRICTLY OFF!
    const sgSvc = new AgePolicyService({ mode: 'memory', adultPolicyMode: 'store_gated_18_plus' });
    await sgSvc.setDeclaredAgeBand({ userId: 'u-sg-adult', declaredAgeBand: 'ADULT_18_PLUS' });
    const sgAdult = await sgSvc.getPolicy('u-sg-adult');
    assert.equal(sgAdult.adultPolicyMode, 'store_gated_18_plus');
    assert.equal(sgAdult.declaredAgeBand, 'ADULT_18_PLUS');
    assert.equal(sgAdult.verifiedAgeBand, null);
    assert.equal(sgAdult.isAgeVerified, false);
    assert.equal(sgAdult.aiAgeEligible, true);
    assert.equal(sgAdult.aiEligibilityBasis, 'store_gated_18_plus');
    assert.equal(sgAdult.adAgeEligible, false);
    assert.equal(sgAdult.analyticsAgeEligible, false);
    assert.equal(sgAdult.personalizationAllowed, false);

    // 4. store_gated_18_plus strictly blocks UNDER_13, AGE_13_15, AGE_16_17, and UNKNOWN
    for (const [uid, band] of [['u-12', 'UNDER_13'], ['u-14', 'AGE_13_15'], ['u-17', 'AGE_16_17']]) {
        await sgSvc.setDeclaredAgeBand({ userId: uid, declaredAgeBand: band });
        const pol = await sgSvc.getPolicy(uid);
        assert.equal(pol.aiAgeEligible, false, `Must block ${band}`);
        assert.equal(pol.aiEligibilityBasis, 'none');
        assert.equal(pol.adAgeEligible, false);
    }
    const unknownPol = await sgSvc.getPolicy('u-unknown');
    assert.equal(unknownPol.aiAgeEligible, false);
    assert.equal(unknownPol.aiEligibilityBasis, 'none');

    // 5. store_gated_18_plus strictly blocks rejected & revoked accounts
    await sgSvc.submitCorrectionRequest({ userId: 'u-rej', requestedAgeBand: 'ADULT_18_PLUS', reason: 'test' });
    await sgSvc.setDeclaredAgeBand({ userId: 'u-rej', declaredAgeBand: 'ADULT_18_PLUS' });
    const pending = await sgSvc.getPolicy('u-rej');
    assert.equal(pending.verificationStatus, 'pending_review');
    assert.equal(pending.aiAgeEligible, false);
    assert.equal(pending.adAgeEligible, false);
    await sgSvc.rejectCorrectionRequest({ userId: 'u-rej', rejectedBy: 'qa', reason: 'incomplete' });
    assert.equal((await sgSvc.getPolicy('u-rej')).aiAgeEligible, false);

    await sgSvc.setVerifiedEligibility({
        userId: 'u-rev', verifiedAgeBand: 'ADULT_18_PLUS', verificationSource: 'ADMIN_MANUAL_REVIEW',
        evidenceRef: 'qa-001', verifiedBy: 'qa', adConsentEligible: true
    });
    await sgSvc.revokeVerifiedEligibility({ userId: 'u-rev', revokedBy: 'qa', reason: 'revoked' });
    const revPol = await sgSvc.getPolicy('u-rev');
    assert.equal(revPol.aiAgeEligible, false);
    assert.equal(revPol.adAgeEligible, false);

    // 6. Conflicting record (declared ADULT_18_PLUS vs verified AGE_13_15) ALWAYS fails closed
    sgSvc.memoryPolicies.set('u-conflict', {
        uid: 'u-conflict',
        declaredAgeBand: 'ADULT_18_PLUS',
        verifiedAgeBand: 'AGE_13_15',
        verificationStatus: 'verified',
        verificationSource: 'ADMIN_MANUAL_REVIEW',
        adConsentEligible: true
    });
    const conflictPol = await sgSvc.getPolicy('u-conflict');
    assert.equal(conflictPol.hasConflictingAgeRecord, true);
    assert.equal(conflictPol.aiAgeEligible, false);
    assert.equal(conflictPol.adAgeEligible, false);
    assert.equal(conflictPol.aiEligibilityBasis, 'none');

    // 7. Mandatory verification flag overrides store_gated_18_plus
    sgSvc.memoryPolicies.set('u-mand', {
        uid: 'u-mand',
        declaredAgeBand: 'ADULT_18_PLUS',
        verifiedAgeBand: null,
        verificationStatus: 'unverified',
        verificationSource: 'NONE',
        requiresMandatoryVerification: true
    });
    assert.equal((await sgSvc.getPolicy('u-mand')).aiAgeEligible, false);

    // 8. Independently verified adult gets aiEligibilityBasis='independently_verified' + separate ad consent
    await sgSvc.setVerifiedEligibility({
        userId: 'u-ind', verifiedAgeBand: 'ADULT_18_PLUS', verificationSource: 'ADMIN_MANUAL_REVIEW',
        evidenceRef: 'qa-002', verifiedBy: 'qa', adConsentEligible: true
    });
    const indPol = await sgSvc.getPolicy('u-ind');
    assert.equal(indPol.isAgeVerified, true);
    assert.equal(indPol.aiEligibilityBasis, 'independently_verified');
    assert.equal(indPol.aiAgeEligible, true);
    assert.equal(indPol.adAgeEligible, true);

    console.log('ALL_ADULT_POLICY_MODE_TESTS_PASSED (8 groups)');
}

run().catch((err) => { console.error(err); process.exit(1); });

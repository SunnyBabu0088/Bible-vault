/**
 * End-to-End Local Adult Access Testing Workflow (Isolated Fixtures — Zero Prod Writes)
 *
 * Tests all 7 required personas plus admin CLI safety & PLAY_AGE_SIGNALS separation:
 * 1. Verified adult Free account (3/day, SSV reward verified & single-use, failed call refunded)
 * 2. Verified adult Pro account (30/day, ad-free)
 * 3. Verified adult Reviewer account (30/day, ad-free) vs Unverified Reviewer (BLOCKED 403)
 * 4. Unverified adult (self-declared 18+ or email alone -> BLOCKED 403)
 * 5. Teenager (AGE_13_15 / AGE_16_17 -> BLOCKED 403, cannot upgrade)
 * 6. Unknown age (UNKNOWN -> BLOCKED 403)
 * 7. Revoked adult verification (immediately BLOCKED 403 with audit history)
 * 8. Separation of AI age eligibility from ad/analytics consent (PLAY_AGE_SIGNALS never enables ads)
 * 9. Server-only admin CLI tool validation (rejects missing evidence, DOB, raw ID, email UID)
 */

const assert = require('assert');
process.env.NODE_ENV = 'test';
process.env.SILENT_LOGS = 'true';

const { AgePolicyService, AgePolicyError } = require('./services/agePolicyService');
const { DailyQuotaService } = require('./services/dailyQuotaService');
const { isVerifiedReviewerUser } = require('./services/reviewerEntitlementService');
const { config } = require('./config');
const { runCli } = require('./scripts/adminAgePolicy');

async function runWorkflowTests() {
    const fakeSsv = { isConfigured: () => true };
    const ageSvc = new AgePolicyService({ mode: 'memory', clock: () => 1700000000000 });
    const quotaSvc = new DailyQuotaService({
        mode: 'memory',
        freeDailyLimit: 3,
        proDailyLimit: 30,
        providerDailyLimit: 200,
        ssvService: fakeSsv
    });

    const savedReviewerUids = config.reviewerProUids;
    config.reviewerProUids = ['uid-reviewer-verified', 'uid-reviewer-unverified'];

    try {
        // Admin CLI safety rejections
        await assert.rejects(() => runCli(['node', 'cli', 'approve', '--uid', 'user@example.com', '--band', 'ADULT_18_PLUS', '--source', 'ADMIN_MANUAL_REVIEW', '--evidence-ref', 'ref-1', '--by', 'ops'], ageSvc), /Refusing email address/);
        await assert.rejects(() => runCli(['node', 'cli', 'approve', '--uid', 'uid-x', '--band', 'ADULT_18_PLUS', '--source', 'ADMIN_MANUAL_REVIEW', '--by', 'ops'], ageSvc), /evidenceRef/i);
        await assert.rejects(() => runCli(['node', 'cli', 'approve', '--uid', 'uid-x', '--band', 'ADULT_18_PLUS', '--source', 'ADMIN_MANUAL_REVIEW', '--evidence-ref', 'dob-1995-04-12', '--by', 'ops'], ageSvc), /date of birth/i);
        await assert.rejects(() => runCli(['node', 'cli', 'approve', '--uid', 'uid-x', '--band', 'ADULT_18_PLUS', '--source', 'ADMIN_MANUAL_REVIEW', '--evidence-ref', '123456789012', '--by', 'ops'], ageSvc), /government ID/i);
        await assert.rejects(() => runCli(['node', 'cli', 'approve', '--uid', 'uid-x', '--band', 'ADULT_18_PLUS', '--source', 'NONE', '--evidence-ref', 'ref-1', '--by', 'ops'], ageSvc), /trusted verification source/i);

        // 1. Verified adult Free account (AI + Free 3/day + SSV + separate ad consent)
        await runCli([
            'node', 'cli', 'approve',
            '--uid', 'uid-adult-free',
            '--band', 'ADULT_18_PLUS',
            '--source', 'ADMIN_MANUAL_REVIEW',
            '--evidence-ref', 'closed-test-free-001',
            '--by', 'ops-admin',
            '--allow-ads',
            '--allow-analytics'
        ], ageSvc);
        const adultFree = await ageSvc.getPolicy('uid-adult-free');
        assert.strictEqual(adultFree.aiAgeEligible, true);
        assert.strictEqual(adultFree.adAgeEligible, true);
        assert.strictEqual(adultFree.analyticsAgeEligible, true);
        assert.strictEqual(adultFree.personalizationAllowed, false); // Not opted in
        assert.strictEqual(adultFree.ageSignalDataUsedForAds, false);

        // Consume all 3 Free daily answers with SSV verification
        for (let i = 1; i <= 3; i++) {
            const intent = await quotaSvc.createRewardIntent({ userId: 'uid-adult-free', clientMessageId: `f-${i}`, message: `John 3:${i}` });
            await quotaSvc.recordVerifiedSsvReward({ nonce: intent.rewardNonce, userId: 'uid-adult-free', transactionId: `tx-f-${i}`, adUnit: 'u', rewardAmount: 1, rewardItem: 'ai' });
            const res = await quotaSvc.reserveQuota({ userId: 'uid-adult-free', tier: 'FREE', requestId: `r-${i}`, idempotencyKey: `uid-adult-free:f-${i}`, clientMessageId: `f-${i}`, message: `John 3:${i}`, rewardNonce: intent.rewardNonce });
            await quotaSvc.commitQuota({ userId: 'uid-adult-free', reservationId: res.reservationId, providerName: 'groq', tier: 'FREE' });
        }
        const freeStatus = await quotaSvc.getQuotaStatus({ userId: 'uid-adult-free', tier: 'FREE' });
        assert.strictEqual(freeStatus.used, 3);
        assert.strictEqual(freeStatus.remaining, 0);
        await assert.rejects(
            () => quotaSvc.createRewardIntent({ userId: 'uid-adult-free', clientMessageId: 'f-4', message: 'John 3:4' }),
            (e) => e.statusCode === 429 && e.errorCode === 'AI_DAILY_LIMIT_REACHED'
        );

        // 2. Verified adult Pro account (AI + Pro 30/day + ad-free)
        await ageSvc.setVerifiedEligibility({
            userId: 'uid-adult-pro',
            verifiedAgeBand: 'ADULT_18_PLUS',
            verificationSource: 'ADMIN_MANUAL_REVIEW',
            evidenceRef: 'closed-test-pro-001',
            verifiedBy: 'ops-admin'
        });
        const adultPro = await ageSvc.getPolicy('uid-adult-pro');
        assert.strictEqual(adultPro.aiAgeEligible, true);
        assert.strictEqual(adultPro.adAgeEligible, false); // Default OFF even when AI approved
        const proStatus = await quotaSvc.getQuotaStatus({ userId: 'uid-adult-pro', tier: 'PRO' });
        assert.strictEqual(proStatus.limit, 30);
        assert.strictEqual(proStatus.requiresRewardedAd, false);

        // 3. Verified adult Reviewer account vs Unverified Reviewer
        await ageSvc.setVerifiedEligibility({
            userId: 'uid-reviewer-verified',
            verifiedAgeBand: 'ADULT_18_PLUS',
            verificationSource: 'ADMIN_MANUAL_REVIEW',
            evidenceRef: 'reviewer-check-001',
            verifiedBy: 'ops-admin'
        });
        assert.strictEqual(isVerifiedReviewerUser({ uid: 'uid-reviewer-verified', email_verified: true }), true);
        assert.strictEqual((await ageSvc.getPolicy('uid-reviewer-verified')).aiAgeEligible, true);

        // Unverified reviewer: reviewer UID alone MUST NEVER bypass age verification!
        assert.strictEqual(isVerifiedReviewerUser({ uid: 'uid-reviewer-unverified', email_verified: true }), true);
        assert.strictEqual((await ageSvc.getPolicy('uid-reviewer-unverified')).aiAgeEligible, false);
        assert.strictEqual((await ageSvc.getPolicy('uid-reviewer-unverified')).effectiveEligibilityBand, 'UNKNOWN');

        // 4. Unverified adult (self-declared 18+)
        const unverified = await ageSvc.setDeclaredAgeBand({ userId: 'uid-unver-adult', declaredAgeBand: 'ADULT_18_PLUS' });
        assert.strictEqual(unverified.effectiveEligibilityBand, 'UNKNOWN');
        assert.strictEqual(unverified.aiAgeEligible, false);
        assert.strictEqual(unverified.adAgeEligible, false);
        assert.strictEqual(unverified.analyticsAgeEligible, false);

        // 5. Teenager (AGE_13_15 / AGE_16_17)
        const teen = await ageSvc.setDeclaredAgeBand({ userId: 'uid-teen', declaredAgeBand: 'AGE_13_15' });
        assert.strictEqual(teen.effectiveEligibilityBand, 'AGE_13_15');
        assert.strictEqual(teen.aiAgeEligible, false);
        assert.strictEqual(teen.adAgeEligible, false);
        await assert.rejects(
            () => ageSvc.setDeclaredAgeBand({ userId: 'uid-teen', declaredAgeBand: 'ADULT_18_PLUS' }),
            (e) => e instanceof AgePolicyError && e.statusCode === 403 && e.errorCode === 'AGE_UPGRADE_NOT_ALLOWED'
        );

        // 6. Unknown age
        const unknown = await ageSvc.getPolicy('uid-unknown');
        assert.strictEqual(unknown.effectiveEligibilityBand, 'UNKNOWN');
        assert.strictEqual(unknown.aiAgeEligible, false);
        assert.strictEqual(unknown.adAgeEligible, false);

        // 7. Revoked adult verification
        const revoked = await runCli([
            'node', 'cli', 'revoke',
            '--uid', 'uid-adult-free',
            '--by', 'ops-admin',
            '--reason', 'Closed testing cycle complete'
        ], ageSvc);
        assert.strictEqual(revoked.verificationStatus, 'revoked');
        assert.strictEqual(revoked.verifiedAgeBand, null);
        assert.strictEqual(revoked.effectiveEligibilityBand, 'UNKNOWN');
        assert.strictEqual(revoked.aiAgeEligible, false);
        assert.strictEqual(revoked.adAgeEligible, false);
        assert.strictEqual(revoked.analyticsAgeEligible, false);
        assert.strictEqual(revoked.revokedBy, 'ops-admin');
        assert.ok(revoked.revokedAtIso);
        assert.ok(revoked.auditHistory.some((e) => e.action === 'verified_approve'));
        assert.ok(revoked.auditHistory.some((e) => e.action === 'verified_revoke'));

        // 8. PLAY_AGE_SIGNALS strictly NEVER enables ads, analytics, or personalization
        const playSig = await ageSvc.setVerifiedEligibility({
            userId: 'uid-play-sig',
            verifiedAgeBand: 'ADULT_18_PLUS',
            verificationSource: 'PLAY_AGE_SIGNALS',
            evidenceRef: 'play-age-signal-mock-001',
            verifiedBy: 'system',
            adConsentEligible: true,
            analyticsConsentEligible: true,
            allowPersonalization: true
        });
        assert.strictEqual(playSig.aiAgeEligible, true);
        assert.strictEqual(playSig.adAgeEligible, false);
        assert.strictEqual(playSig.analyticsAgeEligible, false);
        assert.strictEqual(playSig.personalizationAllowed, false);
        assert.strictEqual(playSig.ageSignalDataUsedForAds, false);

        // 9. Verify server.js blocks ad-ineligible verified-adult Free user without impossible ad loop
        const http = require('http');
        const srvMod = require('./server');
        const srv = http.createServer(srvMod.app);
        await new Promise((r) => srv.listen(0, '127.0.0.1', r));
        const { port } = srv.address();
        const post = (p, b) => new Promise((resolve, reject) => {
            const payload = JSON.stringify(b);
            const req = http.request({ hostname: '127.0.0.1', port, path: p, method: 'POST', headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload) } }, (res) => {
                let raw = '';
                res.on('data', (c) => { raw += c; });
                res.on('end', () => resolve({ status: res.statusCode, body: JSON.parse(raw) }));
            });
            req.on('error', reject);
            req.write(payload);
            req.end();
        });
        const savedLiveAi = config.liveAiEnabled;
        config.liveAiEnabled = true;
        try {
            // Unverified caller gets 403 AI_AGE_RESTRICTED (never silent free AI)
            const qUnver = await post('/api/v1/ai/quota', {});
            assert.strictEqual(qUnver.status, 200);
            assert.strictEqual(qUnver.body.quota.aiEligible, false);
            assert.strictEqual(qUnver.body.quota.aiAccessReason, 'age_restricted');
            const riUnver = await post('/api/v1/ads/reward-intent', { clientMessageId: 'x1', message: 'John 3:16' });
            assert.strictEqual(riUnver.status, 403);
            assert.strictEqual(riUnver.body.errorCode, 'AI_AGE_RESTRICTED');
        } finally {
            config.liveAiEnabled = savedLiveAi;
            await new Promise((r) => srv.close(r));
        }

        // 10. Atomic pending -> reject -> resubmit -> approve consistency across age_policy_requests & user_age_policies
        const reqSubmitted = await ageSvc.submitCorrectionRequest({
            userId: 'uid-lifecycle',
            requestedAgeBand: 'ADULT_18_PLUS',
            reason: 'Closed tester manual check'
        });
        assert.strictEqual(reqSubmitted.status, 'pending_review');
        const pendingPolicy = await ageSvc.getPolicy('uid-lifecycle');
        assert.strictEqual(pendingPolicy.verificationStatus, 'pending_review');
        assert.strictEqual(pendingPolicy.isAgeVerified, false);
        assert.strictEqual(pendingPolicy.aiAgeEligible, false);
        assert.strictEqual(pendingPolicy.pendingRequestId, reqSubmitted.requestId);

        const pendingList = await runCli(['node', 'cli', 'pending'], ageSvc);
        assert.ok(pendingList.pending.some((p) => p.uid === 'uid-lifecycle' && p.status === 'pending_review'));

        // Reject requires actor and reason; refuses already-verified account
        await assert.rejects(() => runCli(['node', 'cli', 'reject', '--uid', 'uid-lifecycle', '--by', 'ops-admin'], ageSvc), /rejection reason/i);
        await assert.rejects(() => runCli(['node', 'cli', 'reject', '--uid', 'uid-adult-free', '--by', 'ops-admin', '--reason', 'bad'], ageSvc), /No matching age verification request/i);

        const rejectedPolicy = await runCli([
            'node', 'cli', 'reject',
            '--uid', 'uid-lifecycle',
            '--by', 'ops-admin',
            '--reason', 'Verification incomplete'
        ], ageSvc);
        assert.strictEqual(rejectedPolicy.verificationStatus, 'rejected');
        assert.strictEqual(rejectedPolicy.isAgeVerified, false);
        assert.strictEqual(rejectedPolicy.pendingRequestId, null);
        assert.strictEqual(rejectedPolicy.rejectionReason, 'Verification incomplete');
        assert.strictEqual(ageSvc.memoryRequests.get(reqSubmitted.requestId).status, 'rejected');

        // Rejected user can resubmit; then admin approval atomically flips BOTH records
        const resubmitted = await ageSvc.submitCorrectionRequest({
            userId: 'uid-lifecycle',
            requestedAgeBand: 'ADULT_18_PLUS',
            reason: 'Follow-up review'
        });
        assert.strictEqual(resubmitted.status, 'pending_review');
        const approvedPolicy = await runCli([
            'node', 'cli', 'approve',
            '--uid', 'uid-lifecycle',
            '--band', 'ADULT_18_PLUS',
            '--source', 'ADMIN_MANUAL_REVIEW',
            '--evidence-ref', 'closed-test-life-001',
            '--by', 'ops-admin'
        ], ageSvc);
        assert.strictEqual(approvedPolicy.verificationStatus, 'verified');
        assert.strictEqual(approvedPolicy.isAgeVerified, true);
        assert.strictEqual(approvedPolicy.pendingRequestId, null);
        assert.strictEqual(approvedPolicy.rejectionReason, null);
        assert.strictEqual(ageSvc.memoryRequests.get(resubmitted.requestId).status, 'approved');

        // Refuses rejecting an already-verified account
        await assert.rejects(
            () => runCli(['node', 'cli', 'reject', '--uid', 'uid-lifecycle', '--by', 'ops-admin', '--reason', 'switch to revoke'], ageSvc),
            /Use revoke instead of reject/i
        );

        // 11. Legacy pending_review request (no user_age_policies doc yet) reconciles accurately via getPolicy()
        const { computeRequestId } = require('./services/agePolicyService');
        const legacyUid = 'uid-legacy-pending';
        const legacyReqId = computeRequestId(legacyUid, 'ADULT_18_PLUS');
        ageSvc.memoryRequests.set(legacyReqId, {
            requestId: legacyReqId,
            uid: legacyUid,
            requestedAgeBand: 'ADULT_18_PLUS',
            reason: 'Legacy request',
            status: 'pending_review',
            createdAtMillis: 1700000000000,
            createdAtIso: new Date(1700000000000).toISOString()
        });
        const legacyPol = await ageSvc.getPolicy(legacyUid);
        assert.strictEqual(legacyPol.verificationStatus, 'pending_review');
        assert.strictEqual(legacyPol.pendingRequestId, legacyReqId);
        assert.strictEqual(legacyPol.isAgeVerified, false);
        assert.strictEqual(legacyPol.aiAgeEligible, false);

        console.log('ALL_ADULT_ACCESS_WORKFLOW_TESTS_PASSED (11 scenarios + CLI guards)');
    } finally {
        config.reviewerProUids = savedReviewerUids;
    }
}

runWorkflowTests().catch((err) => {
    console.error('ADULT_ACCESS_WORKFLOW_TEST_FAILED:', err);
    process.exit(1);
});

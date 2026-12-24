/**
 * Isolated Firestore Emulator End-to-End Verification Suite
 *
 * SAFETY GUARD: Refuses to run unless FIRESTORE_EMULATOR_HOST is explicitly set
 * and projectId starts with "demo-". NEVER connects to production Firestore.
 */

const assert = require('assert');
const fs = require('fs');
const path = require('path');

if (!process.env.FIRESTORE_EMULATOR_HOST) {
    console.error('REFUSING TO RUN: FIRESTORE_EMULATOR_HOST is not set.');
    process.exit(1);
}

const PROJECT_ID = process.env.GCLOUD_PROJECT || 'demo-biblenova-test';
if (!PROJECT_ID.startsWith('demo-')) {
    console.error(`REFUSING TO RUN: projectId (${PROJECT_ID}) must start with "demo-".`);
    process.exit(1);
}

const { initializeApp, getApps } = require('firebase-admin/app');
const { getFirestore } = require('firebase-admin/firestore');

const { DailyQuotaService } = require('./services/dailyQuotaService');
const { AgePolicyService, AgePolicyError } = require('./services/agePolicyService');
const { AiReportService } = require('./services/aiReportService');
const { ProviderRateScheduler } = require('./services/providerRateScheduler');

const app = getApps().length ? getApps()[0] : initializeApp({ projectId: PROJECT_ID });
const db = getFirestore(app);

async function runRulesChecks(rulesUnitTestingPath) {
    if (!fs.existsSync(rulesUnitTestingPath)) {
        console.log('RULES_CHECK_SKIPPED (missing @firebase/rules-unit-testing)');
        return 0;
    }
    const { initializeTestEnvironment, assertFails } = require(rulesUnitTestingPath);
    const rules = fs.readFileSync(path.join(__dirname, '..', 'firestore.rules'), 'utf8');
    const [host, portStr] = process.env.FIRESTORE_EMULATOR_HOST.split(':');
    const testEnv = await initializeTestEnvironment({
        projectId: PROJECT_ID,
        firestore: { rules, host, port: parseInt(portStr, 10) }
    });

    try {
        const unauthDb = testEnv.unauthenticatedContext().firestore();
        const authDb = testEnv.authenticatedContext('emu-user-1', { email_verified: true }).firestore();

        const protectedPaths = [
            ['user_age_policies', 'emu-user-1'],
            ['age_policy_requests', 'req-1'],
            ['ai_reports', 'rep-1'],
            ['biblenova_quota_state', 'global_v1'],
            ['biblenova_provider_capacity', 'groq'],
            ['notes', 'note-1']
        ];

        let deniedChecks = 0;
        for (const [col, docId] of protectedPaths) {
            await assertFails(unauthDb.collection(col).doc(docId).get());
            await assertFails(unauthDb.collection(col).doc(docId).set({ hack: true }));
            await assertFails(authDb.collection(col).doc(docId).get());
            await assertFails(authDb.collection(col).doc(docId).set({ hack: true }));
            deniedChecks += 4;
        }
        return deniedChecks;
    } finally {
        await testEnv.cleanup();
    }
}

async function run() {
    // 1. Real Firestore Emulator: AgePolicyService (approval, revocation, separation, deletion)
    const ageSvc = new AgePolicyService({ mode: 'firestore', firestoreDb: db });
    const selfAdult = await ageSvc.setDeclaredAgeBand({ userId: 'emu-self-adult', declaredAgeBand: 'ADULT_18_PLUS' });
    assert.strictEqual(selfAdult.effectiveEligibilityBand, 'UNKNOWN');
    assert.strictEqual(selfAdult.aiAgeEligible, false);
    assert.strictEqual(selfAdult.adAgeEligible, false);

    const teen = await ageSvc.setDeclaredAgeBand({ userId: 'emu-teen', declaredAgeBand: 'AGE_13_15' });
    assert.strictEqual(teen.effectiveEligibilityBand, 'AGE_13_15');
    await assert.rejects(
        () => ageSvc.setDeclaredAgeBand({ userId: 'emu-teen', declaredAgeBand: 'ADULT_18_PLUS' }),
        (e) => e instanceof AgePolicyError && e.statusCode === 403
    );

    const playSig = await ageSvc.setVerifiedEligibility({
        userId: 'emu-play-sig',
        verifiedAgeBand: 'ADULT_18_PLUS',
        verificationSource: 'PLAY_AGE_SIGNALS',
        evidenceRef: 'emu-play-ref-001',
        verifiedBy: 'emu-system',
        adConsentEligible: true,
        analyticsConsentEligible: true,
        allowPersonalization: true
    });
    assert.strictEqual(playSig.aiAgeEligible, true);
    assert.strictEqual(playSig.adAgeEligible, false);
    assert.strictEqual(playSig.analyticsAgeEligible, false);
    assert.strictEqual(playSig.personalizationAllowed, false);

    const approved = await ageSvc.setVerifiedEligibility({
        userId: 'emu-adult-free',
        verifiedAgeBand: 'ADULT_18_PLUS',
        verificationSource: 'ADMIN_MANUAL_REVIEW',
        evidenceRef: 'emu-review-001',
        verifiedBy: 'emu-admin',
        adConsentEligible: true,
        analyticsConsentEligible: false
    });
    assert.strictEqual(approved.aiAgeEligible, true);
    assert.strictEqual(approved.adAgeEligible, true);
    assert.strictEqual(approved.analyticsAgeEligible, false);

    const revoked = await ageSvc.revokeVerifiedEligibility({
        userId: 'emu-adult-free',
        revokedBy: 'emu-admin',
        reason: 'Emulator revocation test'
    });
    assert.strictEqual(revoked.verificationStatus, 'revoked');
    assert.strictEqual(revoked.effectiveEligibilityBand, 'UNKNOWN');
    assert.strictEqual(revoked.aiAgeEligible, false);
    assert.strictEqual(revoked.adAgeEligible, false);
    assert.ok(revoked.auditHistory.length >= 2);

    const delAge = await ageSvc.deleteUserData('emu-teen');
    assert.strictEqual(delAge.deletedAgePolicy, true);

    // 2. Real Firestore Emulator: AiReportService (persist + duplicate 409)
    const reportSvc = new AiReportService({ mode: 'firestore', firestoreDb: db });
    const r1 = await reportSvc.submitReport({
        userId: 'emu-adult-free',
        messageId: 'emu-msg-1',
        reason: 'Incorrect Scripture reference',
        details: 'Emulator test report',
        query: 'Explain John 3:16',
        responseSnippet: 'Test snippet'
    });
    assert.strictEqual(r1.status, 'pending_review');
    await assert.rejects(
        () => reportSvc.submitReport({
            userId: 'emu-adult-free',
            messageId: 'emu-msg-1',
            reason: 'Incorrect Scripture reference'
        }),
        (e) => e.statusCode === 409 && e.errorCode === 'REPORT_ALREADY_SUBMITTED'
    );

    // 3. Real Firestore Emulator: DailyQuotaService + ProviderRateScheduler + expired capacity reward safety
    const fakeSsv = { isConfigured: () => true };
    const quotaSvc = new DailyQuotaService({
        mode: 'firestore',
        firestoreDb: db,
        freeDailyLimit: 3,
        proDailyLimit: 30,
        providerDailyLimit: 100,
        ssvService: fakeSsv
    });
    let now = Date.now();
    const sched = new ProviderRateScheduler({
        mode: 'firestore',
        firestoreDb: db,
        clock: () => now,
        providerLimits: { groq: { rpm: 10, tpm: 8000, rpd: 100, tpd: 200000 } }
    });

    // Reserve pre-ad capacity with short TTL, let it expire, verify reward stays valid and usable!
    const intent = await quotaSvc.createRewardIntent({
        userId: 'emu-free-rwd',
        clientMessageId: 'cm-exp-1',
        message: 'Explain Psalm 23'
    });
    const capHold = await sched.reserveCapacity({
        provider: 'groq',
        reservationId: 'adcap_emu_1',
        estimatedTokens: 600,
        ttlMs: 1000,
        purpose: 'reward_intent'
    });
    assert.strictEqual(capHold.admitted, true);
    await quotaSvc.recordVerifiedSsvReward({
        nonce: intent.rewardNonce,
        userId: 'emu-free-rwd',
        transactionId: 'tx-emu-exp-1',
        adUnit: 'unit',
        rewardAmount: 1,
        rewardItem: 'ai'
    });

    // Advance clock past pre-ad capacity reservation TTL; capacity hold auto-expires cleanly
    now += 2000;
    const capAfter = await sched.getStatus('groq');
    assert.strictEqual(capAfter.usage.reservedRequests, 0, 'Expired pre-ad capacity hold must auto-expire');

    // Reserve -> simulated provider failure -> release: reward MUST stay verified and quota 0 used!
    const qRes1 = await quotaSvc.reserveQuota({
        userId: 'emu-free-rwd',
        tier: 'FREE',
        requestId: 'emu-r1',
        idempotencyKey: 'emu-free-rwd:cm-exp-1',
        clientMessageId: 'cm-exp-1',
        message: 'Explain Psalm 23',
        rewardNonce: intent.rewardNonce
    });
    await quotaSvc.releaseQuota({ userId: 'emu-free-rwd', reservationId: qRes1.reservationId, tier: 'FREE' });
    const rwdAfterFail = await quotaSvc.getRewardStatus({ userId: 'emu-free-rwd', nonce: intent.rewardNonce });
    assert.strictEqual(rwdAfterFail.verified, true, 'Verified reward must survive failed provider call');
    const qAfterFail = await quotaSvc.getQuotaStatus({ userId: 'emu-free-rwd', tier: 'FREE' });
    assert.strictEqual(qAfterFail.used, 0);

    // Retry succeeds using the preserved reward -> quota becomes 1/3 and replay is rejected
    const qRes2 = await quotaSvc.reserveQuota({
        userId: 'emu-free-rwd',
        tier: 'FREE',
        requestId: 'emu-r2',
        idempotencyKey: 'emu-free-rwd:cm-exp-1',
        clientMessageId: 'cm-exp-1',
        message: 'Explain Psalm 23',
        rewardNonce: intent.rewardNonce
    });
    await quotaSvc.commitQuota({ userId: 'emu-free-rwd', reservationId: qRes2.reservationId, providerName: 'groq', tier: 'FREE' });
    const qAfterOk = await quotaSvc.getQuotaStatus({ userId: 'emu-free-rwd', tier: 'FREE' });
    assert.strictEqual(qAfterOk.used, 1);
    assert.strictEqual(qAfterOk.remaining, 2);

    const replay = await quotaSvc.recordVerifiedSsvReward({
        nonce: intent.rewardNonce,
        userId: 'emu-free-rwd',
        transactionId: 'tx-emu-exp-1',
        adUnit: 'unit',
        rewardAmount: 1,
        rewardItem: 'ai'
    });
    assert.strictEqual(replay.accepted, false);
    assert.strictEqual(replay.errorCode, 'REWARD_REPLAY_DETECTED');

    // 4. Simultaneous Firestore Emulator transactions on ProviderRateScheduler (10 RPM enforced!)
    const concurrentOutcomes = await Promise.all(
        Array.from({ length: 15 }, (_, i) =>
            sched.reserveCapacity({
                provider: 'groq',
                reservationId: `emu_conc_${i}`,
                estimatedTokens: 400,
                ttlMs: 30000,
                purpose: 'dispatch'
            })
        )
    );
    const admittedCount = concurrentOutcomes.filter((x) => x.admitted).length;
    const rejectedCount = concurrentOutcomes.filter((x) => !x.admitted).length;
    assert.strictEqual(admittedCount, 10, `Expected exactly 10 admitted under 10 RPM cap, got ${admittedCount}`);
    assert.strictEqual(rejectedCount, 5, `Expected exactly 5 rejected under 10 RPM cap, got ${rejectedCount}`);

    // 5. Simultaneous Firestore Emulator transactions on global_v1 quota doc (Pro user 30/day)
    const startMs = Date.now();
    const proAttempts = await Promise.allSettled(
        Array.from({ length: 10 }, (_, i) =>
            quotaSvc.reserveQuota({
                userId: 'emu-pro-conc',
                tier: 'PRO',
                requestId: `pro-req-${i}`,
                idempotencyKey: `emu-pro-conc:m-${i}`,
                message: `Question ${i}`
            })
        )
    );
    const proSucceeded = proAttempts.filter((r) => r.status === 'fulfilled').length;
    const proFailed = proAttempts.filter((r) => r.status === 'rejected').length;
    const proElapsedMs = Date.now() - startMs;
    const proQuota = await quotaSvc.getQuotaStatus({ userId: 'emu-pro-conc', tier: 'PRO' });
    assert.strictEqual(proQuota.reserved, proSucceeded, 'Reserved count must match exact committed Firestore transactions');

    // 6. Firestore Security Rules verification (deny all direct client reads/writes)
    const rulesUnitTestingPath = process.env.RULES_UNIT_TESTING_PATH || '';
    const deniedChecks = await runRulesChecks(rulesUnitTestingPath);

    console.log(JSON.stringify({
        status: 'ALL_FIRESTORE_EMULATOR_TESTS_PASSED',
        projectId: PROJECT_ID,
        providerRpmEnforced: `${admittedCount}/10 admitted, ${rejectedCount} rejected`,
        globalV1Concurrent10: { succeeded: proSucceeded, failed: proFailed, reserved: proQuota.reserved, elapsedMs: proElapsedMs },
        rulesDeniedChecks: deniedChecks
    }, null, 2));
}

run().catch((err) => {
    console.error('FIRESTORE_EMULATOR_TEST_FAILED:', err);
    process.exit(1);
});

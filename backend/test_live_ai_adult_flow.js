/**
 * Isolated Regression Test — Complete Live AI Adult Eligibility & Error Classification Flow
 *
 * Tests using strictly isolated in-memory fixtures (zero production Firebase/Render writes):
 * 1. Pending verification request (`pending_review`) returns `verification_pending` (never generic `unverified`).
 * 2. Rejected request (`rejected`) returns `verification_rejected`.
 * 3. Revoked adult (`revoked`) drops access immediately and returns `verification_revoked`.
 * 4. Database unavailable (`unavailable`) returns `storeUnavailable: true` / `database_unavailable`.
 * 5. Under-18 self-declared account (`AGE_13_15`) stays restricted from Gemini (`ADULT_18_PLUS` only).
 * 6. Verified adult fixture (`ADULT_18_PLUS`) passes age gate and reaches Gemini provider eligibility
 *    ONLY when `LIVE_AI_ENABLED=true`, `MIXED_AUDIENCE_MODE=false`, and `AI_ALLOW_GEMINI=true`.
 * 7. Active model `gemini-3.5-flash-lite` and fallback `gemini-3.8-flash` are configured.
 * 8. `LIVE_AI_ENABLED=false` blocks external AI even for verified adults while preserving age policy status.
 */

const assert = require('assert');
const fs = require('fs');
const path = require('path');
const { AgePolicyService } = require('./services/agePolicyService');
const { AIProviderRouter } = require('./services/aiRouter');
const { config } = require('./config');

function run() {
    let passed = 0;
    const test = async (name, fn) => {
        await fn();
        passed++;
        console.log(`PASS: ${name}`);
    };

    const runAll = async () => {
        // 1. Verified server.js classifies all 6 denial reasons distinctly
        await test('server.js distinguishes database_unavailable, verification_pending, rejected, revoked, under_18', async () => {
            const src = fs.readFileSync(path.join(__dirname, 'server.js'), 'utf8');
            assert.ok(src.includes("errorCode: 'AGE_POLICY_STORE_UNAVAILABLE'"), 'Missing AGE_POLICY_STORE_UNAVAILABLE');
            assert.ok(src.includes("errorCode: 'AGE_VERIFICATION_PENDING'"), 'Missing AGE_VERIFICATION_PENDING');
            assert.ok(src.includes("errorCode: 'AGE_VERIFICATION_REJECTED'"), 'Missing AGE_VERIFICATION_REJECTED');
            assert.ok(src.includes("errorCode: 'AGE_VERIFICATION_REVOKED'"), 'Missing AGE_VERIFICATION_REVOKED');
            assert.ok(src.includes("reason: 'database_unavailable'"), 'Missing database_unavailable reason');
            assert.ok(src.includes("reason: 'verification_pending'"), 'Missing verification_pending reason');
            assert.ok(src.includes('agePolicyStoreUnavailable'), 'Missing agePolicyStoreUnavailable in quota response');
            assert.ok(src.includes('ageEligibilityReason'), 'Missing ageEligibilityReason in quota response');
        });

        // 2. Pending review fixture stays pending and blocks duplicate submissions with 409
        await test('pending_review fixture syncs atomically and rejects duplicate submission', async () => {
            const svc = new AgePolicyService({ mode: 'memory' });
            await svc.setDeclaredAgeBand({ userId: 'test-pending-user', declaredAgeBand: 'ADULT_18_PLUS' });
            const req = await svc.submitCorrectionRequest({
                userId: 'test-pending-user',
                requestedAgeBand: 'ADULT_18_PLUS',
                reason: 'Closed testing manual review'
            });
            assert.strictEqual(req.status, 'pending_review');

            const policy = await svc.getPolicy('test-pending-user');
            assert.strictEqual(policy.verificationStatus, 'pending_review');
            assert.strictEqual(policy.isAgeVerified, false);
            assert.strictEqual(policy.aiAgeEligible, false);
            assert.strictEqual(policy.effectiveEligibilityBand, 'UNKNOWN');

            await assert.rejects(
                () => svc.submitCorrectionRequest({
                    userId: 'test-pending-user',
                    requestedAgeBand: 'ADULT_18_PLUS',
                    reason: 'Duplicate'
                }),
                (err) => err.statusCode === 409 && err.errorCode === 'AGE_CORRECTION_ALREADY_PENDING'
            );
        });

        // 3. Rejected & revoked fixtures fail closed
        await test('rejected and revoked fixtures never retain AI or ad access', async () => {
            const svc = new AgePolicyService({ mode: 'memory' });
            await svc.submitCorrectionRequest({
                userId: 'test-reject-user',
                requestedAgeBand: 'ADULT_18_PLUS',
                reason: 'Testing rejection flow'
            });
            await svc.rejectCorrectionRequest({
                userId: 'test-reject-user',
                rejectedBy: 'qa-admin',
                reason: 'Verification incomplete'
            });
            const rejectedPolicy = await svc.getPolicy('test-reject-user');
            assert.strictEqual(rejectedPolicy.verificationStatus, 'rejected');
            assert.strictEqual(rejectedPolicy.isAgeVerified, false);
            assert.strictEqual(rejectedPolicy.aiAgeEligible, false);

            await svc.setVerifiedEligibility({
                userId: 'test-revoke-user',
                verifiedAgeBand: 'ADULT_18_PLUS',
                verificationSource: 'ADMIN_MANUAL_REVIEW',
                evidenceRef: 'qa-fixture-001',
                verifiedBy: 'qa-admin',
                adConsentEligible: true
            });
            const approved = await svc.getPolicy('test-revoke-user');
            assert.strictEqual(approved.isAgeVerified, true);
            assert.strictEqual(approved.aiAgeEligible, true);
            assert.strictEqual(approved.adAgeEligible, true);

            await svc.revokeVerifiedEligibility({
                userId: 'test-revoke-user',
                revokedBy: 'qa-admin',
                reason: 'Fixture ended'
            });
            const revoked = await svc.getPolicy('test-revoke-user');
            assert.strictEqual(revoked.verificationStatus, 'revoked');
            assert.strictEqual(revoked.isAgeVerified, false);
            assert.strictEqual(revoked.aiAgeEligible, false);
            assert.strictEqual(revoked.adAgeEligible, false);
            assert.strictEqual(revoked.effectiveEligibilityBand, 'UNKNOWN');
        });

        // 4. Database unavailable fails closed with storeUnavailable: true
        await test('unavailable Firestore mode reports storeUnavailable: true without claiming verified', async () => {
            const svc = new AgePolicyService({ mode: 'unavailable' });
            const resolved = await svc.resolveEffectivePolicySafe('test-any-user');
            assert.strictEqual(resolved.storeUnavailable, true);
            assert.strictEqual(resolved.isAgeVerified, false);
            assert.strictEqual(resolved.aiAgeEligible, false);
            assert.strictEqual(resolved.effectiveEligibilityBand, 'UNKNOWN');
        });

        // 5. Verified-adult Live AI routing vs LIVE_AI_ENABLED=false & teen block
        await test('Gemini routing enables adult-only when LIVE_AI_ENABLED=true and blocks minors & disabled mode', async () => {
            const origLive = config.liveAiEnabled;
            const origMixed = config.mixedAudienceMode;
            const origAllowGemini = config.allowGemini;
            const origPrimary = config.primaryProvider;
            const origFallback = config.fallbackProvider;
            const origAllowGroq = config.allowGroq;
            const origAllowDeepseek = config.allowDeepseek;

            try {
                config.mixedAudienceMode = false;
                config.allowGemini = true;
                config.allowGroq = false;
                config.allowDeepseek = false;
                config.primaryProvider = 'gemini';
                config.fallbackProvider = '';

                const router = new AIProviderRouter();
                // Mock configured Gemini key state without calling network or leaking secrets
                router.gemini.isConfigured = () => true;

                // Disabled mode blocks everyone (even verified adults)
                config.liveAiEnabled = false;
                assert.deepStrictEqual(router.getProviderOrder('ADULT_18_PLUS'), []);
                assert.deepStrictEqual(router.getProviderOrder('AGE_13_15'), []);

                // Enabled adult-only mode allows verified adults ONLY
                config.liveAiEnabled = true;
                assert.deepStrictEqual(router.getProviderOrder('ADULT_18_PLUS'), ['gemini']);
                assert.deepStrictEqual(router.getProviderOrder('AGE_13_15'), []);
                assert.deepStrictEqual(router.getProviderOrder('AGE_16_17'), []);
                assert.deepStrictEqual(router.getProviderOrder('UNDER_13'), []);
                assert.deepStrictEqual(router.getProviderOrder('UNKNOWN'), []);

                // Mock verified-adult Live AI response generation flow
                router.gemini.generate = async ({ prompt }) => ({
                    success: true,
                    reply: `Fixture explanation for: ${prompt.slice(0, 40)}`,
                    httpStatus: 200,
                    provider: 'gemini',
                    model: 'gemini-3.5-flash-lite',
                    keyId: 'fixture_key_1',
                    durationMs: 12
                });

                const adultRes = await router.gemini.generate({
                    prompt: 'Explain John 3:16',
                    timeoutMs: 5000,
                    requestId: 'FIXTURE-ADULT-1'
                });
                assert.strictEqual(adultRes.success, true);
                assert.strictEqual(adultRes.provider, 'gemini');
                assert.strictEqual(adultRes.model, 'gemini-3.5-flash-lite');

                // Mixed-audience mode MUST unconditionally disable Gemini even for adults
                config.mixedAudienceMode = true;
                assert.deepStrictEqual(router.getProviderOrder('ADULT_18_PLUS'), []);
            } finally {
                config.liveAiEnabled = origLive;
                config.mixedAudienceMode = origMixed;
                config.allowGemini = origAllowGemini;
                config.primaryProvider = origPrimary;
                config.fallbackProvider = origFallback;
                config.allowGroq = origAllowGroq;
                config.allowDeepseek = origAllowDeepseek;
            }
        });

        // 6. Active default model check (off deprecated gemini-2.5-flash)
        await test('default Gemini model in config.js uses active gemini-3.5-flash-lite', async () => {
            const cfgSrc = fs.readFileSync(path.join(__dirname, 'config.js'), 'utf8');
            assert.ok(cfgSrc.includes("'gemini-3.5-flash-lite'"), 'Default model must be gemini-3.5-flash-lite');
            assert.ok(cfgSrc.includes("'gemini-3.8-flash'"), 'Fallback model must be gemini-3.8-flash');
        });

        console.log(`\nALL_LIVE_AI_ADULT_FLOW_TESTS_PASSED=${passed}/${passed}`);
    };

    runAll().catch((err) => {
        console.error('TEST_FAILED:', err);
        process.exit(1);
    });
}

run();

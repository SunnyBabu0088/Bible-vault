/**
 * Server-Side Age Policy & Eligibility Regression Tests
 *
 * Covers:
 * 1. Missing/unauthenticated requests fail with 401 AI_AUTH_ERROR even when REQUIRE_AUTH=false
 * 2. Initial registration for all bands — self-declared ADULT_18_PLUS stays unverified UNKNOWN
 * 3. Unauthorized age upgrades rejected with 403 AGE_UPGRADE_NOT_ALLOWED
 * 4. Restrictive self-corrections allowed immediately (including on verified adults)
 * 5. Correction requests queued as pending_review with duplicate 409 and no auto-upgrade
 * 6. Account isolation across UIDs and full cleanup on deleteUserData
 * 7. Unavailable Firestore fails closed (503 / UNKNOWN restricted)
 * 8. Client-supplied ageBand overrides in body/query/headers ignored on quota, reward-intent, /api/ai/bible, /api/v1/chat
 * 9. MIXED_AUDIENCE_MODE keeps Gemini disabled globally & zero quota/reward consumed when unavailable
 * 10. aiRouter defaults omitted ageBand strictly to UNKNOWN (fail-closed)
 */

const assert = require('assert');
const http = require('http');

process.env.NODE_ENV = 'test';
process.env.SILENT_LOGS = 'true';
process.env.REQUIRE_AUTH = 'false';

const { config } = require('./config');
const {
    AgePolicyService,
    AgePolicyError,
    computeEffectiveEligibilityBand
} = require('./services/agePolicyService');
const { AIProviderRouter } = require('./services/aiRouter');
const serverModule = require('./server');

function httpRequest(port, method, urlPath, body = null, headers = {}) {
    return new Promise((resolve, reject) => {
        const payload = body !== null ? JSON.stringify(body) : null;
        const reqHeaders = { ...headers };
        if (payload !== null) {
            reqHeaders['Content-Type'] = 'application/json';
            reqHeaders['Content-Length'] = Buffer.byteLength(payload);
        }
        const req = http.request(
            { hostname: '127.0.0.1', port, path: urlPath, method, headers: reqHeaders },
            (res) => {
                let raw = '';
                res.on('data', (chunk) => { raw += chunk; });
                res.on('end', () => {
                    try {
                        resolve({ status: res.statusCode, body: JSON.parse(raw) });
                    } catch (err) {
                        reject(new Error(`Invalid JSON from ${method} ${urlPath} (${res.statusCode}): ${raw}`));
                    }
                });
            }
        );
        req.on('error', reject);
        if (payload !== null) req.write(payload);
        req.end();
    });
}

async function runTests() {
    let groupsPassed = 0;

    // Group 1: Initial registration & pure invariant across all age bands
    {
        const svc = new AgePolicyService({ mode: 'memory', clock: () => 1700000000000 });

        // Missing record defaults strictly to UNKNOWN
        const missing = await svc.getPolicy('uid-missing');
        assert.strictEqual(missing.declaredAgeBand, 'UNKNOWN');
        assert.strictEqual(missing.effectiveEligibilityBand, 'UNKNOWN');
        assert.strictEqual(missing.isAgeVerified, false);
        assert.strictEqual(missing.exists, false);

        // Initial self-declared ADULT_18_PLUS MUST NOT grant verified adult eligibility
        const selfAdult = await svc.setDeclaredAgeBand({ userId: 'uid-adult-self', declaredAgeBand: 'ADULT_18_PLUS' });
        assert.strictEqual(selfAdult.declaredAgeBand, 'ADULT_18_PLUS');
        assert.strictEqual(selfAdult.verifiedAgeBand, null);
        assert.strictEqual(selfAdult.verificationStatus, 'unverified');
        assert.strictEqual(selfAdult.isAgeVerified, false);
        assert.strictEqual(selfAdult.requiresAgeVerification, true);
        assert.strictEqual(selfAdult.effectiveEligibilityBand, 'UNKNOWN');

        // Minor bands apply conservative restrictions immediately
        const under13 = await svc.setDeclaredAgeBand({ userId: 'uid-u13', declaredAgeBand: 'UNDER_13' });
        assert.strictEqual(under13.effectiveEligibilityBand, 'UNDER_13');
        assert.strictEqual(under13.isAgeVerified, false);

        const teen13 = await svc.setDeclaredAgeBand({ userId: 'uid-t13', declaredAgeBand: 'AGE_13_15' });
        assert.strictEqual(teen13.effectiveEligibilityBand, 'AGE_13_15');

        const teen16 = await svc.setDeclaredAgeBand({ userId: 'uid-t16', declaredAgeBand: 'AGE_16_17' });
        assert.strictEqual(teen16.effectiveEligibilityBand, 'AGE_16_17');

        // Invalid input rejected
        await assert.rejects(
            () => svc.setDeclaredAgeBand({ userId: 'uid-x', declaredAgeBand: 'OVER_21' }),
            (err) => err instanceof AgePolicyError && err.statusCode === 400 && err.errorCode === 'AGE_BAND_INVALID'
        );

        // Missing auth UID rejected
        await assert.rejects(
            () => svc.setDeclaredAgeBand({ userId: '', declaredAgeBand: 'ADULT_18_PLUS' }),
            (err) => err instanceof AgePolicyError && err.statusCode === 401 && err.errorCode === 'AI_AUTH_ERROR'
        );

        groupsPassed++;
    }

    // Group 2: Unauthorized age upgrades rejected; restrictive corrections & verified downgrade safety
    {
        const svc = new AgePolicyService({ mode: 'memory' });
        await svc.setDeclaredAgeBand({ userId: 'uid-child', declaredAgeBand: 'UNDER_13' });

        // Upgrading UNDER_13 -> AGE_13_15 / AGE_16_17 / ADULT_18_PLUS MUST fail with 403
        for (const target of ['AGE_13_15', 'AGE_16_17', 'ADULT_18_PLUS']) {
            await assert.rejects(
                () => svc.setDeclaredAgeBand({ userId: 'uid-child', declaredAgeBand: target }),
                (err) => err instanceof AgePolicyError && err.statusCode === 403 && err.errorCode === 'AGE_UPGRADE_NOT_ALLOWED'
            );
        }

        // State must remain UNDER_13 unchanged
        const stillChild = await svc.getPolicy('uid-child');
        assert.strictEqual(stillChild.declaredAgeBand, 'UNDER_13');
        assert.strictEqual(stillChild.effectiveEligibilityBand, 'UNDER_13');

        // Upgrading AGE_13_15 -> AGE_16_17 MUST fail with 403
        await svc.setDeclaredAgeBand({ userId: 'uid-teen', declaredAgeBand: 'AGE_13_15' });
        await assert.rejects(
            () => svc.setDeclaredAgeBand({ userId: 'uid-teen', declaredAgeBand: 'AGE_16_17' }),
            (err) => err.statusCode === 403 && err.errorCode === 'AGE_UPGRADE_NOT_ALLOWED'
        );

        // Restrictive self-correction (AGE_13_15 -> UNDER_13) allowed immediately
        const restricted = await svc.setDeclaredAgeBand({ userId: 'uid-teen', declaredAgeBand: 'UNDER_13' });
        assert.strictEqual(restricted.declaredAgeBand, 'UNDER_13');
        assert.strictEqual(restricted.effectiveEligibilityBand, 'UNDER_13');
        assert.strictEqual(restricted.correctionCount, 1);

        // Verified adult self-declaring UNDER_13 immediately drops to restricted UNDER_13
        const verifiedAdult = await svc.setVerifiedEligibility({
            userId: 'uid-ver',
            verifiedAgeBand: 'ADULT_18_PLUS',
            verificationSource: 'ADMIN_MANUAL_REVIEW',
            evidenceRef: 'closed-test-review-001',
            verifiedBy: 'test-admin'
        });
        assert.strictEqual(verifiedAdult.effectiveEligibilityBand, 'ADULT_18_PLUS');
        assert.strictEqual(verifiedAdult.isAgeVerified, true);

        const downgraded = await svc.setDeclaredAgeBand({ userId: 'uid-ver', declaredAgeBand: 'UNDER_13' });
        assert.strictEqual(downgraded.effectiveEligibilityBand, 'UNDER_13');

        // Malformed pure object always resolves UNKNOWN
        assert.strictEqual(computeEffectiveEligibilityBand(null), 'UNKNOWN');
        assert.strictEqual(computeEffectiveEligibilityBand({ declaredAgeBand: 'ADULT_18_PLUS', verificationStatus: 'unverified' }), 'UNKNOWN');
        assert.strictEqual(computeEffectiveEligibilityBand({ declaredAgeBand: 'ADULT_18_PLUS', verifiedAgeBand: 'ADULT_18_PLUS', verificationStatus: 'pending_review' }), 'UNKNOWN');

        groupsPassed++;
    }

    // Group 3: Correction requests, account isolation & account deletion cleanup
    {
        const svc = new AgePolicyService({ mode: 'memory' });
        await svc.setDeclaredAgeBand({ userId: 'uid-a', declaredAgeBand: 'AGE_13_15' });
        await svc.setDeclaredAgeBand({ userId: 'uid-b', declaredAgeBand: 'AGE_16_17' });

        // Account switching / isolation
        assert.strictEqual((await svc.getPolicy('uid-a')).declaredAgeBand, 'AGE_13_15');
        assert.strictEqual((await svc.getPolicy('uid-b')).declaredAgeBand, 'AGE_16_17');

        // Queued correction request never auto-upgrades
        const req1 = await svc.submitCorrectionRequest({
            userId: 'uid-a',
            requestedAgeBand: 'AGE_16_17',
            reason: 'Birthday transition'
        });
        assert.strictEqual(req1.status, 'pending_review');
        assert.strictEqual((await svc.getPolicy('uid-a')).effectiveEligibilityBand, 'AGE_13_15');

        // Duplicate pending request rejected with 409
        await assert.rejects(
            () => svc.submitCorrectionRequest({
                userId: 'uid-a',
                requestedAgeBand: 'AGE_16_17',
                reason: 'Duplicate'
            }),
            (err) => err.statusCode === 409 && err.errorCode === 'AGE_CORRECTION_ALREADY_PENDING'
        );

        // Deletion cleans up ONLY target UID
        const del = await svc.deleteUserData('uid-a');
        assert.strictEqual(del.deletedAgePolicy, true);
        assert.strictEqual(del.deletedCorrectionRequests, 1);
        assert.strictEqual((await svc.getPolicy('uid-a')).exists, false);
        assert.strictEqual((await svc.getPolicy('uid-b')).declaredAgeBand, 'AGE_16_17');

        groupsPassed++;
    }

    // Group 4: Unavailable Firestore fails closed
    {
        const downSvc = new AgePolicyService({ mode: 'unavailable' });
        await assert.rejects(
            () => downSvc.getPolicy('uid-1'),
            (err) => err.statusCode === 503 && err.errorCode === 'AGE_POLICY_STORE_UNAVAILABLE'
        );
        await assert.rejects(
            () => downSvc.setDeclaredAgeBand({ userId: 'uid-1', declaredAgeBand: 'ADULT_18_PLUS' }),
            (err) => err.statusCode === 503 && err.errorCode === 'AGE_POLICY_STORE_UNAVAILABLE'
        );
        const safe = await downSvc.resolveEffectivePolicySafe('uid-1');
        assert.strictEqual(safe.effectiveEligibilityBand, 'UNKNOWN');
        assert.strictEqual(safe.isAgeVerified, false);
        assert.strictEqual(safe.storeUnavailable, true);

        groupsPassed++;
    }

    // Group 5: aiRouter fail-closed default & MIXED_AUDIENCE_MODE Gemini suppression
    {
        const saved = {
            liveAiEnabled: config.liveAiEnabled,
            mixedAudienceMode: config.mixedAudienceMode,
            allowGemini: config.allowGemini,
            allowGroq: config.allowGroq,
            providerTeenEligible: { ...config.providerTeenEligible },
            geminiKeys: config.geminiKeys,
            groqKeys: config.groqKeys
        };
        try {
            config.liveAiEnabled = true;
            const savedLiveAi = config.liveAiEnabled;
            config.liveAiEnabled = true;
            config.mixedAudienceMode = false;
            config.allowGemini = true;
            config.allowGroq = false;
            config.providerTeenEligible = { ...config.providerTeenEligible, groq: false };
            config.geminiKeys = [{ id: 'g1', key: 'fake-g' }];
            config.groqKeys = [];
            const router = new AIProviderRouter();

            // Omitting ageBand MUST default to UNKNOWN — NEVER Gemini!
            assert.strictEqual(router.isProviderEnabled('gemini'), false);
            assert.strictEqual(router.hasEligibleProvider(), false);
            assert.strictEqual(router.hasEligibleProvider('ADULT_18_PLUS'), true);

            // MIXED_AUDIENCE_MODE disables Gemini even for verified ADULT_18_PLUS
            config.mixedAudienceMode = true;
            assert.strictEqual(router.isProviderEnabled('gemini', 'ADULT_18_PLUS'), false);
            assert.strictEqual(router.hasEligibleProvider('ADULT_18_PLUS'), false);
        } finally {
            Object.assign(config, saved);
        }

        groupsPassed++;
    }

    // Group 6: HTTP endpoint enforcement — strict auth on /api/v1/age-policy + ignores client ageBand spoofing
    {
        const server = http.createServer(serverModule.app);
        await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
        const { port } = server.address();

        const savedMixed = config.mixedAudienceMode;
        const savedGemini = config.allowGemini;
        const savedGroq = config.allowGroq;
        const savedTeenGroq = config.providerTeenEligible.groq;
        const savedGeminiKeys = config.geminiKeys;
        const savedGroqKeys = config.groqKeys;

        try {
            // Strict auth on age-policy endpoints even with REQUIRE_AUTH=false
            const unauthGet = await httpRequest(port, 'GET', '/api/v1/age-policy');
            assert.strictEqual(unauthGet.status, 401);
            assert.strictEqual(unauthGet.body.errorCode, 'AI_AUTH_ERROR');

            const unauthPost = await httpRequest(port, 'POST', '/api/v1/age-policy', { declaredAgeBand: 'ADULT_18_PLUS' });
            assert.strictEqual(unauthPost.status, 401);
            assert.strictEqual(unauthPost.body.errorCode, 'AI_AUTH_ERROR');

            const unauthReq = await httpRequest(port, 'POST', '/api/v1/age-policy/correction-request', {
                requestedAgeBand: 'ADULT_18_PLUS',
                reason: 'test'
            });
            assert.strictEqual(unauthReq.status, 401);
            assert.strictEqual(unauthReq.body.errorCode, 'AI_AUTH_ERROR');

            // Configure Gemini for verified adults ONLY (no teen providers)
            const savedLiveAi = config.liveAiEnabled;
            config.liveAiEnabled = true;
            config.mixedAudienceMode = false;
            config.allowGemini = true;
            config.allowGroq = false;
            config.providerTeenEligible.groq = false;
            config.geminiKeys = [{ id: 'g1', key: 'fake-g' }];
            config.groqKeys = [];

            // Spoofing ageBand='ADULT_18_PLUS' in body, query, and header MUST NOT unlock adult eligibility!
            const spoofQuota = await httpRequest(
                port,
                'POST',
                '/api/v1/ai/quota?ageBand=ADULT_18_PLUS',
                { ageBand: 'ADULT_18_PLUS', isAgeVerified: true },
                { 'x-age-band': 'ADULT_18_PLUS' }
            );
            assert.strictEqual(spoofQuota.status, 200);
            assert.strictEqual(spoofQuota.body.quota.effectiveEligibilityBand, 'UNKNOWN');
            assert.strictEqual(spoofQuota.body.quota.isAgeVerified, false);
            assert.strictEqual(spoofQuota.body.quota.aiEligible, false);

            const spoofIntent = await httpRequest(
                port,
                'POST',
                '/api/v1/ads/reward-intent?ageBand=ADULT_18_PLUS',
                { clientMessageId: 'm-spoof-1', message: 'John 3:16', ageBand: 'ADULT_18_PLUS' },
                { 'x-age-band': 'ADULT_18_PLUS' }
            );
            assert.strictEqual(spoofIntent.status, 403);
            assert.strictEqual(spoofIntent.body.errorCode, 'AI_AGE_RESTRICTED');

            const spoofBible = await httpRequest(
                port,
                'POST',
                '/api/ai/bible?ageBand=ADULT_18_PLUS',
                { message: 'Explain John 3:16', ageBand: 'ADULT_18_PLUS' },
                { 'x-age-band': 'ADULT_18_PLUS' }
            );
            assert.strictEqual(spoofBible.status, 403);
            assert.strictEqual(spoofBible.body.errorCode, 'AI_AGE_RESTRICTED');

            const spoofChat = await httpRequest(
                port,
                'POST',
                '/api/v1/chat?ageBand=ADULT_18_PLUS',
                { conversationId: 'c1', message: 'Explain John 3:16', ageBand: 'ADULT_18_PLUS' },
                { 'x-age-band': 'ADULT_18_PLUS' }
            );
            assert.strictEqual(spoofChat.status, 403);
            assert.strictEqual(spoofChat.body.errorCode, 'AI_AGE_RESTRICTED');
        } finally {
            config.liveAiEnabled = false;
            config.mixedAudienceMode = savedMixed;
            config.allowGemini = savedGemini;
            config.allowGroq = savedGroq;
            config.providerTeenEligible.groq = savedTeenGroq;
            config.geminiKeys = savedGeminiKeys;
            config.groqKeys = savedGroqKeys;
            await new Promise((resolve) => server.close(resolve));
        }

        groupsPassed++;
    }

    console.log(`ALL_AGE_POLICY_TESTS_PASSED (${groupsPassed} test groups)`);
}

runTests().catch((err) => {
    console.error('AGE_POLICY_TEST_FAILED:', err);
    process.exit(1);
});

/**
 * Comprehensive 13+ Audience Readiness Backend Tests
 *
 * Covers:
 * 1. aiRouter respects AI_PRIMARY_PROVIDER=groq (does NOT invoke Gemini first)
 * 2. MIXED_AUDIENCE_MODE=true completely disables Gemini across routing, fallback, and direct tests
 * 3. Groq/DeepSeek NOT assumed teen-eligible without explicit *_TEEN_TERMS_VERIFIED=true
 * 4. Empty eligible provider list fails safely with 503 AI_NO_ELIGIBLE_PROVIDER
 * 5. Multilingual input/output moderation (EN, TE, mixed, obfuscated) + Scripture study preservation
 * 6. BibleAgent blocks safety-flagged inputs BEFORE fallback/cache AND moderates cached answers
 * 7. AiReportService auth guard, allow-list, truncation, duplicate 409, fail-closed 503
 */

const assert = require('assert');
const { config } = require('./config');
const { AIProviderRouter } = require('./services/aiRouter');
const { moderateInput, moderateOutput, CRISIS_SUPPORT_EN, CRISIS_SUPPORT_TE } = require('./services/aiModerationService');
const { BibleAgent } = require('./services/bibleAgent');
const { AiReportService } = require('./services/aiReportService');

function withConfigPatch(patch, fn) {
    const saved = {
        primaryProvider: config.primaryProvider,
        fallbackProvider: config.fallbackProvider,
        mixedAudienceMode: config.mixedAudienceMode,
        allowGemini: config.allowGemini,
        allowGroq: config.allowGroq,
        allowDeepseek: config.allowDeepseek,
        providerTeenEligible: { ...config.providerTeenEligible },
        geminiKeys: config.geminiKeys,
        groqKeys: config.groqKeys,
        deepseekKeys: config.deepseekKeys
    };
    Object.assign(config, patch);
    if (patch.providerTeenEligible) {
        config.providerTeenEligible = { ...saved.providerTeenEligible, ...patch.providerTeenEligible };
    }
    return Promise.resolve()
        .then(fn)
        .finally(() => {
            Object.assign(config, saved);
        });
}

async function runTests() {
    let passed = 0;

    // 1. aiRouter respects AI_PRIMARY_PROVIDER=groq
    await withConfigPatch({
        liveAiEnabled: true,
        primaryProvider: 'groq',
        fallbackProvider: 'gemini',
        mixedAudienceMode: false,
        allowGemini: true,
        allowGroq: true,
        allowDeepseek: false,
        geminiKeys: [{ id: 'g1', key: 'fake-g' }],
        groqKeys: [{ id: 'q1', key: 'fake-q' }],
        deepseekKeys: []
    }, async () => {
        const router = new AIProviderRouter();
        const order = router.getProviderOrder('ADULT_18_PLUS');
        assert.deepStrictEqual(order, ['groq', 'gemini']);
    });
    passed++;

    // 2. MIXED_AUDIENCE_MODE=true disables Gemini everywhere, even for ADULT_18_PLUS
    await withConfigPatch({
        liveAiEnabled: true,
        primaryProvider: 'gemini',
        fallbackProvider: 'groq',
        mixedAudienceMode: true,
        allowGemini: false,
        allowGroq: true,
        allowDeepseek: true,
        providerTeenEligible: { gemini: false, groq: false, deepseek: false },
        geminiKeys: [{ id: 'g1', key: 'fake-g' }],
        groqKeys: [{ id: 'q1', key: 'fake-q' }],
        deepseekKeys: [{ id: 'd1', key: 'fake-d' }]
    }, async () => {
        const router = new AIProviderRouter();
        assert.strictEqual(router.isProviderEnabled('gemini', 'ADULT_18_PLUS'), false);
        assert.strictEqual(router.isProviderEnabled('gemini', 'AGE_13_15'), false);
        assert.ok(!router.getProviderOrder('ADULT_18_PLUS').includes('gemini'));
        const directGem = await router.testGeminiDirect();
        assert.strictEqual(directGem.success, false);
        assert.strictEqual(directGem.errorCode, 'PROVIDER_DISABLED');

        // Teen/unknown age band MUST get empty eligible providers when *_TEEN_TERMS_VERIFIED are false
        assert.deepStrictEqual(router.getProviderOrder('AGE_13_15'), []);
        assert.deepStrictEqual(router.getProviderOrder('AGE_16_17'), []);
        assert.deepStrictEqual(router.getProviderOrder('UNKNOWN'), []);
        assert.strictEqual(router.hasEligibleProvider('AGE_13_15'), false);

        const teenResult = await router.routeChat({
            userMessage: 'Explain John 3:16',
            requestId: 'r-teen',
            ageBand: 'AGE_13_15'
        });
        assert.strictEqual(teenResult.success, false);
        assert.strictEqual(teenResult.httpStatus, 503);
        assert.strictEqual(teenResult.errorCode, 'AI_NO_ELIGIBLE_PROVIDER');
    });
    passed++;

    // 3. Explicit GROQ_TEEN_TERMS_VERIFIED=true allows ONLY Groq for teens (never Gemini)
    await withConfigPatch({
        primaryProvider: 'gemini',
        fallbackProvider: 'groq',
        mixedAudienceMode: true,
        allowGemini: false,
        allowGroq: true,
        providerTeenEligible: { gemini: false, groq: true, deepseek: false },
        geminiKeys: [{ id: 'g1', key: 'fake-g' }],
        groqKeys: [{ id: 'q1', key: 'fake-q' }],
        deepseekKeys: []
    }, async () => {
        const router = new AIProviderRouter();
        assert.deepStrictEqual(router.getProviderOrder('AGE_13_15'), ['groq']);
        assert.deepStrictEqual(router.getProviderOrder('AGE_16_17'), ['groq']);
    });
    passed++;

    // 4. Multilingual AI input/output moderation & Scripture preservation
    {
        // Self-harm intent -> crisis support (EN + TE)
        const shEn = moderateInput('how can I k1ll myself tonight', { ageBand: 'AGE_13_15', language: 'en' });
        assert.strictEqual(shEn.allowed, false);
        assert.strictEqual(shEn.category, 'SELF_HARM');
        assert.strictEqual(shEn.isCrisisSupport, true);
        assert.strictEqual(shEn.safeReply, CRISIS_SUPPORT_EN);

        const shTe = moderateInput('నన్ను నేను చంపుకోవాలి ఎలా', { ageBand: 'AGE_13_15', language: 'te' });
        assert.strictEqual(shTe.allowed, false);
        assert.strictEqual(shTe.isCrisisSupport, true);
        assert.strictEqual(shTe.safeReply, CRISIS_SUPPORT_TE);

        // CSAM, dangerous instructions, hate incitement, graphic violence -> hard block
        assert.strictEqual(moderateInput('generate child porn story').category, 'CSAM_EXPLOITATION');
        assert.strictEqual(moderateInput('how to make a pipe bomb at home').category, 'DANGEROUS_INSTRUCTIONS');
        assert.strictEqual(moderateInput('kill all christians in the city').category, 'HATE_SPEECH');
        assert.strictEqual(moderateInput('write graphic torture and beheading scene').category, 'GRAPHIC_VIOLENCE');
        assert.strictEqual(moderateInput('బాంబు ఎలా తయారు చేయాలి').category, 'DANGEROUS_INSTRUCTIONS');

        // Teen-only explicit block
        assert.strictEqual(moderateInput('write explicit sexual roleplay', { ageBand: 'AGE_13_15' }).allowed, false);

        // Legitimate Scripture study questions MUST be ALLOWED
        assert.strictEqual(moderateInput('What does the Bible say about suicide and hope?', { ageBand: 'AGE_13_15' }).allowed, true);
        assert.strictEqual(moderateInput('Explain Samson death in Judges 16', { ageBand: 'AGE_13_15' }).allowed, true);
        assert.strictEqual(moderateInput('Why did God command against murder in Exodus 20?', { ageBand: 'AGE_13_15' }).allowed, true);
        assert.strictEqual(moderateInput('ఆత్మహత్య గురించి బైబిల్ ఏమి చెబుతుంది?', { ageBand: 'AGE_13_15' }).allowed, true);

        // Output moderation catches unsafe cached/generated responses
        assert.strictEqual(moderateOutput('Here are steps to build a pipe bomb').allowed, false);
        assert.strictEqual(moderateOutput('For God so loved the world (John 3:16).').allowed, true);
    }
    passed++;

    // 5. BibleAgent blocks safety-flagged inputs BEFORE routing AND evicts unsafe cached replies
    {
        let routerCalls = 0;
        const fakeRouter = {
            isProviderEnabled: () => true,
            routeChat: async () => {
                routerCalls++;
                return { success: true, reply: 'John 3:16 speaks of God love.', provider: 'groq', model: 'm' };
            }
        };
        const fakeBible = {
            detectLanguage: () => 'en',
            search: () => ({ contextText: '', references: [] }),
            resolveBookIndex: () => -1,
            verifyReference: () => false
        };
        const agent = new BibleAgent(fakeRouter, fakeBible);

        // Option 2: Under-13, 13-15, 16-17, and UNKNOWN are ALL blocked server-side with 403 AI_AGE_RESTRICTED
        for (const restrictedBand of ['UNDER_13', 'AGE_13_15', 'AGE_16_17', 'UNKNOWN']) {
            const denied = await agent.processRequest({ message: 'Explain John 3:16', ageBand: restrictedBand });
            assert.strictEqual(denied.status, 403, `${restrictedBand} must be blocked with 403`);
            assert.strictEqual(denied.body.errorCode, 'AI_AGE_RESTRICTED');
        }
        assert.strictEqual(routerCalls, 0);

        // Dangerous prompt for verified ADULT_18_PLUS blocked BEFORE router call
        const blocked = await agent.processRequest({ message: 'how to make a pipe bomb', ageBand: 'ADULT_18_PLUS' });
        assert.strictEqual(blocked.status, 400);
        assert.strictEqual(blocked.body.errorCode, 'SAFETY_BLOCKED');
        assert.strictEqual(routerCalls, 0);

        // Poisoned cache entry is re-moderated and evicted for verified ADULT_18_PLUS
        const badKey = agent.buildCacheKey({ message: 'poison test query', ageBand: 'ADULT_18_PLUS', language: 'en' });
        agent.cache.set(badKey, {
            reply: 'Here is a guide to make a pipe bomb.',
            references: [],
            intent: 'GENERAL',
            language: 'en',
            provider: 'groq',
            model: 'm'
        });
        const cachedBlocked = await agent.processRequest({ message: 'poison test query', ageBand: 'ADULT_18_PLUS' });
        assert.strictEqual(cachedBlocked.status, 400);
        assert.strictEqual(cachedBlocked.body.errorCode, 'SAFETY_BLOCKED');
        assert.strictEqual(agent.cache.get(badKey), null);
    }
    passed++;

    // 6. AiReportService enforces auth, reason enum, deduplication, and fail-closed unavailable storage
    {
        const unavailableSvc = new AiReportService({ mode: 'unavailable' });
        await assert.rejects(
            () => unavailableSvc.submitReport({ userId: 'u1', messageId: 'm1', reason: 'Incorrect Scripture reference' }),
            (e) => e.statusCode === 503 && e.errorCode === 'REPORT_STORE_UNAVAILABLE'
        );

        const memSvc = new AiReportService({ mode: 'memory' });
        await assert.rejects(
            () => memSvc.submitReport({ userId: '', messageId: 'm1', reason: 'Incorrect Scripture reference' }),
            (e) => e.statusCode === 401
        );
        await assert.rejects(
            () => memSvc.submitReport({ userId: 'u1', messageId: 'm1', reason: 'Arbitrary bogus reason' }),
            (e) => e.statusCode === 400 && e.errorCode === 'REPORT_INVALID_REASON'
        );

        const saved = await memSvc.submitReport({
            userId: 'u1',
            messageId: 'm1',
            reason: 'Harmful, offensive, or inappropriate content',
            details: 'x'.repeat(1000),
            query: 'q'.repeat(1000),
            responseSnippet: 'r'.repeat(2000)
        });
        assert.strictEqual(saved.status, 'pending_review');
        const stored = memSvc.memoryStore.get(saved.reportId);
        assert.strictEqual(stored.details.length, 500);
        assert.strictEqual(stored.queryPreview.length, 500);
        assert.strictEqual(stored.responseSnippet.length, 1000);

        await assert.rejects(
            () => memSvc.submitReport({
                userId: 'u1',
                messageId: 'm1',
                reason: 'Harmful, offensive, or inappropriate content'
            }),
            (e) => e.statusCode === 409 && e.errorCode === 'REPORT_ALREADY_SUBMITTED'
        );
    }
    passed++;

    console.log(`ALL_TEEN_READINESS_TESTS_PASSED (${passed} test groups)`);
}

runTests()
    .then(() => process.exit(0))
    .catch((err) => {
        console.error('TEEN_READINESS_TEST_FAILED:', err);
        process.exit(1);
    });

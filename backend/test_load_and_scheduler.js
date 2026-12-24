/**
 * Provider Rate Scheduler, Fair Queue, Single-Flight, Cache Safety,
 * Simulated Load Tests (10 / 50 / 100 / 500 / 1,000 concurrent users),
 * and Firestore `global_v1` Contention Simulation.
 *
 * Uses strictly mocked AI providers & local test storage (ZERO real API spend).
 */

const assert = require('assert');
const fs = require('fs');
const os = require('os');
const path = require('path');

process.env.NODE_ENV = 'test';
process.env.SILENT_LOGS = 'true';

const { ProviderRateScheduler, estimateTokens, parseDurationHeaderMs } = require('./services/providerRateScheduler');
const { AIQueue } = require('./services/aiQueue');
const { AICache } = require('./services/aiCache');
const { DailyQuotaService } = require('./services/dailyQuotaService');
const { config } = require('./config');

async function runUnitTests() {
    let groups = 0;

    // 1. Groq conservative free-tier defaults (10 RPM, 8,000 TPM, 100 RPD, 200,000 TPD)
    {
        let now = 1_700_000_000_000;
        const sched = new ProviderRateScheduler({ mode: 'memory', clock: () => now });
        const status = await sched.getStatus('groq');
        assert.strictEqual(status.limits.rpm, 10);
        assert.strictEqual(status.limits.tpm, 8000);
        assert.strictEqual(status.limits.rpd, 100);
        assert.strictEqual(status.limits.tpd, 200000);

        // Enforce 10 RPM cap strictly
        for (let i = 0; i < 10; i++) {
            const r = await sched.reserveCapacity({ provider: 'groq', reservationId: `r${i}`, estimatedTokens: 400 });
            assert.strictEqual(r.admitted, true);
            await sched.reconcileUsage({ provider: 'groq', reservationId: `r${i}`, actualTokens: 400, succeeded: true });
        }
        const blocked11 = await sched.reserveCapacity({ provider: 'groq', reservationId: 'r11', estimatedTokens: 400 });
        assert.strictEqual(blocked11.admitted, false);
        assert.strictEqual(blocked11.reason, 'RPM_EXHAUSTED');

        // Advance past 60s sliding window -> admitted again
        now += 61_000;
        const afterMin = await sched.reserveCapacity({ provider: 'groq', reservationId: 'r12', estimatedTokens: 400 });
        assert.strictEqual(afterMin.admitted, true);
        await sched.reconcileUsage({ provider: 'groq', reservationId: 'r12', actualTokens: 400, succeeded: true });

        // Enforce 8,000 TPM cap even with <10 RPM
        now += 61_000;
        const big1 = await sched.reserveCapacity({ provider: 'groq', reservationId: 'b1', estimatedTokens: 5000 });
        assert.strictEqual(big1.admitted, true);
        await sched.reconcileUsage({ provider: 'groq', reservationId: 'b1', actualTokens: 5000, succeeded: true });
        const big2 = await sched.reserveCapacity({ provider: 'groq', reservationId: 'b2', estimatedTokens: 3500 });
        assert.strictEqual(big2.admitted, false);
        assert.strictEqual(big2.reason, 'TPM_EXHAUSTED');

        // Telugu token estimation is strictly heavier than ASCII English
        assert.ok(estimateTokens('యోహాను 3:16 అర్థం ఏమిటి?', 0) > estimateTokens('What is John 3:16?', 0));
        assert.strictEqual(parseDurationHeaderMs('1m12.5s'), 72500);
        assert.strictEqual(parseDurationHeaderMs('6'), 6000);
        groups++;
    }

    // 2. Upstream header tightening + HTTP 429 Retry-After cooldown
    {
        let now = 1_700_000_000_000;
        const sched = new ProviderRateScheduler({ mode: 'memory', clock: () => now });
        await sched.applyUpstreamHeaders({
            provider: 'groq',
            statusCode: 429,
            headers: {
                'retry-after': '15',
                'x-ratelimit-limit-requests': '60',
                'x-ratelimit-limit-tokens': '6000'
            }
        });
        const st = await sched.getStatus('groq');
        assert.strictEqual(st.limits.rpd, 60);
        assert.strictEqual(st.limits.tpm, 6000);
        assert.strictEqual(st.cooldownRemainingMs, 15000);

        const duringCooldown = await sched.reserveCapacity({ provider: 'groq', reservationId: 'c1', estimatedTokens: 200 });
        assert.strictEqual(duringCooldown.admitted, false);
        assert.strictEqual(duringCooldown.reason, 'PROVIDER_COOLDOWN');

        now += 16_000;
        const afterCooldown = await sched.reserveCapacity({ provider: 'groq', reservationId: 'c2', estimatedTokens: 200 });
        assert.strictEqual(afterCooldown.admitted, true);
        groups++;
    }

    // 3. Restart durability across two scheduler instances sharing one file
    {
        const tmpFile = path.join(os.tmpdir(), `bn_cap_${process.pid}_${Date.now()}.json`);
        try {
            let now = 1_700_000_000_000;
            const s1 = new ProviderRateScheduler({ mode: 'file', storePath: tmpFile, clock: () => now });
            const r1 = await s1.reserveCapacity({ provider: 'groq', reservationId: 'p1', estimatedTokens: 1200 });
            assert.strictEqual(r1.admitted, true);
            await s1.reconcileUsage({ provider: 'groq', reservationId: 'p1', actualTokens: 950, succeeded: true });

            // Simulate process restart
            const s2 = new ProviderRateScheduler({ mode: 'file', storePath: tmpFile, clock: () => now });
            const st = await s2.getStatus('groq');
            assert.strictEqual(st.usage.dayRequests, 1);
            assert.strictEqual(st.usage.dayTokens, 950);
            assert.strictEqual(st.usage.minuteRequests, 1);
        } finally {
            if (fs.existsSync(tmpFile)) fs.unlinkSync(tmpFile);
        }
        groups++;
    }

    // 4. Fair weighted scheduling (Pro priority + Free anti-starvation) & per-user queue limit
    {
        const q = new AIQueue({ maxConcurrent: 1, maxQueueSize: 50, maxQueuedPerUser: 2, proStarvationLimit: 3, queueTimeoutMs: 5000 });
        const order = [];
        let releaseFirst;
        const firstGate = new Promise((r) => { releaseFirst = r; });

        const p0 = q.enqueue({ idempotencyKey: 'k0', userId: 'u0', priority: true, task: async () => { await firstGate; return { status: 200 }; } });
        const jobs = [];
        // Queue 1 Free + 5 Pro while slot is busy
        jobs.push(q.enqueue({ idempotencyKey: 'free1', userId: 'uf1', priority: false, task: async () => { order.push('FREE-1'); return { status: 200 }; } }));
        for (let i = 1; i <= 5; i++) {
            jobs.push(q.enqueue({ idempotencyKey: `pro${i}`, userId: `up${i}`, priority: true, task: async () => { order.push(`PRO-${i}`); return { status: 200 }; } }));
        }
        // up1 already has pro1 queued (1/2); 2nd request is allowed (2/2), 3rd MUST be rejected (AI_USER_QUEUE_LIMIT)
        const up1Second = q.enqueue({ idempotencyKey: 'up1_b', userId: 'up1', priority: true, task: async () => ({ status: 200 }) });
        jobs.push(up1Second);
        await assert.rejects(
            () => q.enqueue({ idempotencyKey: 'up1_c', userId: 'up1', priority: true, task: async () => ({ status: 200 }) }),
            (e) => e.statusCode === 429 && e.errorCode === 'AI_USER_QUEUE_LIMIT'
        );
        releaseFirst();
        await Promise.all([p0, ...jobs]);
        // Wait order must serve FREE-1 before PRO-4/PRO-5 (never starved!)
        const freeIdx = order.indexOf('FREE-1');
        assert.ok(freeIdx >= 0 && freeIdx <= 3, `FREE-1 starved at index ${freeIdx} in [${order.join(',')}]`);
        await q.shutdown();
        groups++;
    }

    // 5. Single-flight deduplication (identical non-personalized Bible question)
    {
        const q = new AIQueue({ maxConcurrent: 4, maxQueueSize: 100, queueTimeoutMs: 5000 });
        let upstreamCalls = 0;
        const sfKey = 'sf_john_3_16_en_kjv_groq_v2';
        const promises = [];
        for (let i = 0; i < 20; i++) {
            promises.push(q.enqueue({
                idempotencyKey: `u${i}:msg1`,
                singleFlightKey: sfKey,
                userId: `u${i}`,
                requestId: `req${i}`,
                task: async () => {
                    upstreamCalls++;
                    await new Promise((r) => setTimeout(r, 25));
                    return { status: 200, body: { reply: 'God so loved the world.' } };
                }
            }));
        }
        const results = await Promise.all(promises);
        assert.strictEqual(upstreamCalls, 1, 'Expected 20 identical requests to coalesce into 1 upstream call');
        assert.ok(results.every((r) => r.status === 200));
        assert.strictEqual(q.getStats().totalSingleFlightHits, 19);
        await q.shutdown();
        groups++;
    }

    // 6. Cache key isolation & personalized prompt exclusion
    {
        const cache = new AICache();
        assert.strictEqual(cache.isCacheable({ message: 'Explain John 3:16', history: [] }), true);
        assert.strictEqual(cache.isCacheable({ message: 'Explain John 3:16', history: [{ role: 'user', content: 'hi' }] }), false);
        assert.strictEqual(cache.isCacheable({ message: 'Pray for my wife and my marriage debt', history: [] }), false);

        const kEn = cache.generateKey('Explain John 3:16', 'groq:m1:ADULT_18_PLUS', 'jhn:3:16', { language: 'en', translation: 'KJV', safetyPolicyVersion: 'v2' });
        const kTe = cache.generateKey('Explain John 3:16', 'groq:m1:ADULT_18_PLUS', 'jhn:3:16', { language: 'te', translation: 'TELUGU', safetyPolicyVersion: 'v2' });
        const kV17 = cache.generateKey('Explain John 3:16', 'groq:m1:ADULT_18_PLUS', 'jhn:3:17', { language: 'en', translation: 'KJV', safetyPolicyVersion: 'v2' });
        const kMod = cache.generateKey('Explain John 3:16', 'groq:m2:ADULT_18_PLUS', 'jhn:3:16', { language: 'en', translation: 'KJV', safetyPolicyVersion: 'v2' });
        const kPol = cache.generateKey('Explain John 3:16', 'groq:m1:ADULT_18_PLUS', 'jhn:3:16', { language: 'en', translation: 'KJV', safetyPolicyVersion: 'v3' });
        assert.strictEqual(new Set([kEn, kTe, kV17, kMod, kPol]).size, 5, 'All 5 context variations must produce distinct cache keys');
        groups++;
    }

    // 7. Reward preservation & zero user-quota charge on temporary failure
    {
        const fakeSsv = { isConfigured: () => true };
        const quotaSvc = new DailyQuotaService({ mode: 'memory', freeDailyLimit: 3, proDailyLimit: 30, providerDailyLimit: 100, ssvService: fakeSsv });
        const intent = await quotaSvc.createRewardIntent({ userId: 'u_rwd', clientMessageId: 'cm1', message: 'Explain Psalm 23' });
        await quotaSvc.recordVerifiedSsvReward({ nonce: intent.rewardNonce, userId: 'u_rwd', transactionId: 'tx_1', adUnit: 'u', rewardAmount: 1, rewardItem: 'ai' });

        // Reserve -> simulate provider failure -> release -> user quota stays 0 used and reward stays verified!
        const res = await quotaSvc.reserveQuota({ userId: 'u_rwd', tier: 'FREE', requestId: 'req1', idempotencyKey: 'u_rwd:cm1', clientMessageId: 'cm1', message: 'Explain Psalm 23', rewardNonce: intent.rewardNonce });
        await quotaSvc.releaseQuota({ userId: 'u_rwd', reservationId: res.reservationId, tier: 'FREE' });

        const qAfter = await quotaSvc.getQuotaStatus({ userId: 'u_rwd', tier: 'FREE' });
        assert.strictEqual(qAfter.used, 0);
        assert.strictEqual(qAfter.reserved, 0);
        assert.strictEqual(qAfter.remaining, 3);
        const rStatus = await quotaSvc.getRewardStatus({ userId: 'u_rwd', nonce: intent.rewardNonce });
        assert.strictEqual(rStatus.verified, true, 'Verified reward must survive temporary provider failure');
        groups++;
    }

    return groups;
}

async function runLoadScenario(concurrency) {
    const startMem = process.memoryUsage();
    const startMs = Date.now();

    const sched = new ProviderRateScheduler({
        mode: 'memory',
        providerLimits: { groq: { rpm: 10, tpm: 8000, rpd: 100, tpd: 200000 } }
    });
    const cache = new AICache({ maxSize: 1000, ttlMs: 60000 });
    const q = new AIQueue({
        maxConcurrent: Math.min(10, config.aiMaxConcurrentRequests || 10),
        maxQueueSize: 500,
        maxQueuedPerUser: 2,
        proStarvationLimit: 3,
        queueTimeoutMs: 4000
    });
    const quotaSvc = new DailyQuotaService({ mode: 'memory', freeDailyLimit: 3, proDailyLimit: 30, providerDailyLimit: 100 });

    let succeeded = 0;
    let rejectedQueueFull = 0;
    let rejectedUserLimit = 0;
    let rejectedRateOrCap = 0;
    let timedOut = 0;
    let cacheHits = 0;
    let upstreamCalls = 0;

    // Realistic mix: 60% popular identical Bible study questions (single-flight + cache),
    // 40% unique personal/varied questions hitting rate scheduler
    const popularPrompts = ['Explain John 3:16', 'Explain Psalm 23', 'What is grace?'];

    const tasks = Array.from({ length: concurrency }, async (_, i) => {
        const userId = `sim_user_${i}`;
        const isPro = i % 5 === 0;
        const isPopular = i % 5 < 3;
        const prompt = isPopular ? popularPrompts[i % popularPrompts.length] : `Unique study question #${i}`;
        const sfKey = isPopular ? cache.generateKey(prompt, 'groq:m:ADULT_18_PLUS', '', { language: 'en', translation: 'KJV', safetyPolicyVersion: 'v2' }) : null;

        try {
            if (sfKey && cache.get(sfKey)) {
                cacheHits++;
                succeeded++;
                return;
            }
            const res = await q.enqueue({
                idempotencyKey: `${userId}:m1`,
                singleFlightKey: sfKey,
                userId,
                priority: isPro,
                requestId: `load_${concurrency}_${i}`,
                task: async () => {
                    if (sfKey && cache.get(sfKey)) {
                        cacheHits++;
                        return { status: 200, cached: true };
                    }
                    const adm = await sched.reserveCapacity({ provider: 'groq', reservationId: `ld_${i}`, estimatedTokens: 600 });
                    if (!adm.admitted) {
                        return { status: 429, errorCode: adm.reason };
                    }
                    upstreamCalls++;
                    await new Promise((r) => setTimeout(r, 8)); // Mocked fast provider latency
                    await sched.reconcileUsage({ provider: 'groq', reservationId: `ld_${i}`, actualTokens: 550, succeeded: true });
                    if (sfKey) cache.set(sfKey, { reply: 'Mock Scripture answer' });
                    return { status: 200, cached: false };
                }
            });
            if (res.status === 200) {
                succeeded++;
            } else {
                rejectedRateOrCap++;
            }
        } catch (err) {
            if (err.errorCode === 'AI_USER_QUEUE_LIMIT') rejectedUserLimit++;
            else if (err.errorCode === 'AI_RATE_LIMIT') rejectedQueueFull++;
            else if (err.errorCode === 'BACKEND_TIMEOUT') timedOut++;
            else rejectedRateOrCap++;
        }
    });

    await Promise.all(tasks);
    const elapsedMs = Math.max(1, Date.now() - startMs);
    const endMem = process.memoryUsage();
    const qStats = q.getStats();
    const capStatus = await sched.getStatus('groq');
    await q.shutdown();

    // Verify Groq free-tier RPM/TPM/RPD invariants NEVER violated
    assert.ok(capStatus.usage.minuteRequests <= 10, `Groq RPM exceeded: ${capStatus.usage.minuteRequests}`);
    assert.ok(capStatus.usage.minuteTokens <= 8000, `Groq TPM exceeded: ${capStatus.usage.minuteTokens}`);
    assert.ok(capStatus.usage.dayRequests <= 100, `Groq RPD exceeded: ${capStatus.usage.dayRequests}`);

    return {
        users: concurrency,
        succeeded,
        upstreamCalls,
        singleFlightHits: qStats.totalSingleFlightHits,
        cacheHits,
        rejectedRateOrCap,
        rejectedQueueFull,
        rejectedUserLimit,
        timedOut,
        waitP50Ms: qStats.p50WaitTimeMs,
        waitP95Ms: qStats.p95WaitTimeMs,
        waitMaxMs: qStats.maxWaitTimeMs,
        elapsedMs,
        throughputRps: Math.round((concurrency / elapsedMs) * 1000),
        rssDeltaMb: parseFloat(((endMem.rss - startMem.rss) / 1024 / 1024).toFixed(2)),
        heapDeltaMb: parseFloat(((endMem.heapUsed - startMem.heapUsed) / 1024 / 1024).toFixed(2)),
        groqUsedRpm: `${capStatus.usage.minuteRequests}/10`,
        groqUsedTpm: `${capStatus.usage.minuteTokens}/8000`
    };
}

/**
 * In-process optimistic transaction contention simulator comparing:
 * - Single shared `global_v1` doc (current DailyQuotaService Firestore layout)
 * - Per-user doc layout (1 doc per user)
 * Firestore max optimistic retry limit modeled as 5 retries per transaction.
 */
async function simulateFirestoreContention(concurrency) {
    async function runModel(sharedDoc) {
        let retries = 0;
        let aborts = 0;
        let commits = 0;
        const versions = new Map();

        const txAttempt = async (docKey) => {
            for (let attempt = 0; attempt <= 5; attempt++) {
                const startVer = versions.get(docKey) || 0;
                // Simulate async network read-modify-write overlap
                await new Promise((r) => setTimeout(r, Math.floor(Math.random() * 5)));
                const curVer = versions.get(docKey) || 0;
                if (curVer !== startVer) {
                    retries++;
                    continue;
                }
                versions.set(docKey, curVer + 1);
                commits++;
                return;
            }
            aborts++;
        };

        await Promise.all(Array.from({ length: concurrency }, (_, i) => txAttempt(sharedDoc ? 'global_v1' : `user_${i}`)));
        return { commits, retries, aborts };
    }

    const globalDoc = await runModel(true);
    const perUserDoc = await runModel(false);
    return { concurrency, globalDoc, perUserDoc };
}

async function main() {
    const unitGroups = await runUnitTests();
    console.log(`UNIT_TESTS_PASSED (${unitGroups} groups)`);

    const loadResults = [];
    for (const n of [10, 50, 100, 500, 1000]) {
        loadResults.push(await runLoadScenario(n));
    }
    console.log('LOAD_TEST_RESULTS:');
    console.log(JSON.stringify(loadResults, null, 2));

    const contentionResults = [];
    for (const n of [10, 50, 100]) {
        contentionResults.push(await simulateFirestoreContention(n));
    }
    console.log('FIRESTORE_CONTENTION_SIM:');
    console.log(JSON.stringify(contentionResults, null, 2));

    console.log('ALL_LOAD_AND_SCHEDULER_TESTS_PASSED');
}

main().catch((err) => {
    console.error('LOAD_AND_SCHEDULER_TEST_FAILED:', err);
    process.exit(1);
});

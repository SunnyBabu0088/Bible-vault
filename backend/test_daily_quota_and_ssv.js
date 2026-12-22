/**
 * Comprehensive tests for server-side daily AI limits, AdMob SSV cryptographic verification,
 * replay protection, concurrency atomicity, provider failures/caps, and midnight UTC resets.
 */

const assert = require('assert');
const crypto = require('crypto');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');

process.env.SILENT_LOGS = 'true';

const { AdMobSsvService } = require('./services/admobSsvService');
const { DailyQuotaService, QuotaError, getUtcDayWindow } = require('./services/dailyQuotaService');

const { publicKey, privateKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
const PUBLIC_PEM = publicKey.export({ type: 'spki', format: 'pem' });
const KEY_ID = '3335741209';
const PROD_UNIT_NUMERIC = '3035696483';

function signSsvQuery({
    adNetwork = '5450213213286189855',
    adUnit = PROD_UNIT_NUMERIC,
    customData,
    rewardAmount = 1,
    rewardItem = 'ai_answer',
    timestamp,
    transactionId,
    userId,
    keyId = KEY_ID,
    signerKey = privateKey
}) {
    const prefix = [
        `ad_network=${adNetwork}`,
        `ad_unit=${adUnit}`,
        `custom_data=${encodeURIComponent(customData)}`,
        `reward_amount=${rewardAmount}`,
        `reward_item=${encodeURIComponent(rewardItem)}`,
        `timestamp=${timestamp}`,
        `transaction_id=${encodeURIComponent(transactionId)}`,
        `user_id=${encodeURIComponent(userId)}`
    ].join('&');

    const signer = crypto.createSign('SHA256');
    signer.update(prefix, 'utf8');
    signer.end();
    const sigBase64Url = signer.sign(signerKey).toString('base64url');
    const originalUrl = `/api/v1/ads/admob-ssv?${prefix}&signature=${sigBase64Url}&key_id=${keyId}`;
    const query = {
        ad_network: adNetwork,
        ad_unit: adUnit,
        custom_data: customData,
        reward_amount: String(rewardAmount),
        reward_item: rewardItem,
        timestamp: String(timestamp),
        transaction_id: transactionId,
        user_id: userId,
        signature: sigBase64Url,
        key_id: keyId
    };
    return { originalUrl, query };
}

async function runTests() {
    let passed = 0;

    // 1. SSV disabled fails closed — never silently bypasses verification
    {
        const disabledSsv = new AdMobSsvService({ enabled: false });
        const quotaSvc = new DailyQuotaService({ mode: 'memory', ssvService: disabledSsv });
        let err = null;
        try {
            await quotaSvc.reserveQuota({
                userId: 'free-user-1',
                tier: 'FREE',
                requestId: 'r1',
                clientMessageId: 'cm1',
                message: 'Explain John 3:16'
            });
        } catch (e) { err = e; }
        assert.ok(err instanceof QuotaError);
        assert.strictEqual(err.errorCode, 'REWARD_VERIFICATION_UNAVAILABLE');
        assert.strictEqual(err.statusCode, 503);
        passed++;
    }

    // 2. Free user 3/3 daily limit + SSV required before every single answer (including #1)
    {
        let nowMs = Date.UTC(2026, 11, 21, 10, 0, 0);
        const ssv = new AdMobSsvService({
            enabled: true,
            expectedAdUnitId: `ca-app-pub-7053398139042366/${PROD_UNIT_NUMERIC}`,
            staticKeys: { [KEY_ID]: PUBLIC_PEM },
            clock: () => nowMs
        });
        const quotaSvc = new DailyQuotaService({
            mode: 'memory',
            ssvService: ssv,
            freeDailyLimit: 3,
            proDailyLimit: 30,
            providerDailyLimit: 200,
            clock: () => nowMs
        });

        // No extra free answer without reward
        await assert.rejects(
            () => quotaSvc.reserveQuota({
                userId: 'u-free',
                tier: 'FREE',
                requestId: 'r0',
                clientMessageId: 'c0',
                message: 'First question without ad'
            }),
            (e) => e.errorCode === 'REWARD_REQUIRED' && e.statusCode === 403
        );

        for (let i = 1; i <= 3; i++) {
            const msg = `Question ${i}`;
            const cid = `cid-${i}`;
            const intent = await quotaSvc.createRewardIntent({
                userId: 'u-free',
                clientMessageId: cid,
                message: msg
            });

            // Before SSV callback completes, request MUST be rejected as pending
            await assert.rejects(
                () => quotaSvc.reserveQuota({
                    userId: 'u-free',
                    tier: 'FREE',
                    requestId: `req-${i}-pending`,
                    clientMessageId: cid,
                    message: msg,
                    rewardNonce: intent.rewardNonce
                }),
                (e) => e.errorCode === 'REWARD_VERIFICATION_PENDING'
            );

            const signed = signSsvQuery({
                customData: intent.rewardNonce,
                timestamp: nowMs,
                transactionId: `tx-free-${i}`,
                userId: 'u-free'
            });
            const verification = await ssv.verifyCallback(signed);
            assert.strictEqual(verification.valid, true);
            const rec = await quotaSvc.recordVerifiedSsvReward(verification.reward);
            assert.strictEqual(rec.accepted, true);

            const res = await quotaSvc.reserveQuota({
                userId: 'u-free',
                tier: 'FREE',
                requestId: `req-${i}`,
                idempotencyKey: `u-free:${cid}`,
                clientMessageId: cid,
                message: msg,
                rewardNonce: intent.rewardNonce
            });
            const after = await quotaSvc.commitQuota({
                userId: 'u-free',
                reservationId: res.reservationId,
                providerName: 'deepseek',
                tier: 'FREE'
            });
            assert.strictEqual(after.used, i);
            assert.strictEqual(after.remaining, 3 - i);
        }

        // 4th reward intent rejected at 3/3 limit
        await assert.rejects(
            () => quotaSvc.createRewardIntent({
                userId: 'u-free',
                clientMessageId: 'cid-4',
                message: 'Question 4'
            }),
            (e) => e.errorCode === 'AI_DAILY_LIMIT_REACHED' && e.statusCode === 429 && e.quota.remaining === 0
        );

        // Midnight UTC rollover resets Free back to 3/3
        nowMs = Date.UTC(2026, 11, 22, 0, 0, 0);
        const resetStatus = await quotaSvc.getQuotaStatus({ userId: 'u-free', tier: 'FREE' });
        assert.strictEqual(resetStatus.used, 0);
        assert.strictEqual(resetStatus.remaining, 3);
        assert.strictEqual(resetStatus.dateKey, '2026-12-22');
        passed++;
    }

    // 3. Pro subscriber 30/30 with zero rewarded ads required + reset at midnight UTC
    {
        let nowMs = Date.UTC(2026, 11, 21, 12, 0, 0);
        const ssv = new AdMobSsvService({ enabled: false });
        const quotaSvc = new DailyQuotaService({
            mode: 'memory',
            ssvService: ssv,
            freeDailyLimit: 3,
            proDailyLimit: 30,
            providerDailyLimit: 500,
            clock: () => nowMs
        });

        for (let i = 1; i <= 30; i++) {
            const res = await quotaSvc.reserveQuota({
                userId: 'u-pro',
                tier: 'PRO',
                requestId: `pro-req-${i}`,
                idempotencyKey: `u-pro:msg-${i}`,
                clientMessageId: `msg-${i}`,
                message: `Pro study question ${i}`
            });
            const after = await quotaSvc.commitQuota({
                userId: 'u-pro',
                reservationId: res.reservationId,
                providerName: 'gemini',
                tier: 'PRO'
            });
            assert.strictEqual(after.used, i);
            assert.strictEqual(after.remaining, 30 - i);
            assert.strictEqual(after.requiresRewardedAd, false);
        }

        // 31st request blocked at 30/30
        await assert.rejects(
            () => quotaSvc.reserveQuota({
                userId: 'u-pro',
                tier: 'PRO',
                requestId: 'pro-req-31',
                idempotencyKey: 'u-pro:msg-31',
                clientMessageId: 'msg-31',
                message: 'Pro question 31'
            }),
            (e) => e.errorCode === 'AI_DAILY_LIMIT_REACHED' && e.statusCode === 429 && e.quota.limit === 30
        );

        // Midnight UTC reset restores 30/30
        nowMs = Date.UTC(2026, 11, 22, 0, 0, 1);
        const status = await quotaSvc.getQuotaStatus({ userId: 'u-pro', tier: 'PRO' });
        assert.strictEqual(status.used, 0);
        assert.strictEqual(status.remaining, 30);
        passed++;
    }

    // 4. Forged signature, wrong ad unit, user mismatch, message mismatch, and transaction replay rejected
    {
        const nowMs = Date.UTC(2026, 11, 21, 14, 0, 0);
        const ssv = new AdMobSsvService({
            enabled: true,
            expectedAdUnitId: `ca-app-pub-7053398139042366/${PROD_UNIT_NUMERIC}`,
            staticKeys: { [KEY_ID]: PUBLIC_PEM },
            clock: () => nowMs
        });
        const quotaSvc = new DailyQuotaService({ mode: 'memory', ssvService: ssv, clock: () => nowMs });

        const intent = await quotaSvc.createRewardIntent({
            userId: 'alice',
            clientMessageId: 'alice-c1',
            message: 'What is grace?'
        });

        // Forged key signature
        const { privateKey: attackerKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
        const forged = signSsvQuery({
            customData: intent.rewardNonce,
            timestamp: nowMs,
            transactionId: 'tx-forged',
            userId: 'alice',
            signerKey: attackerKey
        });
        assert.strictEqual((await ssv.verifyCallback(forged)).errorCode, 'SSV_INVALID_SIGNATURE');

        // Wrong ad unit
        const wrongUnit = signSsvQuery({
            adUnit: '9999999999',
            customData: intent.rewardNonce,
            timestamp: nowMs,
            transactionId: 'tx-wrong-unit',
            userId: 'alice'
        });
        assert.strictEqual((await ssv.verifyCallback(wrongUnit)).errorCode, 'SSV_AD_UNIT_MISMATCH');

        // Valid callback recorded once
        const valid = signSsvQuery({
            customData: intent.rewardNonce,
            timestamp: nowMs,
            transactionId: 'tx-alice-1',
            userId: 'alice'
        });
        const vOk = await ssv.verifyCallback(valid);
        assert.strictEqual(vOk.valid, true);
        assert.strictEqual((await quotaSvc.recordVerifiedSsvReward(vOk.reward)).accepted, true);

        // Replayed transaction_id rejected
        const replay = await quotaSvc.recordVerifiedSsvReward(vOk.reward);
        assert.strictEqual(replay.accepted, false);
        assert.strictEqual(replay.errorCode, 'REWARD_REPLAY_DETECTED');

        // Another user cannot consume Alice's reward
        await assert.rejects(
            () => quotaSvc.reserveQuota({
                userId: 'bob',
                tier: 'FREE',
                requestId: 'r-bob',
                clientMessageId: 'alice-c1',
                message: 'What is grace?',
                rewardNonce: intent.rewardNonce
            }),
            (e) => e.errorCode === 'REWARD_INVALID'
        );

        // Same user cannot swap in a different question
        await assert.rejects(
            () => quotaSvc.reserveQuota({
                userId: 'alice',
                tier: 'FREE',
                requestId: 'r-swap',
                clientMessageId: 'alice-c1',
                message: 'Different question!',
                rewardNonce: intent.rewardNonce
            }),
            (e) => e.errorCode === 'REWARD_REQUEST_MISMATCH'
        );

        // Concurrent requests trying to redeem the same reward nonce: strictly 1 succeeds
        const concurrentResults = await Promise.allSettled([
            quotaSvc.reserveQuota({
                userId: 'alice',
                tier: 'FREE',
                requestId: 'r-conc-1',
                idempotencyKey: 'alice:conc-1',
                clientMessageId: 'alice-c1',
                message: 'What is grace?',
                rewardNonce: intent.rewardNonce
            }),
            quotaSvc.reserveQuota({
                userId: 'alice',
                tier: 'FREE',
                requestId: 'r-conc-2',
                idempotencyKey: 'alice:conc-2',
                clientMessageId: 'alice-c1',
                message: 'What is grace?',
                rewardNonce: intent.rewardNonce
            })
        ]);
        const fulfilled = concurrentResults.filter((r) => r.status === 'fulfilled');
        const rejected = concurrentResults.filter((r) => r.status === 'rejected');
        assert.strictEqual(fulfilled.length, 1);
        assert.strictEqual(rejected.length, 1);
        assert.strictEqual(rejected[0].reason.errorCode, 'REWARD_ALREADY_USED');

        // Commit consumes reward permanently — cannot be reused again
        await quotaSvc.commitQuota({
            userId: 'alice',
            reservationId: fulfilled[0].value.reservationId,
            providerName: 'deepseek',
            tier: 'FREE'
        });
        await assert.rejects(
            () => quotaSvc.reserveQuota({
                userId: 'alice',
                tier: 'FREE',
                requestId: 'r-reuse',
                idempotencyKey: 'alice:reuse',
                clientMessageId: 'alice-c1',
                message: 'What is grace?',
                rewardNonce: intent.rewardNonce
            }),
            (e) => e.errorCode === 'REWARD_ALREADY_USED'
        );
        passed++;
    }

    // 5. Concurrent Pro requests at boundary + failed request release (no double charge / retry allowed)
    {
        const nowMs = Date.UTC(2026, 11, 21, 15, 0, 0);
        const ssv = new AdMobSsvService({
            enabled: true,
            expectedAdUnitId: `ca-app-pub-7053398139042366/${PROD_UNIT_NUMERIC}`,
            staticKeys: { [KEY_ID]: PUBLIC_PEM },
            clock: () => nowMs
        });
        const quotaSvc = new DailyQuotaService({
            mode: 'memory',
            ssvService: ssv,
            freeDailyLimit: 3,
            proDailyLimit: 2,
            providerDailyLimit: 10,
            clock: () => nowMs
        });

        const burst = await Promise.allSettled(
            [1, 2, 3, 4, 5].map((i) => quotaSvc.reserveQuota({
                userId: 'pro-burst',
                tier: 'PRO',
                requestId: `burst-${i}`,
                idempotencyKey: `pro-burst:m${i}`,
                clientMessageId: `m${i}`,
                message: `Burst ${i}`
            }))
        );
        assert.strictEqual(burst.filter((r) => r.status === 'fulfilled').length, 2);
        assert.strictEqual(burst.filter((r) => r.status === 'rejected').length, 3);

        // Failed Free request releases reservation AND restores reward for retry of same request
        const intent = await quotaSvc.createRewardIntent({
            userId: 'retry-user',
            clientMessageId: 'retry-c1',
            message: 'Explain Romans 8:28'
        });
        const cb = await ssv.verifyCallback(signSsvQuery({
            customData: intent.rewardNonce,
            timestamp: nowMs,
            transactionId: 'tx-retry-1',
            userId: 'retry-user'
        }));
        await quotaSvc.recordVerifiedSsvReward(cb.reward);

        const firstReserve = await quotaSvc.reserveQuota({
            userId: 'retry-user',
            tier: 'FREE',
            requestId: 'r-fail-1',
            idempotencyKey: 'retry-user:retry-c1',
            clientMessageId: 'retry-c1',
            message: 'Explain Romans 8:28',
            rewardNonce: intent.rewardNonce
        });
        const afterRelease = await quotaSvc.releaseQuota({
            userId: 'retry-user',
            reservationId: firstReserve.reservationId,
            tier: 'FREE'
        });
        assert.strictEqual(afterRelease.used, 0);
        assert.strictEqual(afterRelease.reserved, 0);
        assert.strictEqual(afterRelease.remaining, 3);

        // Retrying the exact same bound question works without a second ad
        const secondReserve = await quotaSvc.reserveQuota({
            userId: 'retry-user',
            tier: 'FREE',
            requestId: 'r-fail-2',
            idempotencyKey: 'retry-user:retry-c1',
            clientMessageId: 'retry-c1',
            message: 'Explain Romans 8:28',
            rewardNonce: intent.rewardNonce
        });
        const afterSuccess = await quotaSvc.commitQuota({
            userId: 'retry-user',
            reservationId: secondReserve.reservationId,
            providerName: 'groq',
            tier: 'FREE'
        });
        assert.strictEqual(afterSuccess.used, 1);
        assert.strictEqual(afterSuccess.remaining, 2);
        passed++;
    }

    // 6. Provider-wide daily cap & file persistence across restarts (reinstall/device switch safe)
    {
        const tmpFile = path.join(os.tmpdir(), `biblenova-quota-test-${Date.now()}.json`);
        const nowMs = Date.UTC(2026, 11, 21, 16, 0, 0);
        try {
            const svc1 = new DailyQuotaService({
                mode: 'file',
                storePath: tmpFile,
                proDailyLimit: 30,
                providerDailyLimit: 1,
                clock: () => nowMs
            });
            const r1 = await svc1.reserveQuota({
                userId: 'user-persist',
                tier: 'PRO',
                requestId: 'p1',
                idempotencyKey: 'user-persist:1',
                message: 'One'
            });
            await svc1.commitQuota({
                userId: 'user-persist',
                reservationId: r1.reservationId,
                providerName: 'deepseek',
                tier: 'PRO'
            });

            // Restart service pointing at same file -> usage must persist
            const svc2 = new DailyQuotaService({
                mode: 'file',
                storePath: tmpFile,
                proDailyLimit: 30,
                providerDailyLimit: 1,
                clock: () => nowMs
            });
            const st = await svc2.getQuotaStatus({ userId: 'user-persist', tier: 'PRO' });
            assert.strictEqual(st.used, 1);
            assert.strictEqual(st.remaining, 29);
            assert.strictEqual(st.providerAvailable, false);

            // Second user blocked by provider-wide daily limit
            await assert.rejects(
                () => svc2.reserveQuota({
                    userId: 'other-user',
                    tier: 'PRO',
                    requestId: 'p2',
                    idempotencyKey: 'other-user:1',
                    message: 'Two'
                }),
                (e) => e.errorCode === 'AI_PROVIDER_QUOTA_EXHAUSTED' && e.statusCode === 503
            );
            passed++;
        } finally {
            if (fs.existsSync(tmpFile)) fs.unlinkSync(tmpFile);
        }
    }

    // 7. AdMob Console "Verify URL" signed probe returns valid probe WITHOUT granting/recording rewards
    {
        const nowMs = Date.UTC(2026, 11, 21, 17, 0, 0);
        const ssv = new AdMobSsvService({
            enabled: true,
            expectedAdUnitId: `ca-app-pub-7053398139042366/${PROD_UNIT_NUMERIC}`,
            staticKeys: { [KEY_ID]: PUBLIC_PEM },
            clock: () => nowMs
        });
        const quotaSvc = new DailyQuotaService({ mode: 'memory', ssvService: ssv, clock: () => nowMs });

        // Signed probe without user_id / custom_data (default AdMob "Verify URL" request)
        const probePrefix = `ad_network=5450213213286189855&ad_unit=1234567890&reward_amount=1&reward_item=Reward&timestamp=${nowMs}&transaction_id=probe-tx-1`;
        const probeSigner = crypto.createSign('SHA256');
        probeSigner.update(probePrefix, 'utf8');
        probeSigner.end();
        const probeSig = probeSigner.sign(privateKey).toString('base64url');
        const probeRes = await ssv.verifyCallback({
            originalUrl: `/api/v1/ads/admob-ssv?${probePrefix}&signature=${probeSig}&key_id=${KEY_ID}`,
            query: {
                ad_network: '5450213213286189855',
                ad_unit: '1234567890',
                reward_amount: '1',
                reward_item: 'Reward',
                timestamp: String(nowMs),
                transaction_id: 'probe-tx-1',
                signature: probeSig,
                key_id: KEY_ID
            }
        });
        assert.strictEqual(probeRes.valid, true);
        assert.strictEqual(probeRes.isVerificationProbe, true);
        assert.strictEqual(probeRes.reward, null);

        // Forged probe (bad signature) must ALWAYS be rejected with 403
        const { privateKey: badKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
        const badSigner = crypto.createSign('SHA256');
        badSigner.update(probePrefix, 'utf8');
        badSigner.end();
        const badSig = badSigner.sign(badKey).toString('base64url');
        const forgedProbe = await ssv.verifyCallback({
            originalUrl: `/api/v1/ads/admob-ssv?${probePrefix}&signature=${badSig}&key_id=${KEY_ID}`,
            query: {
                ad_network: '5450213213286189855',
                ad_unit: '1234567890',
                reward_amount: '1',
                reward_item: 'Reward',
                timestamp: String(nowMs),
                transaction_id: 'probe-tx-forged',
                signature: badSig,
                key_id: KEY_ID
            }
        });
        assert.strictEqual(forgedProbe.valid, false);
        assert.strictEqual(forgedProbe.statusCode, 403);
        assert.strictEqual(forgedProbe.errorCode, 'SSV_INVALID_SIGNATURE');

        // Missing signature must ALWAYS be rejected with 400
        const missingSig = await ssv.verifyCallback({
            originalUrl: `/api/v1/ads/admob-ssv?${probePrefix}&key_id=${KEY_ID}`,
            query: { ad_unit: '1234567890', timestamp: String(nowMs), transaction_id: 'probe-tx-nosig', key_id: KEY_ID }
        });
        assert.strictEqual(missingSig.valid, false);
        assert.strictEqual(missingSig.statusCode, 400);

        // Probe must NEVER create any reward or transaction entry
        assert.strictEqual(Object.keys(quotaSvc.state.rewards).length, 0);
        assert.strictEqual(Object.keys(quotaSvc.state.transactions).length, 0);

        // Live HTTP check against Express route /api/v1/ads/admob-ssv
        const srvMod = require('./server');
        const origVerify = srvMod.admobSsvService.verifyCallback.bind(srvMod.admobSsvService);
        srvMod.admobSsvService.verifyCallback = ssv.verifyCallback.bind(ssv);
        const server = http.createServer(srvMod.app);
        await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
        const { port } = server.address();
        try {
            const getPath = (p) => new Promise((resolve, reject) => {
                http.get({ hostname: '127.0.0.1', port, path: p }, (res) => {
                    let raw = '';
                    res.on('data', (c) => { raw += c; });
                    res.on('end', () => resolve({ status: res.statusCode, body: JSON.parse(raw) }));
                }).on('error', reject);
            });
            const okProbeHttp = await getPath(`/api/v1/ads/admob-ssv?${probePrefix}&signature=${probeSig}&key_id=${KEY_ID}`);
            assert.strictEqual(okProbeHttp.status, 200);
            assert.strictEqual(okProbeHttp.body.verified, true);
            assert.strictEqual(okProbeHttp.body.grantRecorded, false);
            assert.strictEqual(okProbeHttp.body.status, 'callback_verified');

            const badProbeHttp = await getPath(`/api/v1/ads/admob-ssv?${probePrefix}&signature=${badSig}&key_id=${KEY_ID}`);
            assert.strictEqual(badProbeHttp.status, 403);
            assert.strictEqual(badProbeHttp.body.errorCode, 'SSV_INVALID_SIGNATURE');
        } finally {
            srvMod.admobSsvService.verifyCallback = origVerify;
            await new Promise((resolve) => server.close(resolve));
        }

        // Signed AdMob Console probe WITH test user_id & custom_data (not starting with `rwd_`) + dummy ad_unit
        // must succeed with grantRecorded=false (never granting any reward)
        const testDataPrefix = `ad_network=5450213213286189855&ad_unit=1234567890&custom_data=test_data&reward_amount=1&reward_item=AI%20Answer&timestamp=${nowMs}&transaction_id=probe-tx-custom&user_id=test_user`;
        // Sign over percent-decoded query string (matching Google Tink RewardedAdsVerifier.java URI.getQuery())
        const decodedForTink = decodeURIComponent(testDataPrefix);
        const tinkSigner = crypto.createSign('SHA256');
        tinkSigner.update(decodedForTink, 'utf8');
        tinkSigner.end();
        // Also verify standard base64 containing unencoded '+' is preserved from raw URL
        const tinkSigStd = tinkSigner.sign(privateKey).toString('base64');
        const tinkProbeRes = await ssv.verifyCallback({
            originalUrl: `/api/v1/ads/admob-ssv?${testDataPrefix}&signature=${tinkSigStd}&key_id=${KEY_ID}`,
            query: {
                ad_network: '5450213213286189855',
                ad_unit: '1234567890',
                custom_data: 'test_data',
                reward_amount: '1',
                reward_item: 'AI Answer',
                timestamp: String(nowMs),
                transaction_id: 'probe-tx-custom',
                user_id: 'test_user',
                // Simulate Express turning unencoded '+' into space ' '
                signature: tinkSigStd.replace(/\+/g, ' '),
                key_id: KEY_ID
            }
        });
        assert.strictEqual(tinkProbeRes.valid, true, 'Percent-decoded Google Tink signature + raw base64 + handling must verify');
        assert.strictEqual(tinkProbeRes.isVerificationProbe, true);
        assert.strictEqual(tinkProbeRes.reward, null);
        assert.strictEqual(tinkProbeRes.diagnostics.verificationMode, 'percent_decoded');
        // Ensure zero rewards were stored by probe
        assert.strictEqual(Object.keys(quotaSvc.state.rewards).length, 0);
        assert.strictEqual(Object.keys(quotaSvc.state.transactions).length, 0);

        // Forged signature with percent-encoded prefix must STILL be rejected with 403
        const forgedTink = await ssv.verifyCallback({
            originalUrl: `/api/v1/ads/admob-ssv?${testDataPrefix}&signature=${badSig}&key_id=${KEY_ID}`,
            query: {
                ad_network: '5450213213286189855',
                ad_unit: '1234567890',
                custom_data: 'test_data',
                reward_amount: '1',
                reward_item: 'AI Answer',
                timestamp: String(nowMs),
                transaction_id: 'probe-tx-custom-forged',
                user_id: 'test_user',
                signature: badSig,
                key_id: KEY_ID
            }
        });
        assert.strictEqual(forgedTink.valid, false);
        assert.strictEqual(forgedTink.statusCode, 403);
        assert.strictEqual(forgedTink.errorCode, 'SSV_INVALID_SIGNATURE');
        passed++;
    }

    // 8. UTC window helper sanity check
    {
        const sample = Date.UTC(2026, 11, 21, 23, 30, 0);
        const win = getUtcDayWindow(sample);
        assert.strictEqual(win.dateKey, '2026-12-21');
        assert.strictEqual(win.resetAtIso, '2026-12-22T00:00:00.000Z');
        passed++;
    }

    // 9. deleteUserData deletes only the target user's quota, reward intents, and linked transactions
    {
        const nowMs = Date.UTC(2026, 11, 22, 10, 0, 0);
        const ssv = new AdMobSsvService({
            enabled: true,
            expectedAdUnitId: `ca-app-pub-7053398139042366/${PROD_UNIT_NUMERIC}`,
            staticKeys: { [KEY_ID]: PUBLIC_PEM },
            clock: () => nowMs
        });
        const quotaSvc = new DailyQuotaService({
            mode: 'memory',
            ssvService: ssv,
            freeDailyLimit: 3,
            proDailyLimit: 30,
            providerDailyLimit: 200,
            clock: () => nowMs
        });

        await assert.rejects(
            () => quotaSvc.deleteUserData(''),
            (e) => e.statusCode === 401 && e.errorCode === 'AI_AUTH_ERROR'
        );

        const intentA = await quotaSvc.createRewardIntent({
            userId: 'user-del-a',
            clientMessageId: 'del-a-1',
            message: 'Question A'
        });
        const cbA = await ssv.verifyCallback(signSsvQuery({
            customData: intentA.rewardNonce,
            timestamp: nowMs,
            transactionId: 'tx-del-a-1',
            userId: 'user-del-a'
        }));
        await quotaSvc.recordVerifiedSsvReward(cbA.reward);
        const resA = await quotaSvc.reserveQuota({
            userId: 'user-del-a',
            tier: 'FREE',
            requestId: 'req-del-a',
            idempotencyKey: 'user-del-a:1',
            clientMessageId: 'del-a-1',
            message: 'Question A',
            rewardNonce: intentA.rewardNonce
        });
        await quotaSvc.commitQuota({
            userId: 'user-del-a',
            reservationId: resA.reservationId,
            providerName: 'gemini',
            tier: 'FREE'
        });

        const intentB = await quotaSvc.createRewardIntent({
            userId: 'user-keep-b',
            clientMessageId: 'keep-b-1',
            message: 'Question B'
        });
        const cbB = await ssv.verifyCallback(signSsvQuery({
            customData: intentB.rewardNonce,
            timestamp: nowMs,
            transactionId: 'tx-keep-b-1',
            userId: 'user-keep-b'
        }));
        await quotaSvc.recordVerifiedSsvReward(cbB.reward);

        const delResult = await quotaSvc.deleteUserData('user-del-a');
        assert.strictEqual(delResult.deletedUserQuota, true);
        assert.strictEqual(delResult.deletedRewardCount, 1);
        assert.strictEqual(delResult.deletedTransactionCount, 1);
        assert.ok(delResult.antiReplayHashesRetained >= 1);

        // Retrying deletion is safe and idempotent
        const delRetry = await quotaSvc.deleteUserData('user-del-a');
        assert.strictEqual(delRetry.deletedUserQuota, false);
        assert.strictEqual(delRetry.deletedRewardCount, 0);
        assert.strictEqual(delRetry.deletedTransactionCount, 0);

        // User A's quota & reward intent are gone
        const statusA = await quotaSvc.getRewardStatus({ userId: 'user-del-a', nonce: intentA.rewardNonce });
        assert.strictEqual(statusA.found, false);

        // Replaying User A's deleted AdMob transaction ID even on a brand-new intent is BLOCKED
        const newIntent = await quotaSvc.createRewardIntent({
            userId: 'user-replay-try',
            clientMessageId: 'rep-1',
            message: 'Attempt replay'
        });
        const replayCb = await ssv.verifyCallback(signSsvQuery({
            customData: newIntent.rewardNonce,
            timestamp: nowMs,
            transactionId: 'tx-del-a-1',
            userId: 'user-replay-try'
        }));
        const replayAfterDelete = await quotaSvc.recordVerifiedSsvReward(replayCb.reward);
        assert.strictEqual(replayAfterDelete.accepted, false);
        assert.strictEqual(replayAfterDelete.errorCode, 'REWARD_REPLAY_DETECTED');

        // User B's reward intent remains intact
        const statusB = await quotaSvc.getRewardStatus({ userId: 'user-keep-b', nonce: intentB.rewardNonce });
        assert.strictEqual(statusB.found, true);
        assert.strictEqual(statusB.verified, true);
        passed++;
    }

    console.log(`ALL_DAILY_QUOTA_AND_SSV_TESTS_PASSED (${passed} test groups)`);
}

runTests()
    .then(() => process.exit(0))
    .catch((err) => {
        console.error('QUOTA_SSV_TEST_FAILED:', err);
        process.exit(1);
    });

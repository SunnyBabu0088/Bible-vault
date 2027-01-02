/**
 * Comprehensive tests for Provider-Independent Age Verification Architecture.
 * Covers: verified adults (AgeKey ES256 JWT + Play Age Signals), minors, unknown users,
 * account switching isolation, invalid/expired/replayed tokens, provider outages,
 * India unavailable fallback to manual review, no repeated prompts, revocation/revalidation,
 * and strict zero-PII / zero-ad-use separation.
 */

const assert = require('assert');
const crypto = require('crypto');
const http = require('http');

process.env.NODE_ENV = 'test';
process.env.SILENT_LOGS = 'true';

const { AgePolicyService } = require('./services/agePolicyService');
const {
    AgeVerificationProviderService,
    PlayAgeSignalsAdapter,
    AgeKeyOidcAdapter
} = require('./services/ageVerificationProviderService');

function b64url(input) {
    return Buffer.from(input).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function signEs256Jwt(payload, privateKey, kid = 'k1') {
    const header = { alg: 'ES256', typ: 'JWT', kid };
    const headEnc = b64url(JSON.stringify(header));
    const bodyEnc = b64url(JSON.stringify(payload));
    const signer = crypto.createSign('SHA256');
    signer.update(`${headEnc}.${bodyEnc}`);
    signer.end();
    const sig = signer.sign({ key: privateKey, dsaEncoding: 'ieee-p1363' });
    return `${headEnc}.${bodyEnc}.${b64url(sig)}`;
}

async function runTests() {
    const fixedNow = 1767000000000;
    const nowSec = Math.floor(fixedNow / 1000);
    const { privateKey, publicKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'P-256' });
    const publicPem = publicKey.export({ type: 'spki', format: 'pem' });
    const { privateKey: wrongPriv } = crypto.generateKeyPairSync('ec', { namedCurve: 'P-256' });

    const ageSvc = new AgePolicyService({ mode: 'memory', clock: () => fixedNow });

    let playVerifierImpl = async () => ({ status: 'unavailable', reason: 'REGION_SIGNAL_UNAVAILABLE' });
    const playAdapter = new PlayAgeSignalsAdapter({
        enabled: true,
        serverVerifier: (args) => playVerifierImpl(args)
    });

    const ageKeyAdapter = new AgeKeyOidcAdapter({
        enabled: true,
        clientId: 'biblenova-android',
        issuer: 'https://api.agekey.org/v1/oidc/use',
        publicKeysByKid: { k1: publicPem },
        clock: () => fixedNow
    });

    const svc = new AgeVerificationProviderService({
        agePolicyService: ageSvc,
        playAgeSignalsAdapter: playAdapter,
        ageKeyAdapter
    });

    // 1. Provider catalog exposes sanitized metadata & fallback manual_review
    const list = svc.listProviders();
    assert.ok(list.some((p) => p.id === 'play_age_signals' && p.allowsAds === false && p.allowsAnalytics === false));
    assert.ok(list.some((p) => p.id === 'agekey_oidc' && p.requiresCustomTabs === true));
    assert.ok(list.some((p) => p.id === 'manual_review' && p.isFallback === true));

    // 2. AgeKey verified adult (real ES256 signature) -> verified, NO auto ads/analytics, NO raw JWT stored
    const adultNonce = (await svc.issueChallenge('uid-adult-1')).nonce;
    const adultToken = signEs256Jwt({
        iss: 'https://api.agekey.org/v1/oidc/use',
        aud: 'biblenova-android',
        exp: nowSec + 300,
        nonce: adultNonce,
        jti: 'jti-001',
        age_thresholds: { '18': true }
    }, privateKey);
    const verifiedAdult = await svc.verifyAndApply({
        userId: 'uid-adult-1',
        providerId: 'agekey_oidc',
        assertion: adultToken,
        nonce: adultNonce
    });
    assert.strictEqual(verifiedAdult.verificationState, 'verified');
    assert.strictEqual(verifiedAdult.alreadyVerified, false);
    assert.strictEqual(verifiedAdult.agePolicy.aiAgeEligible, true);
    assert.strictEqual(verifiedAdult.agePolicy.adAgeEligible, false);
    assert.strictEqual(verifiedAdult.agePolicy.analyticsAgeEligible, false);
    assert.strictEqual(verifiedAdult.agePolicy.verificationSource, 'AGEKEY_OIDC');
    assert.ok(verifiedAdult.agePolicy.evidenceRef.startsWith('agekey:'));
    assert.ok(!verifiedAdult.agePolicy.evidenceRef.includes(adultToken));

    // 3. Avoids repeated verification prompts for already-verified user
    const recheck = await svc.verifyAndApply({
        userId: 'uid-adult-1',
        providerId: 'agekey_oidc',
        assertion: 'ignored-because-already-verified',
        nonce: 'nonce-unused'
    });
    assert.strictEqual(recheck.verificationState, 'verified');
    assert.strictEqual(recheck.alreadyVerified, true);

    // 4. Account switching isolation: uid-other remains unknown/restricted
    const otherUser = await ageSvc.getPolicy('uid-other');
    assert.strictEqual(otherUser.verificationStatus, 'unverified');
    assert.strictEqual(otherUser.aiAgeEligible, false);
    assert.strictEqual(otherUser.effectiveEligibilityBand, 'UNKNOWN');

    // 5. Replayed nonce strictly rejected (409)
    await assert.rejects(
        () => svc.verifyAndApply({
            userId: 'uid-adult-1',
            providerId: 'agekey_oidc',
            assertion: adultToken,
            nonce: adultNonce,
            forceRevalidate: true
        }),
        (e) => e.statusCode === 409 && e.errorCode === 'AGE_NONCE_REPLAYED'
    );

    // 6. Invalid signature, wrong audience, expired token strictly rejected
    const badSig = signEs256Jwt({
        iss: 'https://api.agekey.org/v1/oidc/use', aud: 'biblenova-android', exp: nowSec + 300, nonce: 'nonce-badsig-1', age_over_18: true
    }, wrongPriv);
    await assert.rejects(() => svc.verifyAndApply({ userId: 'uid-bad', providerId: 'agekey_oidc', assertion: badSig, nonce: 'nonce-badsig-1' }), /signature/i);

    const wrongAud = signEs256Jwt({
        iss: 'https://api.agekey.org/v1/oidc/use', aud: 'other-app', exp: nowSec + 300, nonce: 'nonce-aud-0001', age_over_18: true
    }, privateKey);
    await assert.rejects(() => svc.verifyAndApply({ userId: 'uid-aud', providerId: 'agekey_oidc', assertion: wrongAud, nonce: 'nonce-aud-0001' }), /audience/i);

    const expired = signEs256Jwt({
        iss: 'https://api.agekey.org/v1/oidc/use', aud: 'biblenova-android', exp: nowSec - 10, nonce: 'nonce-exp-0001', age_over_18: true
    }, privateKey);
    await assert.rejects(() => svc.verifyAndApply({ userId: 'uid-exp', providerId: 'agekey_oidc', assertion: expired, nonce: 'nonce-exp-0001' }), /expired/i);

    // 7. Verified minor via AgeKey -> restricted band, NO AI, NO ads
    const minorNonce = (await svc.issueChallenge('uid-minor')).nonce;
    const minorToken = signEs256Jwt({
        iss: 'https://api.agekey.org/v1/oidc/use', aud: 'biblenova-android', exp: nowSec + 300, nonce: minorNonce, age_thresholds: { '18': false }
    }, privateKey);
    const minorRes = await svc.verifyAndApply({ userId: 'uid-minor', providerId: 'agekey_oidc', assertion: minorToken, nonce: minorNonce });
    assert.strictEqual(minorRes.verificationState, 'rejected');
    assert.strictEqual(minorRes.agePolicy.isAgeVerified, false);
    assert.strictEqual(minorRes.agePolicy.aiAgeEligible, false);
    assert.strictEqual(minorRes.agePolicy.adAgeEligible, false);

    // 8. India unavailable / Play Age Signals outage -> fails closed to unavailable + manual_review fallback
    const indiaRes = await svc.verifyAndApply({ userId: 'uid-india', providerId: 'play_age_signals', assertion: 'sig-1' });
    assert.strictEqual(indiaRes.verificationState, 'unavailable');
    assert.strictEqual(indiaRes.reason, 'REGION_SIGNAL_UNAVAILABLE');
    assert.strictEqual(indiaRes.fallbackProvider, 'manual_review');
    assert.strictEqual((await ageSvc.getPolicy('uid-india')).isAgeVerified, false);

    playVerifierImpl = async () => { throw new Error('upstream timeout'); };
    const outageRes = await svc.verifyAndApply({ userId: 'uid-india', providerId: 'play_age_signals', assertion: 'sig-2' });
    assert.strictEqual(outageRes.verificationState, 'unavailable');
    assert.strictEqual(outageRes.reason, 'PROVIDER_ERROR');

    // 9. Play Age Signals adult confirmation -> AI eligible, ads/analytics/personalization STRICTLY FALSE
    playVerifierImpl = async () => ({ status: 'verified', ageBand: 'ADULT_18_PLUS', attestationId: 'att-1' });
    const playAdult = await svc.verifyAndApply({ userId: 'uid-play-adult', providerId: 'play_age_signals', assertion: 'sig-ok' });
    assert.strictEqual(playAdult.verificationState, 'verified');
    assert.strictEqual(playAdult.agePolicy.aiAgeEligible, true);
    assert.strictEqual(playAdult.agePolicy.adAgeEligible, false);
    assert.strictEqual(playAdult.agePolicy.analyticsAgeEligible, false);
    assert.strictEqual(playAdult.agePolicy.personalizationAllowed, false);
    assert.strictEqual(playAdult.agePolicy.ageSignalDataUsedForAds, false);

    // 10. Revocation immediately removes eligibility; fresh admin review required after revocation
    const revoked = await ageSvc.revokeVerifiedEligibility({ userId: 'uid-adult-1', revokedBy: 'ops', reason: 'Revalidation check' });
    assert.strictEqual(revoked.verificationStatus, 'revoked');
    assert.strictEqual(revoked.aiAgeEligible, false);
    await assert.rejects(() => svc.issueChallenge('uid-adult-1'), e => e.errorCode === 'AGE_CHALLENGE_BLOCKED');
    assert.strictEqual((await ageSvc.getPolicy('uid-adult-1')).verificationStatus, 'revoked');

    // 11. Restart & multi-instance nonce replay protection using shared Firestore transaction store
    {
        const sharedDocs = new Map();
        const fakeFirestoreDb = {
            collection: (col) => ({
                doc: (id) => ({ _key: `${col}/${id}` })
            }),
            runTransaction: async (fn) => {
                const tx = {
                    get: async (ref) => ({ exists: sharedDocs.has(ref._key), data: () => sharedDocs.get(ref._key) }),
                    set: (ref, data) => { sharedDocs.set(ref._key, data); }
                };
                return fn(tx);
            }
        };
        const instanceA = new AgeKeyOidcAdapter({
            enabled: true, clientId: 'biblenova-android', issuer: 'https://api.agekey.org/v1/oidc/use',
            publicKeysByKid: { k1: publicPem }, clock: () => fixedNow, firestoreDb: fakeFirestoreDb, storeMode: 'firestore'
        });
        const instanceB = new AgeKeyOidcAdapter({
            enabled: true, clientId: 'biblenova-android', issuer: 'https://api.agekey.org/v1/oidc/use',
            publicKeysByKid: { k1: publicPem }, clock: () => fixedNow, firestoreDb: fakeFirestoreDb, storeMode: 'firestore'
        });
        const restartNonce = (await instanceA.issueChallenge('uid-r1')).nonce;
        const restartToken = signEs256Jwt({
            iss: 'https://api.agekey.org/v1/oidc/use', aud: 'biblenova-android', exp: nowSec + 300, nonce: restartNonce, jti: 'jti-r1', age_over_18: true
        }, privateKey);
        const first = await instanceA.verify({ userId: 'uid-r1', assertion: restartToken, nonce: restartNonce });
        assert.strictEqual(first.status, 'verified');
        // Fresh second instance MUST reject the replayed nonce via shared Firestore doc
        await assert.rejects(
            () => instanceB.verify({ userId: 'uid-r1', assertion: restartToken, nonce: restartNonce }),
            (e) => e.statusCode === 409 && e.errorCode === 'AGE_NONCE_REPLAYED'
        );
        // Unavailable nonce store MUST fail closed with 503
        const brokenAdapter = new AgeKeyOidcAdapter({
            enabled: true, clientId: 'biblenova-android', issuer: 'https://api.agekey.org/v1/oidc/use',
            publicKeysByKid: { k1: publicPem }, clock: () => fixedNow, firestoreDb: null, storeMode: 'firestore'
        });
        await assert.rejects(
            () => brokenAdapter.verify({ userId: 'uid-r2', assertion: restartToken, nonce: restartNonce }),
            (e) => e.statusCode === 503 && e.errorCode === 'AGE_NONCE_STORE_UNAVAILABLE'
        );
    }

    // 12. Disabled default adapters MUST return unavailable and NEVER grant access
    {
        const disabledPlay = new PlayAgeSignalsAdapter({ enabled: false });
        const disabledAgeKey = new AgeKeyOidcAdapter({ enabled: false });
        assert.strictEqual((await disabledPlay.verify({ userId: 'uid-d', assertion: 'any' })).status, 'unavailable');
        assert.strictEqual((await disabledAgeKey.verify({ userId: 'uid-d', assertion: 'any', nonce: '12345678' })).status, 'unavailable');
    }

    playVerifierImpl = async () => ({ status: 'unavailable' });
    await ageSvc.submitCorrectionRequest({ userId: 'uid-wait', requestedAgeBand: 'ADULT_18_PLUS', reason: 'Review requested' });
    for (const providerId of ['manual_review', 'play_age_signals']) {
        const pending = await svc.verifyAndApply({ userId: 'uid-wait', providerId });
        assert.strictEqual(pending.verificationState, 'pending_review');
        assert.strictEqual(pending.fallbackRequired, false);
    }

    const timed = new AgeKeyOidcAdapter({
        enabled: true, clientId: 'test', clock: () => fixedNow,
        jwtVerifier: ({ expectedNonce }) => ({ nonce: expectedNonce, age_over_18: true })
    });
    const check = (userId, nonce) => timed.verify({ userId, nonce, assertion: 'fixture' });
    const invalid = e => e.errorCode === 'AGE_CHALLENGE_INVALID';
    await assert.rejects(() => check('a', 'unissued-nonce'), invalid);
    const one = await timed.issueChallenge('a');
    await assert.rejects(() => check('b', one.nonce), invalid);
    const two = await timed.issueChallenge('a');
    await assert.rejects(() => check('a', one.nonce), invalid);
    timed.clock = () => two.expiresAtMillis;
    await assert.rejects(() => check('a', two.nonce), invalid);
    await assert.rejects(() => new AgeKeyOidcAdapter({ enabled: false }).issueChallenge('a'),
        e => e.errorCode === 'AGE_PROVIDER_UNAVAILABLE');
    const three = await timed.issueChallenge('a');
    timed.jwtVerifier = () => ({ nonce: three.nonce, age_over_18: true, age_thresholds: { '18': false } });
    assert.strictEqual((await check('a', three.nonce)).status, 'rejected');

    // 13. Unconfigured default adapters fail closed on server.js HTTP routes
    const { app } = require('./server');
    const srv = http.createServer(app);
    await new Promise((r) => srv.listen(0, '127.0.0.1', r));
    const port = srv.address().port;
    const reqJson = (method, p, body) => new Promise((resolve, reject) => {
        const s = body ? JSON.stringify(body) : '';
        const req = http.request({
            hostname: '127.0.0.1', port, path: p, method, agent: false,
            headers: body ? { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(s) } : {}
        }, (res) => {
            let d = '';
            res.on('data', (c) => { d += c; });
            res.on('end', () => resolve({ status: res.statusCode, body: JSON.parse(d) }));
        });
        req.on('error', reject);
        if (body) req.write(s);
        req.end();
    });
    try {
        // In test DEV mode without Firebase creds, requireVerifiedFirebaseUser rejects anonymous/dev callers with 401
        const prov = await reqJson('GET', '/api/v1/age-policy/providers');
        assert.strictEqual(prov.status, 401);
        const challenge = await reqJson('POST', '/api/v1/age-policy/challenge', {});
        assert.strictEqual(challenge.status, 401);
        const ver = await reqJson('POST', '/api/v1/age-policy/verify', { provider: 'agekey_oidc', ageBand: 'ADULT_18_PLUS' });
        assert.strictEqual(ver.status, 401);
    } finally {
        if (typeof srv.closeAllConnections === 'function') srv.closeAllConnections();
        await new Promise((r) => srv.close(r));
    }

    console.log('ALL_AGE_VERIFICATION_PROVIDER_TESTS_PASSED (13 scenarios)');
}

runTests().catch((err) => {
    console.error('AGE_VERIFICATION_PROVIDER_TEST_FAILED:', err);
    process.exit(1);
});

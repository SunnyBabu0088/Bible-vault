/**
 * Provider-Independent Age Verification Service
 *
 * Scalable adapter architecture supporting:
 * 1. `play_age_signals` (Google Play Age Signals API — free, API 23+, region-limited;
 *    strictly prohibited from advertising, analytics, or personalization).
 * 2. `agekey_oidc` (OpenAge AgeKey — OIDC/FIDO2 reusable passkey credential via Chrome Custom Tabs;
 *    verifies signed `id_token` boolean age thresholds without storing DOB/ID/selfies).
 * 3. `manual_review` (Always-available zero-cost fallback via `adminAgePolicy.js`).
 *
 * Security invariants:
 * - NEVER approves self-declared age, email address, reviewer status, or Google Sign-In alone.
 * - NEVER stores raw identity documents, exact DOB, Aadhaar numbers, facial images, or raw JWTs.
 * - Returns explicit normalized states: `verified`, `pending_review`, `rejected`, `revoked`, `unavailable`.
 * - Enforces single-use nonce anti-replay for cryptographic assertions.
 * - Skips redundant re-verification when an account is already validly `verified` (unless revalidation forced).
 * - Fails closed on disabled/unconfigured providers, outages, unsupported regions, or invalid tokens.
 */

const crypto = require('crypto');
const { AgePolicyError } = require('./agePolicyService');

const MAX_SEEN_NONCES = 5000;

function sha256Short(input, prefix) {
    const hash = crypto.createHash('sha256').update(String(input || '')).digest('hex').slice(0, 24);
    return `${prefix}:${hash}`;
}

function base64UrlDecodeJson(segment) {
    const normalized = String(segment || '').replace(/-/g, '+').replace(/_/g, '/');
    const pad = normalized.length % 4 ? '='.repeat(4 - (normalized.length % 4)) : '';
    return JSON.parse(Buffer.from(normalized + pad, 'base64').toString('utf8'));
}

/**
 * Default strict JWT verifier using Node built-in `crypto` (RS256/ES256 only; rejects `none`/HS256 confusion).
 * Requires caller/provider to supply PEM public keys indexed by `kid` (or single PEM key).
 */
function verifySignedJwtWithKeys({ token, publicKeysByKid = {}, expectedIssuer, expectedAudience, expectedNonce, nowMs = Date.now() }) {
    if (!token || typeof token !== 'string') {
        throw new AgePolicyError('Missing signed verification token.', { statusCode: 400, errorCode: 'AGE_TOKEN_INVALID' });
    }
    const parts = token.split('.');
    if (parts.length !== 3) {
        throw new AgePolicyError('Malformed verification token.', { statusCode: 400, errorCode: 'AGE_TOKEN_INVALID' });
    }
    let header, payload;
    try {
        header = base64UrlDecodeJson(parts[0]);
        payload = base64UrlDecodeJson(parts[1]);
    } catch {
        throw new AgePolicyError('Unreadable verification token payload.', { statusCode: 400, errorCode: 'AGE_TOKEN_INVALID' });
    }
    if (header.alg !== 'RS256' && header.alg !== 'ES256') {
        throw new AgePolicyError('Unsupported token signing algorithm.', { statusCode: 401, errorCode: 'AGE_TOKEN_INVALID_ALG' });
    }
    const keyPem = (header.kid && publicKeysByKid[header.kid]) || publicKeysByKid.default || null;
    if (!keyPem) {
        throw new AgePolicyError('Verification token signing key could not be verified.', { statusCode: 401, errorCode: 'AGE_TOKEN_UNKNOWN_KEY' });
    }

    const signedData = `${parts[0]}.${parts[1]}`;
    const sigBuf = Buffer.from(parts[2].replace(/-/g, '+').replace(/_/g, '/'), 'base64');
    const verify = crypto.createVerify('SHA256');
    verify.update(signedData);
    verify.end();
    const ok = verify.verify(
        { key: keyPem, ...(header.alg === 'ES256' ? { dsaEncoding: 'ieee-p1363' } : {}) },
        sigBuf
    );
    if (!ok) {
        throw new AgePolicyError('Verification token signature is invalid.', { statusCode: 401, errorCode: 'AGE_TOKEN_BAD_SIGNATURE' });
    }

    const nowSec = Math.floor(nowMs / 1000);
    if (expectedIssuer && payload.iss !== expectedIssuer) {
        throw new AgePolicyError('Verification token issuer mismatch.', { statusCode: 401, errorCode: 'AGE_TOKEN_INVALID_ISS' });
    }
    const aud = payload.aud;
    const audMatches = Array.isArray(aud) ? aud.includes(expectedAudience) : aud === expectedAudience;
    if (expectedAudience && !audMatches) {
        throw new AgePolicyError('Verification token audience mismatch.', { statusCode: 401, errorCode: 'AGE_TOKEN_INVALID_AUD' });
    }
    if (typeof payload.exp !== 'number' || payload.exp <= nowSec) {
        throw new AgePolicyError('Verification token has expired.', { statusCode: 401, errorCode: 'AGE_TOKEN_EXPIRED' });
    }
    if (expectedNonce && payload.nonce !== expectedNonce) {
        throw new AgePolicyError('Verification token nonce mismatch.', { statusCode: 401, errorCode: 'AGE_TOKEN_NONCE_MISMATCH' });
    }
    return payload;
}

class PlayAgeSignalsAdapter {
    constructor(options = {}) {
        this.id = 'play_age_signals';
        this.verificationSource = 'PLAY_AGE_SIGNALS';
        this.enabled = options.enabled !== undefined ? Boolean(options.enabled) : process.env.PLAY_AGE_SIGNALS_ENABLED === 'true';
        // Plug in a real Google Play server-side attestation verifier once available.
        // Without a trusted server verifier, raw client claims are NEVER accepted.
        this.serverVerifier = typeof options.serverVerifier === 'function' ? options.serverVerifier : null;
    }

    isConfigured() {
        return Boolean(this.enabled && this.serverVerifier);
    }

    describe() {
        return {
            id: this.id,
            enabled: this.enabled,
            configured: this.isConfigured(),
            verificationSource: this.verificationSource,
            allowsAds: false, // STRICT PROHIBITION: Play Age Signals terms forbid ads/analytics/profiling
            allowsAnalytics: false,
            requiresCustomTabs: false,
            supportsIndiaMandatorySignals: false,
            note: 'Free (API 23+). Region-limited mandatory signals; returns unavailable when Play provides no signal. Cannot be used for ads or analytics.'
        };
    }

    async verify({ userId, assertion }) {
        if (!this.enabled) {
            return { status: 'unavailable', reason: 'PROVIDER_DISABLED', provider: this.id };
        }
        if (!this.serverVerifier) {
            return { status: 'unavailable', reason: 'SERVER_VERIFIER_NOT_CONFIGURED', provider: this.id };
        }
        if (!assertion) {
            return { status: 'unavailable', reason: 'MISSING_SIGNAL_ASSERTION', provider: this.id };
        }
        let verified;
        try {
            verified = await this.serverVerifier({ userId, assertion });
        } catch (err) {
            return { status: 'unavailable', reason: 'PROVIDER_ERROR', provider: this.id };
        }
        if (!verified || verified.status === 'unavailable' || !verified.ageBand) {
            return { status: 'unavailable', reason: verified?.reason || 'REGION_SIGNAL_UNAVAILABLE', provider: this.id };
        }
        const band = String(verified.ageBand).trim().toUpperCase();
        if (!['UNDER_13', 'AGE_13_15', 'AGE_16_17', 'ADULT_18_PLUS'].includes(band)) {
            return { status: 'unavailable', reason: 'UNKNOWN_AGE_BAND', provider: this.id };
        }
        return {
            status: 'verified',
            verifiedAgeBand: band,
            verificationSource: this.verificationSource,
            evidenceRef: sha256Short(verified.attestationId || `${userId}:${band}`, 'play-sig'),
            allowsAds: false,
            allowsAnalytics: false,
            provider: this.id
        };
    }
}

class AgeKeyOidcAdapter {
    constructor(options = {}) {
        this.id = 'agekey_oidc';
        this.verificationSource = 'AGEKEY_OIDC';
        this.enabled = options.enabled !== undefined ? Boolean(options.enabled) : process.env.AGEKEY_ENABLED === 'true';
        this.issuer = options.issuer || process.env.AGEKEY_OIDC_ISSUER || 'https://api.agekey.org/v1/oidc/use';
        this.clientId = options.clientId || process.env.AGEKEY_CLIENT_ID || '';
        this.jwtVerifier = typeof options.jwtVerifier === 'function' ? options.jwtVerifier : null;
        this.publicKeysByKid = options.publicKeysByKid || null;
        this.clock = options.clock || (() => Date.now());
        this.firestoreDb = options.firestoreDb || null;
        this.storeMode = options.storeMode || (this.firestoreDb ? 'firestore' : 'memory');
        this.nonceTtlMs = 5 * 60 * 1000;
        this.challenges = new Map();
    }

    // Only the latest challenge for an account may be redeemed. Expiry is
    // enforced here even when Firestore TTL cleanup has not run.
    async changeChallenge(uid, transition) {
        if (typeof uid !== 'string' || !uid.trim()) {
            throw new AgePolicyError('Sign in required.', { statusCode: 401, errorCode: 'AI_AUTH_ERROR' });
        }
        const key = crypto.createHash('sha256').update('agekey:v1:' + uid.trim()).digest('hex');
        const unavailable = () => new AgePolicyError('Verification store unavailable.', {
            statusCode: 503, errorCode: 'AGE_NONCE_STORE_UNAVAILABLE'
        });
        if (this.storeMode === 'memory' && process.env.NODE_ENV !== 'production') {
            if (this.challenges.size >= MAX_SEEN_NONCES) {
                const now = this.clock();
                for (const [id, value] of this.challenges) {
                    if (value.expiresAtMillis <= now) this.challenges.delete(id);
                }
                if (!this.challenges.has(key) && this.challenges.size >= MAX_SEEN_NONCES) throw unavailable();
            }
            this.challenges.set(key, transition(this.challenges.get(key)));
            return;
        }
        if (this.storeMode !== 'firestore' || !this.firestoreDb) throw unavailable();
        try {
            const ref = this.firestoreDb.collection('age_verification_nonces').doc(key);
            await this.firestoreDb.runTransaction(async tx => {
                const doc = await tx.get(ref);
                tx.set(ref, transition(doc.exists ? doc.data() : undefined));
            });
        } catch (err) {
            if (err instanceof AgePolicyError) throw err;
            throw unavailable();
        }
    }

    async issueChallenge(userId) {
        if (!this.isConfigured()) {
            throw new AgePolicyError('Verification unavailable.', { statusCode: 503, errorCode: 'AGE_PROVIDER_UNAVAILABLE' });
        }
        const nonce = crypto.randomBytes(32).toString('base64url');
        const nonceHash = crypto.createHash('sha256').update(nonce).digest('hex');
        const expiresAtMillis = this.clock() + this.nonceTtlMs;
        await this.changeChallenge(userId, () => ({
            nonceHash, consumed: false, expiresAtMillis, expiresAt: new Date(expiresAtMillis)
        }));
        return { nonce, expiresAtMillis, provider: this.id };
    }

    async consumeNonceAtomically(userId, rawNonce) {
        const hash = crypto.createHash('sha256').update(rawNonce).digest('hex');
        await this.changeChallenge(userId, record => {
            if (!record || record.nonceHash !== hash || !Number.isFinite(record.expiresAtMillis)
                || record.expiresAtMillis <= this.clock()) {
                throw new AgePolicyError('Invalid or expired verification challenge.', {
                    statusCode: 401, errorCode: 'AGE_CHALLENGE_INVALID'
                });
            }
            if (record.consumed !== false) {
                throw new AgePolicyError('Challenge already used.', { statusCode: 409, errorCode: 'AGE_NONCE_REPLAYED' });
            }
            return { ...record, consumed: true };
        });
    }

    isConfigured() {
        return Boolean(this.enabled && this.clientId && (this.jwtVerifier || this.publicKeysByKid));
    }

    describe() {
        return {
            id: this.id,
            enabled: this.enabled,
            configured: this.isConfigured(),
            verificationSource: this.verificationSource,
            allowsAds: false, // Keep ad eligibility separate under explicit user consent
            allowsAnalytics: false,
            requiresCustomTabs: true,
            supportsIndiaMandatorySignals: false,
            note: 'OIDC/FIDO2 passkey credential (Chrome Custom Tabs). "Use" is free; first-time "Create" requires a partner verifier.'
        };
    }

    async verify({ userId, assertion, nonce }) {
        if (!this.enabled) {
            return { status: 'unavailable', reason: 'PROVIDER_DISABLED', provider: this.id };
        }
        if (!this.isConfigured()) {
            return { status: 'unavailable', reason: 'AGEKEY_NOT_CONFIGURED', provider: this.id };
        }
        if (!assertion || typeof assertion !== 'string') {
            return { status: 'rejected', reason: 'MISSING_ID_TOKEN', provider: this.id };
        }
        if (!nonce || typeof nonce !== 'string' || nonce.trim().length < 8) {
            return { status: 'rejected', reason: 'MISSING_NONCE', provider: this.id };
        }
        const trimmedNonce = nonce.trim();

        let claims;
        try {
            if (this.jwtVerifier) {
                claims = await this.jwtVerifier({
                    token: assertion,
                    expectedIssuer: this.issuer,
                    expectedAudience: this.clientId,
                    expectedNonce: trimmedNonce,
                    nowMs: this.clock()
                });
            } else {
                claims = verifySignedJwtWithKeys({
                    token: assertion,
                    publicKeysByKid: this.publicKeysByKid,
                    expectedIssuer: this.issuer,
                    expectedAudience: this.clientId,
                    expectedNonce: trimmedNonce,
                    nowMs: this.clock()
                });
            }
        } catch (err) {
            if (err instanceof AgePolicyError) throw err;
            return { status: 'unavailable', reason: 'VERIFIER_OUTAGE', provider: this.id };
        }

        if (!claims || typeof claims !== 'object') {
            return { status: 'rejected', reason: 'INVALID_CLAIMS', provider: this.id };
        }

        if (claims.nonce !== trimmedNonce) {
            throw new AgePolicyError('Challenge mismatch.', { statusCode: 401, errorCode: 'AGE_TOKEN_NONCE_MISMATCH' });
        }
        // Persist consumed nonce atomically BEFORE granting eligibility
        // (Firestore-backed in production so restarts & multi-instance deploys cannot replay nonces).
        await this.consumeNonceAtomically(userId, trimmedNonce);

        // AgeKey returns boolean threshold assertions (never DOB or government ID)
        const over18 = claims.age_thresholds?.['18'] === true || claims.age_over_18 === true;
        const under18Explicit = claims.age_thresholds?.['18'] === false || claims.age_over_18 === false;
        const evidenceRef = sha256Short(`${claims.jti || trimmedNonce}:${userId}`, 'agekey');

        if (over18 && under18Explicit) return { status: 'rejected', reason: 'CONFLICTING_THRESHOLDS', provider: this.id };
        if (over18) {
            return {
                status: 'verified',
                verifiedAgeBand: 'ADULT_18_PLUS',
                verificationSource: this.verificationSource,
                evidenceRef,
                allowsAds: false,
                allowsAnalytics: false,
                provider: this.id
            };
        }
        if (under18Explicit) {
            // A failed threshold says nothing about the exact age group.
            return { status: 'rejected', reason: 'ADULT_THRESHOLD_NOT_MET', provider: this.id };
        }
        return {
            status: 'unavailable',
            reason: 'THRESHOLD_CLAIM_MISSING',
            provider: this.id
        };
    }
}

class AgeVerificationProviderService {
    constructor(options = {}) {
        if (!options.agePolicyService) {
            throw new Error('AgeVerificationProviderService requires agePolicyService.');
        }
        this.agePolicyService = options.agePolicyService;
        this.providers = new Map();

        const playAdapter = options.playAgeSignalsAdapter || new PlayAgeSignalsAdapter();
        const ageKeyAdapter = options.ageKeyAdapter || new AgeKeyOidcAdapter({
            firestoreDb: options.agePolicyService.firestoreDb || null,
            storeMode: options.agePolicyService.mode === 'firestore'
                ? 'firestore'
                : (options.agePolicyService.mode === 'memory' ? 'memory' : 'unavailable')
        });

        this.registerProvider(playAdapter);
        this.registerProvider(ageKeyAdapter);
    }

    async issueChallenge(uid) {
        const policy = await this.agePolicyService.getPolicy(uid);
        if (policy.isAgeVerified || ['revoked', 'rejected'].includes(policy.verificationStatus)) {
            throw new AgePolicyError('Account requires administrator review or is already verified.', {
                statusCode: 409, errorCode: 'AGE_CHALLENGE_BLOCKED'
            });
        }
        return this.providers.get('agekey_oidc').issueChallenge(uid);
    }

    registerProvider(adapter) {
        if (!adapter || !adapter.id) {
            throw new Error('Age verification adapter must define an id.');
        }
        this.providers.set(adapter.id, adapter);
    }

    listProviders() {
        const list = [];
        for (const adapter of this.providers.values()) {
            list.push(adapter.describe());
        }
        list.push({
            id: 'manual_review',
            enabled: true,
            configured: true,
            verificationSource: 'ADMIN_MANUAL_REVIEW',
            allowsAds: false,
            allowsAnalytics: false,
            requiresCustomTabs: false,
            supportsIndiaMandatorySignals: false,
            isFallback: true,
            note: 'Zero-cost manual verification fallback (requires independent non-PII evidence reference).'
        });
        return list;
    }

    /**
     * Verifies a user via a registered trusted provider.
     * - Rejects unauthenticated callers (401).
     * - Avoids repeated verification prompts when already `verified` (unless `forceRevalidate` is true).
     * - Preserves `revoked` & `pending_review` states honestly.
     * - NEVER accepts self-declaration or raw client `ageBand` claims.
     */
    async verifyAndApply({ userId, providerId, assertion, nonce, forceRevalidate = false }) {
        if (!userId || typeof userId !== 'string' || !userId.trim()) {
            throw new AgePolicyError('Authentication required.', { statusCode: 401, errorCode: 'AI_AUTH_ERROR' });
        }
        const uid = userId.trim();
        const currentPolicy = await this.agePolicyService.getPolicy(uid);

        // Avoid redundant external verification prompts for already-verified accounts
        if (currentPolicy.isAgeVerified && !forceRevalidate) {
            return {
                verificationState: 'verified',
                alreadyVerified: true,
                provider: currentPolicy.verificationSource,
                agePolicy: currentPolicy
            };
        }

        const key = String(providerId || '').trim().toLowerCase();
        const pending = {
            verificationState: 'pending_review', fallbackRequired: false,
            provider: 'manual_review', message: 'Review already pending. No further request needed.',
            agePolicy: currentPolicy
        };
        if (key === 'manual_review') {
            if (currentPolicy.verificationStatus === 'pending_review') return pending;
            return {
                verificationState: 'unavailable',
                fallbackRequired: true,
                provider: 'manual_review',
                message: 'Submit a manual review request via /api/v1/age-policy/correction-request.',
                agePolicy: currentPolicy
            };
        }

        const adapter = this.providers.get(key);
        if (!adapter) {
            throw new AgePolicyError('Unsupported age verification provider.', {
                statusCode: 400,
                errorCode: 'AGE_PROVIDER_UNSUPPORTED'
            });
        }

        const result = await adapter.verify({ userId: uid, assertion, nonce });
        if (result.status === 'unavailable') {
            if (currentPolicy.verificationStatus === 'pending_review') return pending;
            return {
                verificationState: 'unavailable',
                reason: result.reason,
                provider: key,
                fallbackProvider: 'manual_review',
                agePolicy: currentPolicy
            };
        }
        if (result.status === 'rejected') {
            return {
                verificationState: 'rejected',
                reason: result.reason,
                provider: key,
                fallbackProvider: 'manual_review',
                agePolicy: currentPolicy
            };
        }

        if (result.status !== 'verified') {
            return { verificationState: 'unavailable', provider: key, agePolicy: currentPolicy };
        }
        // Only cryptographically/authoritatively verified results update `user_age_policies`
        const updated = await this.agePolicyService.setVerifiedEligibility({
            userId: uid,
            verifiedAgeBand: result.verifiedAgeBand,
            verificationSource: result.verificationSource,
            evidenceRef: result.evidenceRef,
            verifiedBy: `provider:${key}`,
            note: `Automated ${key} verification`,
            // Strict separation: automated age providers NEVER auto-grant ad/analytics/personalization consent
            adConsentEligible: false,
            analyticsConsentEligible: false,
            allowPersonalization: false
        });
        return {
            verificationState: 'verified',
            alreadyVerified: false,
            provider: key,
            agePolicy: updated
        };
    }
}

module.exports = {
    AgeVerificationProviderService,
    PlayAgeSignalsAdapter,
    AgeKeyOidcAdapter,
    verifySignedJwtWithKeys
};

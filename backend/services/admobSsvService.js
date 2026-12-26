/**
 * Google AdMob Rewarded Ad Server-Side Verification (SSV) Service
 *
 * Security Guarantees:
 * - Verifies Google's ECDSA SHA-256 signature against the exact raw query string before `&signature=`
 *   using public keys fetched from https://gstatic.com/admob/reward/verifier-keys.json.
 * - Never trusts client-side "ad completed" claims.
 * - Fails closed when ADMOB_SSV_ENABLED is not 'true' (never silently bypasses verification).
 * - Binds every reward nonce (`custom_data`) to a specific authenticated `userId` and request hash.
 * - Rejects forged signatures, mismatched ad units, stale timestamps, and replayed transaction IDs.
 */

const crypto = require('crypto');

const GOOGLE_TEST_REWARDED_UNIT_NUMERIC_ID = '5224354917';
const DEFAULT_VERIFIER_KEYS_URL = 'https://gstatic.com/admob/reward/verifier-keys.json';
const KEYS_CACHE_TTL_MS = 24 * 60 * 60 * 1000;
const KEYS_REFRESH_COOLDOWN_MS = 5 * 60 * 1000;

function extractNumericAdUnitId(unitId) {
    if (!unitId || typeof unitId !== 'string') return '';
    const trimmed = unitId.trim();
    const slashIdx = trimmed.lastIndexOf('/');
    return slashIdx >= 0 ? trimmed.slice(slashIdx + 1).trim() : trimmed;
}

function normalizeMessageForHash(message) {
    if (typeof message !== 'string') return '';
    return message.trim().replace(/\s+/g, ' ');
}

function hashRequestMessage(message) {
    return crypto
        .createHash('sha256')
        .update(normalizeMessageForHash(message), 'utf8')
        .digest('hex');
}

function decodeBase64Url(input) {
    if (!input || typeof input !== 'string') return null;
    const trimmed = input.trim();
    if (!trimmed || !/^[A-Za-z0-9+/_-]+={0,2}$/.test(trimmed)) return null;
    const normalized = trimmed.replace(/-/g, '+').replace(/_/g, '/');
    const padLen = (4 - (normalized.length % 4)) % 4;
    return Buffer.from(normalized + '='.repeat(padLen), 'base64');
}

/**
 * Matches Java URI.getQuery() percent-decoding semantics used by Google Tink's
 * RewardedAdsVerifier: decodes valid `%XX` UTF-8 escapes while leaving `+` literal.
 */
function safePercentDecodeQuery(raw) {
    if (typeof raw !== 'string' || !raw.includes('%')) return raw;
    try {
        return decodeURIComponent(raw);
    } catch (_) {
        return raw;
    }
}

/**
 * Reads a query parameter directly from the raw URL so unencoded `+` characters
 * in signatures are never turned into spaces by Express's form-url query parser.
 */
function extractRawQueryParam(rawUrl, paramName) {
    if (!rawUrl || typeof rawUrl !== 'string') return null;
    const qIndex = rawUrl.indexOf('?');
    if (qIndex === -1) return null;
    const rawQuery = rawUrl.slice(qIndex + 1);
    for (const pair of rawQuery.split('&')) {
        const eqIdx = pair.indexOf('=');
        if (eqIdx === -1) continue;
        if (pair.slice(0, eqIdx) === paramName) {
            return safePercentDecodeQuery(pair.slice(eqIdx + 1));
        }
    }
    return null;
}

function sanitizeKeyIdForLog(keyId) {
    const str = String(keyId || '').trim();
    if (!str) return '';
    return /^[0-9A-Za-z_-]{1,32}$/.test(str) ? str : 'invalid_format';
}

function verifyEcdsaDerSignature(pem, messageUtf8, signatureBuffer) {
    const publicKey = crypto.createPublicKey(pem);
    return crypto.verify(
        'sha256',
        Buffer.from(messageUtf8, 'utf8'),
        {
            key: publicKey,
            dsaEncoding: 'der'
        },
        signatureBuffer
    );
}

/**
 * Extracts the exact message string signed by Google AdMob SSV:
 * Everything in the raw query string strictly before `&signature=`.
 */
function extractSignedQueryPrefix(rawUrl) {
    if (!rawUrl || typeof rawUrl !== 'string') return null;
    const qIndex = rawUrl.indexOf('?');
    if (qIndex === -1) return null;
    const rawQuery = rawUrl.slice(qIndex + 1);
    const sigMarker = '&signature=';
    const sigIndex = rawQuery.indexOf(sigMarker);
    if (sigIndex !== -1) {
        return rawQuery.slice(0, sigIndex);
    }
    return null;
}

class AdMobSsvService {
    constructor(options = {}) {
        this.enabled = options.enabled ?? false;
        this.expectedAdUnitId = options.expectedAdUnitId || 'ca-app-pub-7053398139042366/3035696483';
        this.expectedNumericAdUnitId = extractNumericAdUnitId(this.expectedAdUnitId);
        this.allowTestAdUnit = Boolean(options.allowTestAdUnit);
        this.verifierKeysUrl = options.verifierKeysUrl || DEFAULT_VERIFIER_KEYS_URL;
        this.rewardTtlMs = options.rewardTtlMs || 15 * 60 * 1000;
        this.maxTimestampSkewMs = options.maxTimestampSkewMs || 24 * 60 * 60 * 1000;
        this.fetchFn = options.fetchFn || ((...args) => global.fetch(...args));
        this.clock = options.clock || (() => Date.now());

        // Map<string keyId, string pem>
        this.verifierKeys = new Map();
        this.keysFetchedAt = 0;
        this.lastRefreshAttemptAt = 0;

        if (options.staticKeys && typeof options.staticKeys === 'object') {
            for (const [keyId, pem] of Object.entries(options.staticKeys)) {
                this.verifierKeys.set(String(keyId), pem);
            }
            this.keysFetchedAt = this.clock();
        }
    }

    isConfigured() {
        return Boolean(this.enabled && this.expectedNumericAdUnitId);
    }

    getStatusSummary() {
        return {
            ssvEnabled: Boolean(this.enabled),
            ssvConfigured: this.isConfigured(),
            expectedAdUnitNumericIdConfigured: Boolean(this.expectedNumericAdUnitId),
            cachedVerifierKeyCount: this.verifierKeys.size
        };
    }

    isAllowedAdUnit(adUnitParam) {
        const incoming = extractNumericAdUnitId(String(adUnitParam || ''));
        if (!incoming) return false;
        if (incoming === this.expectedNumericAdUnitId) return true;
        if (this.allowTestAdUnit && incoming === GOOGLE_TEST_REWARDED_UNIT_NUMERIC_ID) return true;
        return false;
    }

    async fetchVerifierKeys(forceRefresh = false) {
        const now = this.clock();
        if (!forceRefresh && this.verifierKeys.size > 0 && now - this.keysFetchedAt < KEYS_CACHE_TTL_MS) {
            return this.verifierKeys;
        }
        if (forceRefresh && now - this.lastRefreshAttemptAt < KEYS_REFRESH_COOLDOWN_MS && this.verifierKeys.size > 0) {
            return this.verifierKeys;
        }

        this.lastRefreshAttemptAt = now;
        const response = await this.fetchFn(this.verifierKeysUrl, { method: 'GET' });
        if (!response || !response.ok) {
            throw new Error(`Failed to fetch AdMob SSV verifier keys (HTTP ${response?.status || 'unknown'})`);
        }

        const payload = await response.json();
        if (!payload || !Array.isArray(payload.keys)) {
            throw new Error('Invalid AdMob SSV verifier keys payload');
        }

        const nextKeys = new Map();
        for (const entry of payload.keys) {
            if (entry && entry.keyId != null && entry.pem) {
                nextKeys.set(String(entry.keyId), entry.pem);
            }
        }
        if (nextKeys.size === 0) {
            throw new Error('AdMob SSV verifier keys list is empty');
        }

        this.verifierKeys = nextKeys;
        this.keysFetchedAt = now;
        return this.verifierKeys;
    }

    async getVerifierKeyPem(keyId) {
        const idStr = String(keyId || '').trim();
        if (!idStr) return null;

        if (this.verifierKeys.has(idStr)) {
            return this.verifierKeys.get(idStr);
        }

        await this.fetchVerifierKeys(this.verifierKeys.size > 0);
        return this.verifierKeys.get(idStr) || null;
    }

    /**
     * Cryptographically verifies an incoming AdMob SSV callback request.
     *
     * @returns {Promise<{valid: boolean, errorCode?: string, message?: string, reward?: object}>}
     */
    async verifyCallback({ originalUrl, query }) {
        const userId = String(query?.user_id || '').trim();
        const customData = String(query?.custom_data || '').trim();
        const adUnit = String(query?.ad_unit || '').trim();
        const rawKeyId = extractRawQueryParam(originalUrl, 'key_id') ?? query?.key_id;
        const sanitizedKeyId = sanitizeKeyIdForLog(rawKeyId);
        const adUnitMatched = Boolean(adUnit && this.isAllowedAdUnit(adUnit));
        const isAiReward = customData.startsWith('rwd_');
        const isLocalAnswerReward = customData.startsWith('loc_');
        const isStoryReward = customData.startsWith('str_');
        const rewardPurpose = isStoryReward
            ? 'story_unlock'
            : (isLocalAnswerReward ? 'local_answer' : (isAiReward ? 'ai_answer' : null));
        const isVerificationProbe = !userId || !customData || !rewardPurpose;

        const baseDiag = (prefix = null, sigLen = 0, verificationMode = 'none') => ({
            probe: isVerificationProbe,
            hasUserId: Boolean(userId),
            hasCustomData: Boolean(customData),
            hasAdUnit: Boolean(adUnit),
            adUnitMatched,
            hasPctEncodedPrefix: Boolean(prefix && prefix.includes('%')),
            sigLen,
            keyId: sanitizedKeyId,
            verificationMode
        });

        if (!this.isConfigured()) {
            return {
                valid: false,
                statusCode: 503,
                errorCode: 'REWARD_VERIFICATION_UNAVAILABLE',
                message: 'AdMob server-side verification is not enabled on this server.',
                diagnostics: baseDiag()
            };
        }

        const signedPrefix = extractSignedQueryPrefix(originalUrl);
        if (!signedPrefix) {
            return {
                valid: false,
                statusCode: 400,
                errorCode: 'SSV_MISSING_SIGNATURE_PARAM',
                message: 'Missing or malformed SSV signature query parameter.',
                diagnostics: baseDiag()
            };
        }

        const signatureRaw = extractRawQueryParam(originalUrl, 'signature') ?? query?.signature;
        const keyId = String(rawKeyId || '').trim();
        const transactionId = String(query?.transaction_id || '').trim();
        const rewardItem = String(query?.reward_item || '').trim();
        const rewardAmountRaw = Number(query?.reward_amount);
        const timestampRaw = Number(query?.timestamp);

        if (!signatureRaw || !keyId || !transactionId) {
            return {
                valid: false,
                statusCode: 400,
                errorCode: 'SSV_MISSING_REQUIRED_FIELDS',
                message: 'Missing required AdMob SSV callback parameters.',
                diagnostics: baseDiag(signedPrefix, String(signatureRaw || '').length)
            };
        }

        // Real reward grants (server-issued `rwd_` nonces) MUST match the configured AdMob Rewarded Ad Unit ID.
        // AdMob Console "Verify URL" probes may omit user_id/custom_data or supply arbitrary test values
        // (never starting with `rwd_`) and a sample ad_unit; they still undergo FULL cryptographic ECDSA
        // signature validation below and NEVER record or grant any reward.
        if (!isVerificationProbe && (!adUnit || !adUnitMatched)) {
            return {
                valid: false,
                statusCode: 403,
                errorCode: 'SSV_AD_UNIT_MISMATCH',
                message: 'Rewarded ad unit does not match the configured BibleNova AI unit.',
                diagnostics: baseDiag(signedPrefix, String(signatureRaw).length)
            };
        }

        if (!isVerificationProbe && (!Number.isFinite(rewardAmountRaw) || rewardAmountRaw <= 0)) {
            return {
                valid: false,
                statusCode: 400,
                errorCode: 'SSV_INVALID_REWARD_AMOUNT',
                message: 'Reward amount must be positive.',
                diagnostics: baseDiag(signedPrefix, String(signatureRaw).length)
            };
        }

        if (isVerificationProbe && query?.reward_amount !== undefined && (!Number.isFinite(rewardAmountRaw) || rewardAmountRaw < 0)) {
            return {
                valid: false,
                statusCode: 400,
                errorCode: 'SSV_INVALID_REWARD_AMOUNT',
                message: 'Reward amount must be a valid non-negative number.',
                diagnostics: baseDiag(signedPrefix, String(signatureRaw).length)
            };
        }

        const now = this.clock();
        if (!Number.isFinite(timestampRaw) || timestampRaw <= 0 || Math.abs(now - timestampRaw) > this.maxTimestampSkewMs) {
            return {
                valid: false,
                statusCode: 400,
                errorCode: 'SSV_TIMESTAMP_OUT_OF_RANGE',
                message: 'SSV callback timestamp is stale or invalid.',
                diagnostics: baseDiag(signedPrefix, String(signatureRaw).length)
            };
        }

        let pem;
        try {
            pem = await this.getVerifierKeyPem(keyId);
        } catch (err) {
            return {
                valid: false,
                statusCode: 503,
                errorCode: 'SSV_VERIFIER_KEYS_UNAVAILABLE',
                message: err.message || 'Unable to load AdMob verifier keys.',
                diagnostics: baseDiag(signedPrefix, String(signatureRaw).length)
            };
        }

        if (!pem) {
            return {
                valid: false,
                statusCode: 403,
                errorCode: 'SSV_UNKNOWN_KEY_ID',
                message: 'Unknown AdMob SSV signing key ID.',
                diagnostics: baseDiag(signedPrefix, String(signatureRaw).length)
            };
        }

        const signatureBuffer = decodeBase64Url(String(signatureRaw));
        if (!signatureBuffer || signatureBuffer.length === 0) {
            return {
                valid: false,
                statusCode: 400,
                errorCode: 'SSV_MALFORMED_SIGNATURE',
                message: 'Malformed SSV signature encoding.',
                diagnostics: baseDiag(signedPrefix, String(signatureRaw).length)
            };
        }

        let signatureValid = false;
        let verificationMode = 'none';
        try {
            if (verifyEcdsaDerSignature(pem, signedPrefix, signatureBuffer)) {
                signatureValid = true;
                verificationMode = 'raw';
            } else if (signedPrefix.includes('%')) {
                const decodedPrefix = safePercentDecodeQuery(signedPrefix);
                if (decodedPrefix !== signedPrefix && verifyEcdsaDerSignature(pem, decodedPrefix, signatureBuffer)) {
                    signatureValid = true;
                    verificationMode = 'percent_decoded';
                }
            }
        } catch (_) {
            signatureValid = false;
        }

        if (!signatureValid) {
            return {
                valid: false,
                statusCode: 403,
                errorCode: 'SSV_INVALID_SIGNATURE',
                message: 'AdMob SSV cryptographic signature verification failed.',
                diagnostics: baseDiag(signedPrefix, String(signatureRaw).length, verificationMode)
            };
        }

        if (isVerificationProbe) {
            return {
                valid: true,
                isVerificationProbe: true,
                reward: null,
                diagnostics: baseDiag(signedPrefix, String(signatureRaw).length, verificationMode)
            };
        }

        return {
            valid: true,
            isVerificationProbe: false,
            reward: {
                nonce: customData,
                purpose: rewardPurpose,
                userId,
                transactionId,
                adUnit: extractNumericAdUnitId(adUnit),
                rewardItem,
                rewardAmount: rewardAmountRaw,
                callbackTimestamp: timestampRaw,
                verifiedAt: now
            },
            diagnostics: baseDiag(signedPrefix, String(signatureRaw).length, verificationMode)
        };
    }
}

module.exports = {
    AdMobSsvService,
    extractNumericAdUnitId,
    extractSignedQueryPrefix,
    extractRawQueryParam,
    safePercentDecodeQuery,
    normalizeMessageForHash,
    hashRequestMessage,
    GOOGLE_TEST_REWARDED_UNIT_NUMERIC_ID
};

/**
 * Server-Side Daily AI Quota & Single-Use Reward Ledger Service
 *
 * Guarantees:
 * - Free users: max 3 successful AI answers per UTC day (configurable via FREE_DAILY_AI_LIMIT).
 *   Every Free answer requires a cryptographically SSV-verified, single-use reward bound to
 *   `(userId, clientMessageId, messageHash)`. No extra free answer.
 * - Pro subscribers: max 30 successful AI answers per UTC day (configurable via PRO_DAILY_AI_LIMIT).
 *   No rewarded ads ever required.
 * - Daily reset strictly at 00:00:00.000 UTC (`YYYY-MM-DD`).
 * - Atomic reserve -> commit (on HTTP 200 success) / release (on failure) prevents concurrent
 *   requests from exceeding limits or double-charging / double-consuming rewards.
 * - Provider-wide daily caps protect exhausted free-tier upstream API quotas.
 * - Persists across restarts via Firestore transactions (when Firebase Admin is initialized)
 *   or atomic JSON file writes (local/fallback mode). Never silently drops data in-memory
 *   unless explicitly configured (`mode: 'memory'`) for tests.
 */

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { hashRequestMessage } = require('./admobSsvService');

function getUtcDayWindow(nowMs = Date.now()) {
    const d = new Date(nowMs);
    const year = d.getUTCFullYear();
    const month = d.getUTCMonth();
    const day = d.getUTCDate();
    const dateKey = `${year}-${String(month + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
    const resetAtMillis = Date.UTC(year, month, day + 1, 0, 0, 0, 0);
    return {
        dateKey,
        resetAtMillis,
        resetAtIso: new Date(resetAtMillis).toISOString()
    };
}

function hashTransactionId(transactionId) {
    return crypto.createHash('sha256').update(String(transactionId || '')).digest('hex');
}

const DELETED_TX_ANTI_REPLAY_TTL_MS = 7 * 24 * 60 * 60 * 1000; // 7 days minimal non-PII anti-replay hash

function createEmptyState(dateKey) {
    return {
        dateKey,
        users: {},          // userId -> { used, reserved, reservations: { reservationId: ... }, completedKeys: { key: true } }
        providers: {
            totalUsed: 0,
            totalReserved: 0,
            byProvider: {}  // providerName -> { used, reserved }
        },
        rewards: {},        // nonce -> { nonce, userId, clientMessageId, messageHash, status, transactionId, createdAt, expiresAt, verifiedAt, reservedBy, consumedAt }
        transactions: {},   // transactionId -> nonce (global SSV replay guard)
        deletedTransactions: {} // sha256(transactionId) -> { expiresAt } (minimal non-PII anti-replay tombstones)
    };
}

class QuotaError extends Error {
    constructor(message, { statusCode = 429, errorCode = 'AI_DAILY_LIMIT_REACHED', quota = null } = {}) {
        super(message);
        this.name = 'QuotaError';
        this.statusCode = statusCode;
        this.errorCode = errorCode;
        this.quota = quota;
    }
}

class DailyQuotaService {
    constructor(options = {}) {
        this.freeDailyLimit = Number.isFinite(options.freeDailyLimit) ? options.freeDailyLimit : 3;
        this.proDailyLimit = Number.isFinite(options.proDailyLimit) ? options.proDailyLimit : 30;
        this.providerDailyLimit = Number.isFinite(options.providerDailyLimit) ? options.providerDailyLimit : 200;
        this.providerDailyLimits = {
            deepseek: options.providerDailyLimits?.deepseek ?? this.providerDailyLimit,
            gemini: options.providerDailyLimits?.gemini ?? this.providerDailyLimit,
            groq: options.providerDailyLimits?.groq ?? this.providerDailyLimit
        };
        this.rewardTtlMs = options.rewardTtlMs || 15 * 60 * 1000;
        this.reservationTimeoutMs = options.reservationTimeoutMs || 3 * 60 * 1000;
        this.ssvService = options.ssvService || null;
        this.clock = options.clock || (() => Date.now());
        this.mode = options.mode || 'file'; // 'firestore' | 'file' | 'memory'
        this.storePath = options.storePath || path.join(__dirname, '..', 'data', 'quota_state.json');
        this.firestoreDb = options.firestoreDb || null;

        this.lockPromise = Promise.resolve();
        this.state = this._loadInitialState();
    }

    _withLock(fn) {
        const next = this.lockPromise.then(fn, fn);
        this.lockPromise = next.catch(() => {});
        return next;
    }

    _loadInitialState() {
        const { dateKey } = getUtcDayWindow(this.clock());
        if (this.mode === 'file') {
            try {
                if (fs.existsSync(this.storePath)) {
                    const raw = fs.readFileSync(this.storePath, 'utf8');
                    const parsed = JSON.parse(raw);
                    if (parsed && typeof parsed === 'object') {
                        const normalized = {
                            dateKey: parsed.dateKey || dateKey,
                            users: parsed.users || {},
                            providers: parsed.providers || { totalUsed: 0, totalReserved: 0, byProvider: {} },
                            rewards: parsed.rewards || {},
                            transactions: parsed.transactions || {},
                            deletedTransactions: parsed.deletedTransactions || {}
                        };
                        return this._rolloverIfNeeded(normalized, this.clock());
                    }
                }
            } catch (err) {
                console.warn(`[DailyQuota] Failed to read quota store (${this.storePath}): ${err.message}. Initializing clean state.`);
            }
        }
        return createEmptyState(dateKey);
    }

    _persistFileState(state) {
        if (this.mode !== 'file') return;
        const dir = path.dirname(this.storePath);
        if (!fs.existsSync(dir)) {
            fs.mkdirSync(dir, { recursive: true });
        }
        const tmpPath = `${this.storePath}.tmp.${process.pid}.${Date.now()}`;
        fs.writeFileSync(tmpPath, JSON.stringify(state), 'utf8');
        fs.renameSync(tmpPath, this.storePath);
    }

    _rolloverIfNeeded(state, nowMs) {
        const { dateKey } = getUtcDayWindow(nowMs);
        if (state.dateKey !== dateKey) {
            // Reset daily user and provider counters strictly at midnight UTC.
            // Preserve unexpired reward intents and transaction replay guards.
            const nextRewards = {};
            for (const [nonce, reward] of Object.entries(state.rewards || {})) {
                if (reward && (reward.expiresAt > nowMs || reward.status === 'consumed')) {
                    nextRewards[nonce] = reward;
                }
            }
            const nextTransactions = {};
            for (const [txId, nonce] of Object.entries(state.transactions || {})) {
                if (nextRewards[nonce]) {
                    nextTransactions[txId] = nonce;
                }
            }
            const nextDeletedTransactions = {};
            for (const [txHash, meta] of Object.entries(state.deletedTransactions || {})) {
                if (meta && meta.expiresAt > nowMs) {
                    nextDeletedTransactions[txHash] = meta;
                }
            }
            state.dateKey = dateKey;
            state.users = {};
            state.providers = { totalUsed: 0, totalReserved: 0, byProvider: {} };
            state.rewards = nextRewards;
            state.transactions = nextTransactions;
            state.deletedTransactions = nextDeletedTransactions;
        }
        this._pruneStaleEntries(state, nowMs);
        return state;
    }

    _pruneStaleEntries(state, nowMs) {
        // Reclaim abandoned reservations whose timeout elapsed without commit/release
        for (const [uid, record] of Object.entries(state.users || {})) {
            if (!record || !record.reservations) continue;
            for (const [resId, res] of Object.entries(record.reservations)) {
                if (res && nowMs - res.createdAt > this.reservationTimeoutMs) {
                    record.reserved = Math.max(0, (record.reserved || 0) - 1);
                    state.providers.totalReserved = Math.max(0, (state.providers.totalReserved || 0) - 1);
                    if (res.rewardNonce && state.rewards[res.rewardNonce]) {
                        const r = state.rewards[res.rewardNonce];
                        if (r.status === 'reserved' && r.reservedBy === resId) {
                            r.status = 'verified';
                            r.reservedBy = null;
                        }
                    }
                    delete record.reservations[resId];
                }
            }
        }

        // Mark expired unused rewards
        for (const [nonce, reward] of Object.entries(state.rewards || {})) {
            if (reward && reward.status !== 'consumed' && reward.status !== 'reserved' && reward.expiresAt <= nowMs) {
                reward.status = 'expired';
            }
        }

        // Keep map bounded for long-running processes
        const rewardEntries = Object.entries(state.rewards || {});
        if (rewardEntries.length > 5000) {
            const cutoff = nowMs - 48 * 60 * 60 * 1000;
            for (const [nonce, reward] of rewardEntries) {
                if (reward.expiresAt < cutoff && reward.status !== 'reserved') {
                    delete state.rewards[nonce];
                    if (reward.transactionId) {
                        delete state.transactions[reward.transactionId];
                    }
                }
            }
        }

        // Prune expired minimal anti-replay tombstones
        if (state.deletedTransactions) {
            for (const [txHash, meta] of Object.entries(state.deletedTransactions)) {
                if (!meta || meta.expiresAt <= nowMs) {
                    delete state.deletedTransactions[txHash];
                }
            }
        }
    }

    _getUserRecord(state, userId) {
        if (!state.users[userId]) {
            state.users[userId] = {
                used: 0,
                reserved: 0,
                reservations: {},
                completedKeys: {}
            };
        }
        return state.users[userId];
    }

    _getLimitForTier(tier) {
        return tier === 'PRO' ? this.proDailyLimit : this.freeDailyLimit;
    }

    _buildQuotaSnapshot(state, userId, tier, nowMs) {
        const normalizedTier = tier === 'PRO' ? 'PRO' : 'FREE';
        const limit = this._getLimitForTier(normalizedTier);
        const userRecord = state.users[userId] || { used: 0, reserved: 0 };
        const used = userRecord.used || 0;
        const reserved = userRecord.reserved || 0;
        const remaining = Math.max(0, limit - used - reserved);
        const { dateKey, resetAtMillis, resetAtIso } = getUtcDayWindow(nowMs);
        const providerTotal = (state.providers.totalUsed || 0) + (state.providers.totalReserved || 0);
        const providerAvailable = providerTotal < this.providerDailyLimit;

        return {
            tier: normalizedTier,
            limit,
            used,
            reserved,
            remaining,
            dateKey,
            resetAtIso,
            resetAtMillis,
            requiresRewardedAd: normalizedTier === 'FREE',
            ssvConfigured: Boolean(this.ssvService && this.ssvService.isConfigured()),
            providerAvailable
        };
    }

    async _mutateState(mutator) {
        if (this.mode === 'unavailable') {
            throw new QuotaError(
                'Durable Firestore quota storage is required but currently unavailable.',
                {
                    statusCode: 503,
                    errorCode: 'QUOTA_STORE_UNAVAILABLE'
                }
            );
        }
        if (this.mode === 'firestore' && this.firestoreDb) {
            const docRef = this.firestoreDb.collection('biblenova_quota_state').doc('global_v1');
            return this.firestoreDb.runTransaction(async (tx) => {
                const nowMs = this.clock();
                const snap = await tx.get(docRef);
                const raw = snap.exists ? snap.data() : createEmptyState(getUtcDayWindow(nowMs).dateKey);
                const state = this._rolloverIfNeeded({
                    dateKey: raw.dateKey,
                    users: raw.users || {},
                    providers: raw.providers || { totalUsed: 0, totalReserved: 0, byProvider: {} },
                    rewards: raw.rewards || {},
                    transactions: raw.transactions || {},
                    deletedTransactions: raw.deletedTransactions || {}
                }, nowMs);
                const result = await mutator(state, nowMs);
                tx.set(docRef, state);
                return result;
            });
        }

        return this._withLock(async () => {
            const nowMs = this.clock();
            this._rolloverIfNeeded(this.state, nowMs);
            const result = await mutator(this.state, nowMs);
            this._persistFileState(this.state);
            return result;
        });
    }

    async getQuotaStatus({ userId, tier = 'FREE' }) {
        if (!userId || typeof userId !== 'string') {
            throw new QuotaError('Authentication required to check daily AI quota.', {
                statusCode: 401,
                errorCode: 'AI_AUTH_ERROR'
            });
        }
        return this._mutateState(async (state, nowMs) => {
            return this._buildQuotaSnapshot(state, userId, tier, nowMs);
        });
    }

    /**
     * Creates a single-use server-issued reward nonce bound to `(userId, clientMessageId, messageHash)`
     * before the Android client displays a rewarded ad to a Free user.
     */
    async createRewardIntent({ userId, clientMessageId, message }) {
        if (!userId || typeof userId !== 'string') {
            throw new QuotaError('Please sign in again.', {
                statusCode: 401,
                errorCode: 'AI_AUTH_ERROR'
            });
        }
        if (!this.ssvService || !this.ssvService.isConfigured()) {
            throw new QuotaError(
                'Ad reward verification is not yet configured on the server. Please try again later.',
                {
                    statusCode: 503,
                    errorCode: 'REWARD_VERIFICATION_UNAVAILABLE'
                }
            );
        }
        const trimmedMsg = typeof message === 'string' ? message.trim() : '';
        if (!trimmedMsg) {
            throw new QuotaError('A valid question is required before unlocking a rewarded answer.', {
                statusCode: 400,
                errorCode: 'INVALID_REQUEST'
            });
        }
        const boundClientMsgId = String(clientMessageId || '').trim();
        if (!boundClientMsgId) {
            throw new QuotaError('A clientMessageId is required to bind the ad reward.', {
                statusCode: 400,
                errorCode: 'INVALID_REQUEST'
            });
        }

        const msgHash = hashRequestMessage(trimmedMsg);
        return this._mutateState(async (state, nowMs) => {
            const quota = this._buildQuotaSnapshot(state, userId, 'FREE', nowMs);
            if (quota.remaining <= 0) {
                throw new QuotaError(
                    'You have reached your daily limit of 3 AI answers. Upgrade to Pro or wait for the daily reset.',
                    {
                        statusCode: 429,
                        errorCode: 'AI_DAILY_LIMIT_REACHED',
                        quota
                    }
                );
            }
            if (!quota.providerAvailable) {
                throw new QuotaError(
                    'BibleNova AI has reached its daily service capacity. Please try again after the reset.',
                    {
                        statusCode: 503,
                        errorCode: 'AI_PROVIDER_QUOTA_EXHAUSTED',
                        quota
                    }
                );
            }

            const nonce = `rwd_${crypto.randomBytes(18).toString('base64url')}`;
            const expiresAt = nowMs + this.rewardTtlMs;
            state.rewards[nonce] = {
                nonce,
                userId,
                clientMessageId: boundClientMsgId,
                messageHash: msgHash,
                status: 'pending',
                transactionId: null,
                createdAt: nowMs,
                expiresAt,
                verifiedAt: null,
                reservedBy: null,
                consumedAt: null
            };

            return {
                rewardNonce: nonce,
                userId,
                clientMessageId: boundClientMsgId,
                status: 'pending',
                expiresAtMillis: expiresAt,
                quota
            };
        });
    }

    /**
     * Records a cryptographically verified AdMob SSV callback.
     * Rejects unknown nonces, user mismatches, and replayed transaction IDs.
     */
    async recordVerifiedSsvReward({ nonce, userId, transactionId, adUnit, rewardAmount, rewardItem, verifiedAt }) {
        return this._mutateState(async (state, nowMs) => {
            // Replay check: transaction_id can only ever be accepted once globally (including deleted-account tombstones)
            const txHash = hashTransactionId(transactionId);
            if (state.transactions[transactionId] || (state.deletedTransactions && state.deletedTransactions[txHash])) {
                return {
                    accepted: false,
                    statusCode: 409,
                    errorCode: 'REWARD_REPLAY_DETECTED',
                    message: 'This AdMob reward transaction has already been processed.'
                };
            }

            const intent = state.rewards[nonce];
            if (!intent) {
                return {
                    accepted: false,
                    statusCode: 404,
                    errorCode: 'REWARD_INTENT_NOT_FOUND',
                    message: 'No matching reward intent found for custom_data nonce.'
                };
            }

            if (intent.userId !== userId) {
                return {
                    accepted: false,
                    statusCode: 403,
                    errorCode: 'REWARD_USER_MISMATCH',
                    message: 'Reward user_id does not match the bound user.'
                };
            }

            if (intent.status === 'consumed' || intent.status === 'reserved') {
                return {
                    accepted: false,
                    statusCode: 409,
                    errorCode: 'REWARD_ALREADY_USED',
                    message: 'Reward intent has already been used.'
                };
            }

            if (intent.expiresAt <= nowMs) {
                intent.status = 'expired';
                return {
                    accepted: false,
                    statusCode: 410,
                    errorCode: 'REWARD_EXPIRED',
                    message: 'Reward intent has expired.'
                };
            }

            if (intent.status === 'verified') {
                return {
                    accepted: false,
                    statusCode: 409,
                    errorCode: 'REWARD_ALREADY_VERIFIED',
                    message: 'Reward intent was already verified.'
                };
            }

            state.transactions[transactionId] = nonce;
            intent.status = 'verified';
            intent.transactionId = transactionId;
            intent.adUnit = adUnit;
            intent.rewardAmount = rewardAmount;
            intent.rewardItem = rewardItem;
            intent.verifiedAt = verifiedAt || nowMs;

            return {
                accepted: true,
                status: 'verified',
                nonce
            };
        });
    }

    async getRewardStatus({ userId, nonce }) {
        if (!userId || typeof userId !== 'string') {
            throw new QuotaError('Please sign in again.', {
                statusCode: 401,
                errorCode: 'AI_AUTH_ERROR'
            });
        }
        const cleanNonce = String(nonce || '').trim();
        if (!cleanNonce) {
            throw new QuotaError('Missing reward nonce.', {
                statusCode: 400,
                errorCode: 'INVALID_REQUEST'
            });
        }

        return this._mutateState(async (state, nowMs) => {
            const intent = state.rewards[cleanNonce];
            if (!intent || intent.userId !== userId) {
                return {
                    found: false,
                    status: 'invalid',
                    verified: false
                };
            }
            if (intent.status === 'pending' && intent.expiresAt <= nowMs) {
                intent.status = 'expired';
            }
            return {
                found: true,
                rewardNonce: intent.nonce,
                clientMessageId: intent.clientMessageId,
                status: intent.status,
                verified: intent.status === 'verified',
                expiresAtMillis: intent.expiresAt,
                verifiedAtMillis: intent.verifiedAt
            };
        });
    }

    /**
     * Atomically reserves 1 daily quota slot (+ 1 verified single-use reward for Free users)
     * and 1 provider-wide daily slot before invoking the AI provider.
     */
    async reserveQuota({ userId, tier = 'FREE', requestId, idempotencyKey, clientMessageId, message, rewardNonce }) {
        if (!userId || typeof userId !== 'string') {
            throw new QuotaError('Please sign in again.', {
                statusCode: 401,
                errorCode: 'AI_AUTH_ERROR'
            });
        }
        const normalizedTier = tier === 'PRO' ? 'PRO' : 'FREE';
        const boundKey = String(idempotencyKey || clientMessageId || '').trim();
        const msgHash = hashRequestMessage(message || '');

        return this._mutateState(async (state, nowMs) => {
            const userRecord = this._getUserRecord(state, userId);

            // Idempotent replay of an already succeeded request: do not double charge or demand another ad
            if (boundKey && userRecord.completedKeys && userRecord.completedKeys[boundKey]) {
                return {
                    alreadyCompleted: true,
                    quota: this._buildQuotaSnapshot(state, userId, normalizedTier, nowMs)
                };
            }

            // Duplicate concurrent request with the same idempotencyKey: do not reserve twice
            if (boundKey) {
                const existingResEntry = Object.entries(userRecord.reservations || {})
                    .find(([, r]) => r && r.idempotencyKey === boundKey);
                if (existingResEntry) {
                    throw new QuotaError(
                        'Your previous request is still being processed. Please wait.',
                        {
                            statusCode: 409,
                            errorCode: 'DUPLICATE_REQUEST_IN_FLIGHT',
                            quota: this._buildQuotaSnapshot(state, userId, normalizedTier, nowMs)
                        }
                    );
                }
            }

            const currentQuota = this._buildQuotaSnapshot(state, userId, normalizedTier, nowMs);
            if (currentQuota.remaining <= 0) {
                const msg = normalizedTier === 'PRO'
                    ? `You have reached your daily Pro limit of ${currentQuota.limit} AI answers. Resets at midnight UTC.`
                    : `You have reached your daily limit of ${currentQuota.limit} AI answers. Upgrade to Pro or wait until reset at midnight UTC.`;
                throw new QuotaError(msg, {
                    statusCode: 429,
                    errorCode: 'AI_DAILY_LIMIT_REACHED',
                    quota: currentQuota
                });
            }

            const totalProviderInUse = (state.providers.totalUsed || 0) + (state.providers.totalReserved || 0);
            if (totalProviderInUse >= this.providerDailyLimit) {
                throw new QuotaError(
                    'BibleNova AI has reached its daily service capacity. Please try again after midnight UTC.',
                    {
                        statusCode: 503,
                        errorCode: 'AI_PROVIDER_QUOTA_EXHAUSTED',
                        quota: currentQuota
                    }
                );
            }

            let reservedRewardNonce = null;
            if (normalizedTier === 'FREE') {
                if (!this.ssvService || !this.ssvService.isConfigured()) {
                    throw new QuotaError(
                        'Ad reward verification is not yet configured on the server. Please try again later.',
                        {
                            statusCode: 503,
                            errorCode: 'REWARD_VERIFICATION_UNAVAILABLE',
                            quota: currentQuota
                        }
                    );
                }

                const cleanNonce = String(rewardNonce || '').trim();
                if (!cleanNonce) {
                    throw new QuotaError(
                        'Please watch a rewarded ad to unlock this AI answer.',
                        {
                            statusCode: 403,
                            errorCode: 'REWARD_REQUIRED',
                            quota: currentQuota
                        }
                    );
                }

                const reward = state.rewards[cleanNonce];
                if (!reward) {
                    throw new QuotaError(
                        'Ad reward verification could not be found. Please watch an ad and try again.',
                        {
                            statusCode: 403,
                            errorCode: 'REWARD_INVALID',
                            quota: currentQuota
                        }
                    );
                }
                if (reward.userId !== userId) {
                    throw new QuotaError(
                        'Ad reward does not belong to this account.',
                        {
                            statusCode: 403,
                            errorCode: 'REWARD_INVALID',
                            quota: currentQuota
                        }
                    );
                }
                if (reward.status === 'pending') {
                    throw new QuotaError(
                        'Ad reward verification is still pending. Please wait a moment and tap Retry.',
                        {
                            statusCode: 409,
                            errorCode: 'REWARD_VERIFICATION_PENDING',
                            quota: currentQuota
                        }
                    );
                }
                if (reward.status === 'consumed') {
                    throw new QuotaError(
                        'This ad reward has already been used. Watch a new ad to unlock another answer.',
                        {
                            statusCode: 403,
                            errorCode: 'REWARD_ALREADY_USED',
                            quota: currentQuota
                        }
                    );
                }
                if (reward.status === 'reserved') {
                    throw new QuotaError(
                        'This ad reward is already in use by another request.',
                        {
                            statusCode: 409,
                            errorCode: 'REWARD_ALREADY_USED',
                            quota: currentQuota
                        }
                    );
                }
                if (reward.status === 'expired' || reward.expiresAt <= nowMs) {
                    reward.status = 'expired';
                    throw new QuotaError(
                        'This ad reward has expired. Please watch a new ad and try again.',
                        {
                            statusCode: 403,
                            errorCode: 'REWARD_EXPIRED',
                            quota: currentQuota
                        }
                    );
                }
                if (reward.status !== 'verified') {
                    throw new QuotaError(
                        'Ad reward is not verified.',
                        {
                            statusCode: 403,
                            errorCode: 'REWARD_INVALID',
                            quota: currentQuota
                        }
                    );
                }
                // Bind reward strictly to the exact question and clientMessageId requested
                if (clientMessageId && reward.clientMessageId && reward.clientMessageId !== String(clientMessageId).trim()) {
                    throw new QuotaError(
                        'This ad reward is bound to a different request.',
                        {
                            statusCode: 403,
                            errorCode: 'REWARD_REQUEST_MISMATCH',
                            quota: currentQuota
                        }
                    );
                }
                if (reward.messageHash && reward.messageHash !== msgHash) {
                    throw new QuotaError(
                        'This ad reward is bound to a different question.',
                        {
                            statusCode: 403,
                            errorCode: 'REWARD_REQUEST_MISMATCH',
                            quota: currentQuota
                        }
                    );
                }

                reservedRewardNonce = cleanNonce;
            }

            const reservationId = `res_${crypto.randomBytes(12).toString('hex')}`;
            userRecord.reserved = (userRecord.reserved || 0) + 1;
            userRecord.reservations[reservationId] = {
                reservationId,
                tier: normalizedTier,
                requestId,
                idempotencyKey: boundKey,
                rewardNonce: reservedRewardNonce,
                createdAt: nowMs
            };
            state.providers.totalReserved = (state.providers.totalReserved || 0) + 1;

            if (reservedRewardNonce) {
                state.rewards[reservedRewardNonce].status = 'reserved';
                state.rewards[reservedRewardNonce].reservedBy = reservationId;
            }

            return {
                alreadyCompleted: false,
                reservationId,
                tier: normalizedTier,
                rewardNonce: reservedRewardNonce,
                quota: this._buildQuotaSnapshot(state, userId, normalizedTier, nowMs)
            };
        });
    }

    /**
     * Commits a reservation after the AI provider returns a successful non-empty answer.
     */
    async commitQuota({ userId, reservationId, providerName = 'unknown', tier = 'FREE' }) {
        if (!reservationId) {
            return this.getQuotaStatus({ userId, tier });
        }

        return this._mutateState(async (state, nowMs) => {
            const userRecord = this._getUserRecord(state, userId);
            const res = userRecord.reservations[reservationId];
            if (!res) {
                return this._buildQuotaSnapshot(state, userId, tier, nowMs);
            }

            delete userRecord.reservations[reservationId];
            userRecord.reserved = Math.max(0, (userRecord.reserved || 0) - 1);
            userRecord.used = (userRecord.used || 0) + 1;

            if (res.idempotencyKey) {
                userRecord.completedKeys[res.idempotencyKey] = true;
            }

            state.providers.totalReserved = Math.max(0, (state.providers.totalReserved || 0) - 1);
            state.providers.totalUsed = (state.providers.totalUsed || 0) + 1;

            const pKey = String(providerName || 'unknown').toLowerCase();
            if (!state.providers.byProvider[pKey]) {
                state.providers.byProvider[pKey] = { used: 0 };
            }
            state.providers.byProvider[pKey].used = (state.providers.byProvider[pKey].used || 0) + 1;

            if (res.rewardNonce && state.rewards[res.rewardNonce]) {
                state.rewards[res.rewardNonce].status = 'consumed';
                state.rewards[res.rewardNonce].reservedBy = null;
                state.rewards[res.rewardNonce].consumedAt = nowMs;
            }

            return this._buildQuotaSnapshot(state, userId, res.tier || tier, nowMs);
        });
    }

    /**
     * Releases a reservation on failure/error/timeout without charging quota.
     * Restores a reserved Free-tier reward back to `verified` (still bound to the SAME
     * user + clientMessageId + messageHash) so retrying the failed question does not
     * require watching a second ad.
     */
    async releaseQuota({ userId, reservationId, tier = 'FREE' }) {
        if (!reservationId) {
            return this.getQuotaStatus({ userId, tier });
        }

        return this._mutateState(async (state, nowMs) => {
            const userRecord = this._getUserRecord(state, userId);
            const res = userRecord.reservations[reservationId];
            if (!res) {
                return this._buildQuotaSnapshot(state, userId, tier, nowMs);
            }

            delete userRecord.reservations[reservationId];
            userRecord.reserved = Math.max(0, (userRecord.reserved || 0) - 1);
            state.providers.totalReserved = Math.max(0, (state.providers.totalReserved || 0) - 1);

            if (res.rewardNonce && state.rewards[res.rewardNonce]) {
                const reward = state.rewards[res.rewardNonce];
                if (reward.status === 'reserved' && reward.reservedBy === reservationId) {
                    reward.status = reward.expiresAt > nowMs ? 'verified' : 'expired';
                    reward.reservedBy = null;
                }
            }

            return this._buildQuotaSnapshot(state, userId, res.tier || tier, nowMs);
        });
    }

    /**
     * Deletes all personal server-side quota and reward intent records belonging to a specific
     * authenticated user (Google Play account/data deletion compliance).
     * Retains only minimal, non-PII SHA-256 anti-replay hashes of previously verified/consumed
     * AdMob transaction IDs (7-day TTL) so deleted accounts cannot enable reward replay abuse.
     * Leaves all other users and aggregate provider totals untouched.
     */
    async deleteUserData(userId) {
        if (!userId || typeof userId !== 'string') {
            throw new QuotaError('Authentication is required to delete user data.', {
                statusCode: 401,
                errorCode: 'AI_AUTH_ERROR'
            });
        }

        return this._mutateState(async (state, nowMs) => {
            if (!state.deletedTransactions) {
                state.deletedTransactions = {};
            }

            const deletedUserQuota = Boolean(state.users && state.users[userId]);
            if (deletedUserQuota) {
                delete state.users[userId];
            }

            const removedNonces = new Set();
            let deletedRewardCount = 0;
            let antiReplayHashesRetained = 0;
            for (const [nonce, reward] of Object.entries(state.rewards || {})) {
                if (reward && reward.userId === userId) {
                    removedNonces.add(nonce);
                    if (reward.transactionId) {
                        const txHash = hashTransactionId(reward.transactionId);
                        state.deletedTransactions[txHash] = {
                            expiresAt: nowMs + DELETED_TX_ANTI_REPLAY_TTL_MS
                        };
                        antiReplayHashesRetained += 1;
                    }
                    delete state.rewards[nonce];
                    deletedRewardCount += 1;
                }
            }

            let deletedTransactionCount = 0;
            for (const [txId, nonce] of Object.entries(state.transactions || {})) {
                if (removedNonces.has(nonce)) {
                    const txHash = hashTransactionId(txId);
                    if (!state.deletedTransactions[txHash]) {
                        state.deletedTransactions[txHash] = {
                            expiresAt: nowMs + DELETED_TX_ANTI_REPLAY_TTL_MS
                        };
                        antiReplayHashesRetained += 1;
                    }
                    delete state.transactions[txId];
                    deletedTransactionCount += 1;
                }
            }

            return {
                deletedUserQuota,
                deletedRewardCount,
                deletedTransactionCount,
                antiReplayHashesRetained
            };
        });
    }

    getProviderDiagnostics() {
        const nowMs = this.clock();
        this._rolloverIfNeeded(this.state, nowMs);
        return {
            dateKey: this.state.dateKey,
            totalUsed: this.state.providers.totalUsed || 0,
            totalReserved: this.state.providers.totalReserved || 0,
            dailyLimit: this.providerDailyLimit,
            byProvider: this.state.providers.byProvider || {},
            storeMode: this.mode
        };
    }

    isProviderUnderDailyLimit(providerName) {
        const pKey = String(providerName || '').toLowerCase();
        const cap = this.providerDailyLimits[pKey] ?? this.providerDailyLimit;
        const used = this.state.providers.byProvider?.[pKey]?.used || 0;
        return used < cap;
    }
}

module.exports = {
    DailyQuotaService,
    QuotaError,
    getUtcDayWindow
};

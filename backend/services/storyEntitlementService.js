/**
 * Server-Side Bible Stories Daily Quota, Permanent Rewarded Unlocks & SSV Ledger Service
 *
 * Security Guarantees:
 * - Strictly separate from Ask AI daily quota, AI reward intents (`rwd_`), and AI provider capacity.
 * - Story reward nonces always use prefix `str_` (`purpose: 'story_unlock'`).
 * - Free eligible adult users: max 3 NEW story unlocks per UTC day (00:00 UTC reset).
 * - Pro / Reviewer Pro users: unlimited Story access while active, zero ads, NEVER converted
 *   into permanent rewarded ownership on expiry.
 * - Previously verified permanent rewarded unlocks remain owned forever (across UTC resets,
 *   Pro expiration, logout/login, and authenticated device switches).
 * - Per-user Firestore documents (`story_users/{uid}`, `story_rewards/{nonce}`,
 *   `story_transactions/{transactionId}`) avoid shared global-doc contention.
 * - Never trusts client-provided UID, age, Pro status, remaining quota, or ad completion claims.
 */

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const STORY_REWARD_NONCE_PREFIX = 'str_';
const DEFAULT_FREE_DAILY_STORY_LIMIT = 3;
const DEFAULT_REWARD_TTL_MS = 15 * 60 * 1000;
const DELETED_TX_ANTI_REPLAY_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const STORY_ID_PATTERN = /^[A-Z0-9_]{4,48}$/;

function getUtcDayWindow(nowMs = Date.now()) {
    const d = new Date(nowMs);
    const y = d.getUTCFullYear();
    const m = d.getUTCMonth();
    const day = d.getUTCDate();
    const dateKey = `${y}-${String(m + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
    const resetAtMillis = Date.UTC(y, m, day + 1, 0, 0, 0, 0);
    return {
        dateKey,
        resetAtMillis,
        resetAtIso: new Date(resetAtMillis).toISOString()
    };
}

function hashTxId(txId) {
    return crypto.createHash('sha256').update(String(txId || '')).digest('hex');
}

function isValidStoryId(storyId) {
    return typeof storyId === 'string' && STORY_ID_PATTERN.test(storyId.trim());
}

function createEmptyStoryState() {
    return {
        users: {},          // uid -> { unlocked: { [storyId]: { unlockedAt, transactionId, source } }, daily: { [dateKey]: { used, reservations: { [nonce]: { storyId, expiresAt } } } } }
        rewards: {},        // nonce -> { nonce, purpose, userId, storyId, dateKey, status, transactionId, createdAt, expiresAt, verifiedAt }
        transactions: {},   // txId -> { nonce, userId, storyId, createdAt }
        deletedTxHashes: {} // sha256(txId) -> { expiresAt }
    };
}

class StoryQuotaError extends Error {
    constructor(message, { statusCode = 400, errorCode = 'STORY_QUOTA_ERROR', quota = null } = {}) {
        super(message);
        this.name = 'StoryQuotaError';
        this.statusCode = statusCode;
        this.errorCode = errorCode;
        this.quota = quota;
    }
}

class StoryEntitlementService {
    constructor(options = {}) {
        this.freeDailyLimit = Number.isFinite(options.freeDailyLimit) ? options.freeDailyLimit : DEFAULT_FREE_DAILY_STORY_LIMIT;
        this.rewardTtlMs = options.rewardTtlMs || DEFAULT_REWARD_TTL_MS;
        this.clock = options.clock || (() => Date.now());
        this.mode = options.mode || 'file'; // 'firestore' | 'file' | 'memory'
        this.storePath = options.storePath || path.join(__dirname, '..', 'data', 'story_entitlements.json');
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
        if (this.mode === 'file') {
            try {
                if (fs.existsSync(this.storePath)) {
                    const parsed = JSON.parse(fs.readFileSync(this.storePath, 'utf8'));
                    return {
                        users: parsed.users || {},
                        rewards: parsed.rewards || {},
                        transactions: parsed.transactions || {},
                        deletedTxHashes: parsed.deletedTxHashes || {}
                    };
                }
            } catch (_) {}
        }
        return createEmptyStoryState();
    }

    _persistFile() {
        if (this.mode !== 'file') return;
        const dir = path.dirname(this.storePath);
        if (!fs.existsSync(dir)) fs.mkdirSync(dir, { recursive: true });
        const tmp = `${this.storePath}.tmp.${process.pid}.${Date.now()}`;
        fs.writeFileSync(tmp, JSON.stringify(this.state), 'utf8');
        fs.renameSync(tmp, this.storePath);
    }

    _pruneUserReservations(dailyBucket, nowMs) {
        const reservations = dailyBucket.reservations || {};
        for (const [nonce, res] of Object.entries(reservations)) {
            if (!res || res.expiresAt <= nowMs) {
                delete reservations[nonce];
            }
        }
        dailyBucket.reservations = reservations;
        return dailyBucket;
    }

    _formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro, nowMs }) {
        const unlockedIds = Object.keys(userDoc?.unlocked || {});
        if (isPro) {
            return {
                tier: 'pro',
                isPro: true,
                unlimited: true,
                dateKey,
                dailyLimit: null,
                used: 0,
                reserved: 0,
                remaining: null,
                resetAtMillis,
                resetAtIso,
                unlockedStoryCount: unlockedIds.length
            };
        }
        const daily = userDoc?.daily?.[dateKey]
            ? this._pruneUserReservations({ ...userDoc.daily[dateKey], reservations: { ...(userDoc.daily[dateKey].reservations || {}) } }, nowMs)
            : { used: 0, reservations: {} };
        const used = Number(daily.used || 0);
        const reserved = Object.keys(daily.reservations || {}).length;
        const remaining = Math.max(0, this.freeDailyLimit - used - reserved);
        return {
            tier: 'free',
            isPro: false,
            unlimited: false,
            dateKey,
            dailyLimit: this.freeDailyLimit,
            used,
            reserved,
            remaining,
            resetAtMillis,
            resetAtIso,
            unlockedStoryCount: unlockedIds.length
        };
    }

    async _readUserDoc(uid) {
        if (this.mode === 'firestore' && this.firestoreDb) {
            const snap = await this.firestoreDb.collection('story_users').doc(uid).get();
            return snap.exists ? (snap.data() || { unlocked: {}, daily: {} }) : { unlocked: {}, daily: {} };
        }
        return this.state.users[uid] || { unlocked: {}, daily: {} };
    }

    async getQuota({ userId, isPro = false }) {
        if (!userId) throw new StoryQuotaError('Authentication required.', { statusCode: 401, errorCode: 'AI_AUTH_ERROR' });
        const nowMs = this.clock();
        const { dateKey, resetAtMillis, resetAtIso } = getUtcDayWindow(nowMs);
        const userDoc = await this._readUserDoc(userId);
        return this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: Boolean(isPro), nowMs });
    }

    async getEntitlements({ userId, isPro = false }) {
        if (!userId) throw new StoryQuotaError('Authentication required.', { statusCode: 401, errorCode: 'AI_AUTH_ERROR' });
        const nowMs = this.clock();
        const { dateKey, resetAtMillis, resetAtIso } = getUtcDayWindow(nowMs);
        const userDoc = await this._readUserDoc(userId);
        const unlockedStoryIds = Object.keys(userDoc.unlocked || {});
        return {
            unlockedStoryIds,
            quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: Boolean(isPro), nowMs })
        };
    }

    async createRewardIntent({ userId, storyId, isPro = false }) {
        if (!userId) throw new StoryQuotaError('Authentication required.', { statusCode: 401, errorCode: 'AI_AUTH_ERROR' });
        const cleanStoryId = String(storyId || '').trim().toUpperCase();
        if (!isValidStoryId(cleanStoryId)) {
            throw new StoryQuotaError('Invalid story identifier.', { statusCode: 400, errorCode: 'INVALID_STORY_ID' });
        }
        if (isPro) {
            return {
                adRequired: false,
                alreadyUnlocked: true,
                storyId: cleanStoryId,
                message: 'Pro accounts have unlimited access to approved Bible Stories without ads.'
            };
        }

        const nowMs = this.clock();
        const { dateKey, resetAtMillis, resetAtIso } = getUtcDayWindow(nowMs);
        const nonce = `${STORY_REWARD_NONCE_PREFIX}${crypto.randomBytes(18).toString('base64url')}`;
        const expiresAt = nowMs + this.rewardTtlMs;

        if (this.mode === 'firestore' && this.firestoreDb) {
            return this.firestoreDb.runTransaction(async (tx) => {
                const userRef = this.firestoreDb.collection('story_users').doc(userId);
                const rewardRef = this.firestoreDb.collection('story_rewards').doc(nonce);
                const userSnap = await tx.get(userRef);
                const userDoc = userSnap.exists ? (userSnap.data() || { unlocked: {}, daily: {} }) : { unlocked: {}, daily: {} };
                userDoc.unlocked = userDoc.unlocked || {};
                userDoc.daily = userDoc.daily || {};

                if (userDoc.unlocked[cleanStoryId]) {
                    return {
                        adRequired: false,
                        alreadyUnlocked: true,
                        storyId: cleanStoryId,
                        quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                    };
                }

                const daily = this._pruneUserReservations(userDoc.daily[dateKey] || { used: 0, reservations: {} }, nowMs);
                // Re-use existing active reservation for the same story instead of double-reserving
                const existingEntry = Object.entries(daily.reservations).find(([, r]) => r && r.storyId === cleanStoryId);
                if (existingEntry) {
                    const [existingNonce, existingRes] = existingEntry;
                    return {
                        adRequired: true,
                        alreadyUnlocked: false,
                        rewardNonce: existingNonce,
                        purpose: 'story_unlock',
                        userId,
                        storyId: cleanStoryId,
                        expiresAtMillis: existingRes.expiresAt,
                        quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                    };
                }

                const used = Number(daily.used || 0);
                const reserved = Object.keys(daily.reservations).length;
                if (used + reserved >= this.freeDailyLimit) {
                    throw new StoryQuotaError('Daily story limit reached. Try again after midnight UTC or upgrade to Pro.', {
                        statusCode: 429,
                        errorCode: 'STORY_DAILY_LIMIT_REACHED',
                        quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                    });
                }

                daily.reservations[nonce] = { storyId: cleanStoryId, expiresAt };
                userDoc.daily[dateKey] = daily;
                tx.set(userRef, userDoc);
                tx.set(rewardRef, {
                    nonce,
                    purpose: 'story_unlock',
                    userId,
                    storyId: cleanStoryId,
                    dateKey,
                    status: 'pending',
                    transactionId: null,
                    createdAt: nowMs,
                    expiresAt,
                    verifiedAt: null
                });

                return {
                    adRequired: true,
                    alreadyUnlocked: false,
                    rewardNonce: nonce,
                    purpose: 'story_unlock',
                    userId,
                    storyId: cleanStoryId,
                    expiresAtMillis: expiresAt,
                    quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                };
            });
        }

        return this._withLock(async () => {
            const userDoc = this.state.users[userId] || { unlocked: {}, daily: {} };
            userDoc.unlocked = userDoc.unlocked || {};
            userDoc.daily = userDoc.daily || {};

            if (userDoc.unlocked[cleanStoryId]) {
                return {
                    adRequired: false,
                    alreadyUnlocked: true,
                    storyId: cleanStoryId,
                    quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                };
            }

            const daily = this._pruneUserReservations(userDoc.daily[dateKey] || { used: 0, reservations: {} }, nowMs);
            const existingEntry = Object.entries(daily.reservations).find(([, r]) => r && r.storyId === cleanStoryId);
            if (existingEntry) {
                const [existingNonce, existingRes] = existingEntry;
                return {
                    adRequired: true,
                    alreadyUnlocked: false,
                    rewardNonce: existingNonce,
                    purpose: 'story_unlock',
                    userId,
                    storyId: cleanStoryId,
                    expiresAtMillis: existingRes.expiresAt,
                    quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                };
            }

            const used = Number(daily.used || 0);
            const reserved = Object.keys(daily.reservations).length;
            if (used + reserved >= this.freeDailyLimit) {
                throw new StoryQuotaError('Daily story limit reached. Try again after midnight UTC or upgrade to Pro.', {
                    statusCode: 429,
                    errorCode: 'STORY_DAILY_LIMIT_REACHED',
                    quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                });
            }

            daily.reservations[nonce] = { storyId: cleanStoryId, expiresAt };
            userDoc.daily[dateKey] = daily;
            this.state.users[userId] = userDoc;
            this.state.rewards[nonce] = {
                nonce,
                purpose: 'story_unlock',
                userId,
                storyId: cleanStoryId,
                dateKey,
                status: 'pending',
                transactionId: null,
                createdAt: nowMs,
                expiresAt,
                verifiedAt: null
            };
            this._persistFile();

            return {
                adRequired: true,
                alreadyUnlocked: false,
                rewardNonce: nonce,
                purpose: 'story_unlock',
                userId,
                storyId: cleanStoryId,
                expiresAtMillis: expiresAt,
                quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
            };
        });
    }

    async releaseRewardIntent({ userId, nonce }) {
        const cleanNonce = String(nonce || '').trim();
        if (!userId || !cleanNonce.startsWith(STORY_REWARD_NONCE_PREFIX)) {
            return { released: false };
        }
        const nowMs = this.clock();

        if (this.mode === 'firestore' && this.firestoreDb) {
            return this.firestoreDb.runTransaction(async (tx) => {
                const rewardRef = this.firestoreDb.collection('story_rewards').doc(cleanNonce);
                const rewardSnap = await tx.get(rewardRef);
                if (!rewardSnap.exists) return { released: false };
                const reward = rewardSnap.data();
                if (reward.userId !== userId || reward.status !== 'pending') {
                    return { released: false, status: reward.status };
                }
                const userRef = this.firestoreDb.collection('story_users').doc(userId);
                const userSnap = await tx.get(userRef);
                if (userSnap.exists) {
                    const userDoc = userSnap.data();
                    if (userDoc?.daily?.[reward.dateKey]?.reservations?.[cleanNonce]) {
                        delete userDoc.daily[reward.dateKey].reservations[cleanNonce];
                        tx.set(userRef, userDoc);
                    }
                }
                tx.update(rewardRef, { status: 'released', releasedAt: nowMs });
                return { released: true, status: 'released' };
            });
        }

        return this._withLock(async () => {
            const reward = this.state.rewards[cleanNonce];
            if (!reward || reward.userId !== userId || reward.status !== 'pending') {
                return { released: false, status: reward?.status || 'not_found' };
            }
            const userDoc = this.state.users[userId];
            if (userDoc?.daily?.[reward.dateKey]?.reservations?.[cleanNonce]) {
                delete userDoc.daily[reward.dateKey].reservations[cleanNonce];
            }
            reward.status = 'released';
            reward.releasedAt = nowMs;
            this._persistFile();
            return { released: true, status: 'released' };
        });
    }

    async recordVerifiedSsvReward(rewardPayload) {
        const { nonce, userId, transactionId, purpose } = rewardPayload || {};
        if (!nonce || !String(nonce).startsWith(STORY_REWARD_NONCE_PREFIX) || purpose !== 'story_unlock') {
            return { accepted: false, statusCode: 400, errorCode: 'STORY_REWARD_PURPOSE_MISMATCH', message: 'Reward nonce is not a story unlock intent.' };
        }
        if (!userId || !transactionId) {
            return { accepted: false, statusCode: 400, errorCode: 'SSV_MISSING_REQUIRED_FIELDS', message: 'Missing userId or transactionId.' };
        }

        const nowMs = this.clock();
        const txHash = hashTxId(transactionId);

        if (this.mode === 'firestore' && this.firestoreDb) {
            return this.firestoreDb.runTransaction(async (tx) => {
                const rewardRef = this.firestoreDb.collection('story_rewards').doc(nonce);
                const txRef = this.firestoreDb.collection('story_transactions').doc(transactionId);
                const tombRef = this.firestoreDb.collection('story_deleted_tx_hashes').doc(txHash);
                const [rewardSnap, txSnap, tombSnap] = await Promise.all([tx.get(rewardRef), tx.get(txRef), tx.get(tombRef)]);

                if (tombSnap.exists) {
                    return { accepted: false, statusCode: 409, errorCode: 'SSV_TRANSACTION_REPLAYED', message: 'Transaction already used.' };
                }
                if (txSnap.exists) {
                    const existing = txSnap.data();
                    if (existing.nonce === nonce && existing.userId === userId) {
                        return { accepted: true, duplicate: true, storyId: existing.storyId };
                    }
                    return { accepted: false, statusCode: 409, errorCode: 'SSV_TRANSACTION_REPLAYED', message: 'Transaction already used for another reward.' };
                }
                if (!rewardSnap.exists) {
                    return { accepted: false, statusCode: 404, errorCode: 'STORY_REWARD_NOT_FOUND', message: 'Unknown story reward intent.' };
                }
                const reward = rewardSnap.data();
                if (reward.userId !== userId) {
                    return { accepted: false, statusCode: 403, errorCode: 'SSV_USER_MISMATCH', message: 'Reward callback user mismatch.' };
                }
                if (reward.status === 'verified' && reward.transactionId === transactionId) {
                    return { accepted: true, duplicate: true, storyId: reward.storyId };
                }
                if (reward.status !== 'pending' && reward.status !== 'released') {
                    return { accepted: false, statusCode: 409, errorCode: 'STORY_REWARD_ALREADY_PROCESSED', message: 'Reward already processed.' };
                }

                const userRef = this.firestoreDb.collection('story_users').doc(userId);
                const userSnap = await tx.get(userRef);
                const userDoc = userSnap.exists ? (userSnap.data() || { unlocked: {}, daily: {} }) : { unlocked: {}, daily: {} };
                userDoc.unlocked = userDoc.unlocked || {};
                userDoc.daily = userDoc.daily || {};

                // Honor legitimate delayed callback atomically using the intent's original UTC dateKey
                const targetDayKey = reward.dateKey || getUtcDayWindow(nowMs).dateKey;
                const daily = this._pruneUserReservations(userDoc.daily[targetDayKey] || { used: 0, reservations: {} }, nowMs);
                delete daily.reservations[nonce];
                if (!userDoc.unlocked[reward.storyId]) {
                    daily.used = Number(daily.used || 0) + 1;
                    userDoc.unlocked[reward.storyId] = {
                        unlockedAt: nowMs,
                        transactionId,
                        source: 'rewarded_ad'
                    };
                }
                userDoc.daily[targetDayKey] = daily;

                tx.set(userRef, userDoc);
                tx.update(rewardRef, { status: 'verified', transactionId, verifiedAt: nowMs });
                tx.set(txRef, { nonce, userId, storyId: reward.storyId, createdAt: nowMs });
                return { accepted: true, duplicate: false, storyId: reward.storyId };
            });
        }

        return this._withLock(async () => {
            if (this.state.deletedTxHashes[txHash] && this.state.deletedTxHashes[txHash].expiresAt > nowMs) {
                return { accepted: false, statusCode: 409, errorCode: 'SSV_TRANSACTION_REPLAYED', message: 'Transaction already used.' };
            }
            const existingTx = this.state.transactions[transactionId];
            if (existingTx) {
                if (existingTx.nonce === nonce && existingTx.userId === userId) {
                    return { accepted: true, duplicate: true, storyId: existingTx.storyId };
                }
                return { accepted: false, statusCode: 409, errorCode: 'SSV_TRANSACTION_REPLAYED', message: 'Transaction already used for another reward.' };
            }
            const reward = this.state.rewards[nonce];
            if (!reward) {
                return { accepted: false, statusCode: 404, errorCode: 'STORY_REWARD_NOT_FOUND', message: 'Unknown story reward intent.' };
            }
            if (reward.userId !== userId) {
                return { accepted: false, statusCode: 403, errorCode: 'SSV_USER_MISMATCH', message: 'Reward callback user mismatch.' };
            }
            if (reward.status === 'verified' && reward.transactionId === transactionId) {
                return { accepted: true, duplicate: true, storyId: reward.storyId };
            }
            if (reward.status !== 'pending' && reward.status !== 'released') {
                return { accepted: false, statusCode: 409, errorCode: 'STORY_REWARD_ALREADY_PROCESSED', message: 'Reward already processed.' };
            }

            const userDoc = this.state.users[userId] || { unlocked: {}, daily: {} };
            userDoc.unlocked = userDoc.unlocked || {};
            userDoc.daily = userDoc.daily || {};

            const targetDayKey = reward.dateKey || getUtcDayWindow(nowMs).dateKey;
            const daily = this._pruneUserReservations(userDoc.daily[targetDayKey] || { used: 0, reservations: {} }, nowMs);
            delete daily.reservations[nonce];
            if (!userDoc.unlocked[reward.storyId]) {
                daily.used = Number(daily.used || 0) + 1;
                userDoc.unlocked[reward.storyId] = {
                    unlockedAt: nowMs,
                    transactionId,
                    source: 'rewarded_ad'
                };
            }
            userDoc.daily[targetDayKey] = daily;
            this.state.users[userId] = userDoc;
            reward.status = 'verified';
            reward.transactionId = transactionId;
            reward.verifiedAt = nowMs;
            this.state.transactions[transactionId] = { nonce, userId, storyId: reward.storyId, createdAt: nowMs };
            this._persistFile();

            return { accepted: true, duplicate: false, storyId: reward.storyId };
        });
    }

    async getRewardStatus({ userId, nonce }) {
        const cleanNonce = String(nonce || '').trim();
        if (!userId || !cleanNonce) return { found: false, status: 'missing', verified: false };

        if (this.mode === 'firestore' && this.firestoreDb) {
            const snap = await this.firestoreDb.collection('story_rewards').doc(cleanNonce).get();
            if (!snap.exists) return { found: false, status: 'not_found', verified: false };
            const r = snap.data();
            if (r.userId !== userId) return { found: false, status: 'not_found', verified: false };
            return {
                found: true,
                status: r.status,
                verified: r.status === 'verified',
                storyId: r.storyId
            };
        }

        const r = this.state.rewards[cleanNonce];
        if (!r || r.userId !== userId) return { found: false, status: 'not_found', verified: false };
        return {
            found: true,
            status: r.status,
            verified: r.status === 'verified',
            storyId: r.storyId
        };
    }

    async deleteUserData(userId) {
        if (!userId) return { deletedUser: false, deletedRewards: 0, antiReplayHashesRetained: 0 };
        const nowMs = this.clock();
        const expiresAt = nowMs + DELETED_TX_ANTI_REPLAY_TTL_MS;

        if (this.mode === 'firestore' && this.firestoreDb) {
            let deletedRewards = 0;
            let antiReplayHashesRetained = 0;
            await this.firestoreDb.collection('story_users').doc(userId).delete();
            const rewardSnaps = await this.firestoreDb.collection('story_rewards').where('userId', '==', userId).get();
            for (const doc of rewardSnaps.docs) {
                const d = doc.data();
                if (d.transactionId) {
                    await this.firestoreDb.collection('story_deleted_tx_hashes').doc(hashTxId(d.transactionId)).set({ expiresAt });
                    await this.firestoreDb.collection('story_transactions').doc(d.transactionId).delete();
                    antiReplayHashesRetained++;
                }
                await doc.ref.delete();
                deletedRewards++;
            }
            return { deletedUser: true, deletedRewards, antiReplayHashesRetained };
        }

        return this._withLock(async () => {
            const deletedUser = Boolean(this.state.users[userId]);
            delete this.state.users[userId];
            let deletedRewards = 0;
            let antiReplayHashesRetained = 0;
            for (const [nonce, r] of Object.entries(this.state.rewards)) {
                if (r.userId === userId) {
                    if (r.transactionId) {
                        this.state.deletedTxHashes[hashTxId(r.transactionId)] = { expiresAt };
                        delete this.state.transactions[r.transactionId];
                        antiReplayHashesRetained++;
                    }
                    delete this.state.rewards[nonce];
                    deletedRewards++;
                }
            }
            this._persistFile();
            return { deletedUser, deletedRewards, antiReplayHashesRetained };
        });
    }
}

module.exports = {
    StoryEntitlementService,
    StoryQuotaError,
    STORY_REWARD_NONCE_PREFIX,
    DEFAULT_FREE_DAILY_STORY_LIMIT
};

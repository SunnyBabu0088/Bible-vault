/**
 * Server-Side Prepared Bible Answers Daily Quota, Permanent Rewarded Unlocks & SSV Ledger
 *
 * Security Guarantees:
 * - Strictly separate from Live AI quota (`rwd_` / `ai_answer`), Stories quota (`str_` / `story_unlock`),
 *   and external AI provider capacity (ZERO external AI calls).
 * - Prepared-answer reward nonces always use prefix `loc_` (`purpose: 'local_answer'`).
 * - Free verified ad-eligible adult users: max 5 NEW detailed prepared Bible answers per UTC day (00:00 UTC).
 * - Pro / Reviewer Pro users: unlimited prepared Bible answers, zero ads, NEVER converted into permanent ownership.
 * - Previously unlocked prepared answers remain accessible forever without additional ads or quota deductions.
 * - Per-user Firestore documents (`local_answer_users/{uid}`, `local_answer_rewards/{nonce}`,
 *   `local_answer_transactions/{txId}`, `local_answer_deleted_tx_hashes/{txHash}`) avoid contention.
 */

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const LOCAL_ANSWER_NONCE_PREFIX = 'loc_';
const DEFAULT_FREE_DAILY_LOCAL_ANSWER_LIMIT = 5;
const DEFAULT_REWARD_TTL_MS = 15 * 60 * 1000;
const DELETED_TX_ANTI_REPLAY_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const ANSWER_ID_PATTERN = /^[A-Za-z0-9_:\-]{2,80}$/;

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

function isValidAnswerId(answerId) {
    return typeof answerId === 'string' && ANSWER_ID_PATTERN.test(answerId.trim());
}

function createEmptyState() {
    return {
        users: {},
        rewards: {},
        transactions: {},
        deletedTxHashes: {}
    };
}

class LocalAnswerQuotaError extends Error {
    constructor(message, { statusCode = 400, errorCode = 'LOCAL_ANSWER_QUOTA_ERROR', quota = null } = {}) {
        super(message);
        this.name = 'LocalAnswerQuotaError';
        this.statusCode = statusCode;
        this.errorCode = errorCode;
        this.quota = quota;
    }
}

class LocalAnswerEntitlementService {
    constructor(options = {}) {
        this.freeDailyLimit = Number.isFinite(options.freeDailyLimit)
            ? options.freeDailyLimit
            : DEFAULT_FREE_DAILY_LOCAL_ANSWER_LIMIT;
        this.rewardTtlMs = options.rewardTtlMs || DEFAULT_REWARD_TTL_MS;
        this.clock = options.clock || (() => Date.now());
        this.mode = options.mode || 'file';
        this.storePath = options.storePath || path.join(__dirname, '..', 'data', 'local_answer_entitlements.json');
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
        return createEmptyState();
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
                unlockedAnswerCount: unlockedIds.length
            };
        }
        const daily = userDoc?.daily?.[dateKey]
            ? this._pruneUserReservations(
                { ...userDoc.daily[dateKey], reservations: { ...(userDoc.daily[dateKey].reservations || {}) } },
                nowMs
            )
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
            unlockedAnswerCount: unlockedIds.length
        };
    }

    async _readUserDoc(uid) {
        if (this.mode === 'firestore' && this.firestoreDb) {
            const snap = await this.firestoreDb.collection('local_answer_users').doc(uid).get();
            return snap.exists ? (snap.data() || { unlocked: {}, daily: {} }) : { unlocked: {}, daily: {} };
        }
        return this.state.users[uid] || { unlocked: {}, daily: {} };
    }

    async getQuota({ userId, isPro = false }) {
        if (!userId) throw new LocalAnswerQuotaError('Authentication required.', { statusCode: 401, errorCode: 'AI_AUTH_ERROR' });
        const nowMs = this.clock();
        const { dateKey, resetAtMillis, resetAtIso } = getUtcDayWindow(nowMs);
        const userDoc = await this._readUserDoc(userId);
        return this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: Boolean(isPro), nowMs });
    }

    async getEntitlements({ userId, isPro = false }) {
        if (!userId) throw new LocalAnswerQuotaError('Authentication required.', { statusCode: 401, errorCode: 'AI_AUTH_ERROR' });
        const nowMs = this.clock();
        const { dateKey, resetAtMillis, resetAtIso } = getUtcDayWindow(nowMs);
        const userDoc = await this._readUserDoc(userId);
        return {
            unlockedAnswerIds: Object.keys(userDoc.unlocked || {}),
            quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: Boolean(isPro), nowMs })
        };
    }

    async createRewardIntent({ userId, answerId, isPro = false }) {
        if (!userId) throw new LocalAnswerQuotaError('Authentication required.', { statusCode: 401, errorCode: 'AI_AUTH_ERROR' });
        const cleanAnswerId = String(answerId || '').trim().toUpperCase();
        if (!isValidAnswerId(cleanAnswerId)) {
            throw new LocalAnswerQuotaError('Invalid Bible answer identifier.', { statusCode: 400, errorCode: 'INVALID_ANSWER_ID' });
        }
        if (isPro) {
            return {
                adRequired: false,
                alreadyUnlocked: true,
                answerId: cleanAnswerId,
                message: 'Pro accounts have unlimited access to prepared Bible answers without ads.'
            };
        }

        const nowMs = this.clock();
        const { dateKey, resetAtMillis, resetAtIso } = getUtcDayWindow(nowMs);
        const nonce = `${LOCAL_ANSWER_NONCE_PREFIX}${crypto.randomBytes(18).toString('base64url')}`;
        const expiresAt = nowMs + this.rewardTtlMs;

        if (this.mode === 'firestore' && this.firestoreDb) {
            return this.firestoreDb.runTransaction(async (tx) => {
                const userRef = this.firestoreDb.collection('local_answer_users').doc(userId);
                const rewardRef = this.firestoreDb.collection('local_answer_rewards').doc(nonce);
                const userSnap = await tx.get(userRef);
                const userDoc = userSnap.exists ? (userSnap.data() || { unlocked: {}, daily: {} }) : { unlocked: {}, daily: {} };
                userDoc.unlocked = userDoc.unlocked || {};
                userDoc.daily = userDoc.daily || {};

                if (userDoc.unlocked[cleanAnswerId]) {
                    return {
                        adRequired: false,
                        alreadyUnlocked: true,
                        answerId: cleanAnswerId,
                        quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                    };
                }

                const daily = this._pruneUserReservations(userDoc.daily[dateKey] || { used: 0, reservations: {} }, nowMs);
                const existingEntry = Object.entries(daily.reservations).find(([, r]) => r && r.answerId === cleanAnswerId);
                if (existingEntry) {
                    const [existingNonce, existingRes] = existingEntry;
                    return {
                        adRequired: true,
                        alreadyUnlocked: false,
                        rewardNonce: existingNonce,
                        purpose: 'local_answer',
                        userId,
                        answerId: cleanAnswerId,
                        expiresAtMillis: existingRes.expiresAt,
                        quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                    };
                }

                const used = Number(daily.used || 0);
                const reserved = Object.keys(daily.reservations).length;
                if (used + reserved >= this.freeDailyLimit) {
                    throw new LocalAnswerQuotaError('Daily prepared Bible answers limit reached (5/5). Try again after midnight UTC or upgrade to Pro.', {
                        statusCode: 429,
                        errorCode: 'LOCAL_ANSWER_DAILY_LIMIT_REACHED',
                        quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                    });
                }

                daily.reservations[nonce] = { answerId: cleanAnswerId, expiresAt };
                userDoc.daily[dateKey] = daily;
                tx.set(userRef, userDoc);
                tx.set(rewardRef, {
                    nonce,
                    purpose: 'local_answer',
                    userId,
                    answerId: cleanAnswerId,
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
                    purpose: 'local_answer',
                    userId,
                    answerId: cleanAnswerId,
                    expiresAtMillis: expiresAt,
                    quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                };
            });
        }

        return this._withLock(async () => {
            const userDoc = this.state.users[userId] || { unlocked: {}, daily: {} };
            userDoc.unlocked = userDoc.unlocked || {};
            userDoc.daily = userDoc.daily || {};

            if (userDoc.unlocked[cleanAnswerId]) {
                return {
                    adRequired: false,
                    alreadyUnlocked: true,
                    answerId: cleanAnswerId,
                    quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                };
            }

            const daily = this._pruneUserReservations(userDoc.daily[dateKey] || { used: 0, reservations: {} }, nowMs);
            const existingEntry = Object.entries(daily.reservations).find(([, r]) => r && r.answerId === cleanAnswerId);
            if (existingEntry) {
                const [existingNonce, existingRes] = existingEntry;
                return {
                    adRequired: true,
                    alreadyUnlocked: false,
                    rewardNonce: existingNonce,
                    purpose: 'local_answer',
                    userId,
                    answerId: cleanAnswerId,
                    expiresAtMillis: existingRes.expiresAt,
                    quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                };
            }

            const used = Number(daily.used || 0);
            const reserved = Object.keys(daily.reservations).length;
            if (used + reserved >= this.freeDailyLimit) {
                throw new LocalAnswerQuotaError('Daily prepared Bible answers limit reached (5/5). Try again after midnight UTC or upgrade to Pro.', {
                    statusCode: 429,
                    errorCode: 'LOCAL_ANSWER_DAILY_LIMIT_REACHED',
                    quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
                });
            }

            daily.reservations[nonce] = { answerId: cleanAnswerId, expiresAt };
            userDoc.daily[dateKey] = daily;
            this.state.users[userId] = userDoc;
            this.state.rewards[nonce] = {
                nonce,
                purpose: 'local_answer',
                userId,
                answerId: cleanAnswerId,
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
                purpose: 'local_answer',
                userId,
                answerId: cleanAnswerId,
                expiresAtMillis: expiresAt,
                quota: this._formatQuotaSnapshot({ userDoc, dateKey, resetAtMillis, resetAtIso, isPro: false, nowMs })
            };
        });
    }

    async releaseRewardIntent({ userId, nonce }) {
        if (!userId || !nonce || !String(nonce).startsWith(LOCAL_ANSWER_NONCE_PREFIX)) {
            return { released: false };
        }
        const nowMs = this.clock();

        if (this.mode === 'firestore' && this.firestoreDb) {
            return this.firestoreDb.runTransaction(async (tx) => {
                const rewardRef = this.firestoreDb.collection('local_answer_rewards').doc(nonce);
                const rewardSnap = await tx.get(rewardRef);
                if (!rewardSnap.exists) return { released: false };
                const reward = rewardSnap.data();
                if (reward.userId !== userId) return { released: false };
                if (reward.status === 'verified' || reward.status === 'consumed') return { released: false, alreadyVerified: true };

                const userRef = this.firestoreDb.collection('local_answer_users').doc(userId);
                const userSnap = await tx.get(userRef);
                if (userSnap.exists) {
                    const userDoc = userSnap.data();
                    const daily = userDoc?.daily?.[reward.dateKey];
                    if (daily && daily.reservations && daily.reservations[nonce]) {
                        delete daily.reservations[nonce];
                        tx.set(userRef, userDoc);
                    }
                }
                tx.update(rewardRef, { status: 'released', releasedAt: nowMs });
                return { released: true };
            });
        }

        return this._withLock(async () => {
            const reward = this.state.rewards[nonce];
            if (!reward || reward.userId !== userId) return { released: false };
            if (reward.status === 'verified' || reward.status === 'consumed') return { released: false, alreadyVerified: true };
            const userDoc = this.state.users[userId];
            if (userDoc?.daily?.[reward.dateKey]?.reservations?.[nonce]) {
                delete userDoc.daily[reward.dateKey].reservations[nonce];
            }
            reward.status = 'released';
            reward.releasedAt = nowMs;
            this._persistFile();
            return { released: true };
        });
    }

    async recordVerifiedSsvReward({ nonce, userId, transactionId, verifiedAt }) {
        if (!nonce || !String(nonce).startsWith(LOCAL_ANSWER_NONCE_PREFIX)) {
            return { accepted: false, statusCode: 400, errorCode: 'LOCAL_ANSWER_INVALID_NONCE', message: 'Invalid local answer reward nonce.' };
        }
        if (!userId || !transactionId) {
            return { accepted: false, statusCode: 400, errorCode: 'SSV_MISSING_REQUIRED_FIELDS', message: 'Missing required reward fields.' };
        }
        const nowMs = verifiedAt || this.clock();
        const txHash = hashTxId(transactionId);

        if (this.mode === 'firestore' && this.firestoreDb) {
            return this.firestoreDb.runTransaction(async (tx) => {
                const rewardRef = this.firestoreDb.collection('local_answer_rewards').doc(nonce);
                const txRef = this.firestoreDb.collection('local_answer_transactions').doc(transactionId);
                const tombRef = this.firestoreDb.collection('local_answer_deleted_tx_hashes').doc(txHash);

                const [rewardSnap, txSnap, tombSnap] = await Promise.all([tx.get(rewardRef), tx.get(txRef), tx.get(tombRef)]);
                if (tombSnap.exists && (tombSnap.data()?.expiresAt || 0) > nowMs) {
                    return { accepted: false, statusCode: 409, errorCode: 'REWARD_ALREADY_USED', message: 'Transaction already consumed.' };
                }
                if (txSnap.exists) {
                    const existing = txSnap.data();
                    if (existing.nonce === nonce && existing.userId === userId) {
                        return { accepted: true, duplicate: true, answerId: existing.answerId };
                    }
                    return { accepted: false, statusCode: 409, errorCode: 'REWARD_ALREADY_USED', message: 'Transaction ID already used.' };
                }
                if (!rewardSnap.exists) {
                    return { accepted: false, statusCode: 404, errorCode: 'REWARD_INVALID', message: 'Unknown local answer reward intent.' };
                }
                const reward = rewardSnap.data();
                if (reward.userId !== userId || reward.purpose !== 'local_answer') {
                    return { accepted: false, statusCode: 403, errorCode: 'REWARD_REQUEST_MISMATCH', message: 'Reward user/purpose mismatch.' };
                }
                if (reward.status === 'verified' || reward.status === 'consumed') {
                    return { accepted: reward.transactionId === transactionId, duplicate: true, statusCode: 409, errorCode: 'REWARD_ALREADY_USED' };
                }
                if (reward.expiresAt && reward.expiresAt < nowMs) {
                    return { accepted: false, statusCode: 410, errorCode: 'REWARD_EXPIRED', message: 'Reward intent expired.' };
                }

                const userRef = this.firestoreDb.collection('local_answer_users').doc(userId);
                const userSnap = await tx.get(userRef);
                const userDoc = userSnap.exists ? (userSnap.data() || { unlocked: {}, daily: {} }) : { unlocked: {}, daily: {} };
                userDoc.unlocked = userDoc.unlocked || {};
                userDoc.daily = userDoc.daily || {};

                const daily = this._pruneUserReservations(userDoc.daily[reward.dateKey] || { used: 0, reservations: {} }, nowMs);
                if (daily.reservations[nonce]) delete daily.reservations[nonce];

                if (!userDoc.unlocked[reward.answerId]) {
                    userDoc.unlocked[reward.answerId] = { unlockedAt: nowMs, transactionId, source: 'rewarded_ssv' };
                    daily.used = Number(daily.used || 0) + 1;
                }
                userDoc.daily[reward.dateKey] = daily;

                tx.set(userRef, userDoc);
                tx.set(txRef, { nonce, userId, answerId: reward.answerId, createdAt: nowMs });
                tx.update(rewardRef, { status: 'verified', transactionId, verifiedAt: nowMs });
                return { accepted: true, answerId: reward.answerId };
            });
        }

        return this._withLock(async () => {
            const tomb = this.state.deletedTxHashes[txHash];
            if (tomb && tomb.expiresAt > nowMs) {
                return { accepted: false, statusCode: 409, errorCode: 'REWARD_ALREADY_USED', message: 'Transaction already consumed.' };
            }
            const existingTx = this.state.transactions[transactionId];
            if (existingTx) {
                if (existingTx.nonce === nonce && existingTx.userId === userId) {
                    return { accepted: true, duplicate: true, answerId: existingTx.answerId };
                }
                return { accepted: false, statusCode: 409, errorCode: 'REWARD_ALREADY_USED', message: 'Transaction ID already used.' };
            }
            const reward = this.state.rewards[nonce];
            if (!reward) {
                return { accepted: false, statusCode: 404, errorCode: 'REWARD_INVALID', message: 'Unknown local answer reward intent.' };
            }
            if (reward.userId !== userId || reward.purpose !== 'local_answer') {
                return { accepted: false, statusCode: 403, errorCode: 'REWARD_REQUEST_MISMATCH', message: 'Reward user/purpose mismatch.' };
            }
            if (reward.status === 'verified' || reward.status === 'consumed') {
                return { accepted: reward.transactionId === transactionId, duplicate: true, statusCode: 409, errorCode: 'REWARD_ALREADY_USED' };
            }
            if (reward.expiresAt && reward.expiresAt < nowMs) {
                return { accepted: false, statusCode: 410, errorCode: 'REWARD_EXPIRED', message: 'Reward intent expired.' };
            }

            const userDoc = this.state.users[userId] || { unlocked: {}, daily: {} };
            userDoc.unlocked = userDoc.unlocked || {};
            userDoc.daily = userDoc.daily || {};
            const daily = this._pruneUserReservations(userDoc.daily[reward.dateKey] || { used: 0, reservations: {} }, nowMs);
            if (daily.reservations[nonce]) delete daily.reservations[nonce];

            if (!userDoc.unlocked[reward.answerId]) {
                userDoc.unlocked[reward.answerId] = { unlockedAt: nowMs, transactionId, source: 'rewarded_ssv' };
                daily.used = Number(daily.used || 0) + 1;
            }
            userDoc.daily[reward.dateKey] = daily;
            this.state.users[userId] = userDoc;
            this.state.transactions[transactionId] = { nonce, userId, answerId: reward.answerId, createdAt: nowMs };
            reward.status = 'verified';
            reward.transactionId = transactionId;
            reward.verifiedAt = nowMs;
            this._persistFile();
            return { accepted: true, answerId: reward.answerId };
        });
    }

    async getRewardStatus({ userId, nonce }) {
        if (!userId || !nonce || !String(nonce).startsWith(LOCAL_ANSWER_NONCE_PREFIX)) {
            return { found: false, verified: false, status: 'invalid' };
        }
        const reward = (this.mode === 'firestore' && this.firestoreDb)
            ? (await this.firestoreDb.collection('local_answer_rewards').doc(nonce).get()).data()
            : this.state.rewards[nonce];
        if (!reward || reward.userId !== userId) {
            return { found: false, verified: false, status: 'not_found' };
        }
        const verified = reward.status === 'verified' || reward.status === 'consumed';
        return {
            found: true,
            verified,
            status: reward.status,
            answerId: reward.answerId,
            purpose: 'local_answer'
        };
    }

    async deleteUserData(userId) {
        if (!userId) return { deletedUserDoc: false, deletedRewards: 0, preservedTxHashes: 0 };
        const nowMs = this.clock();
        const expiresAt = nowMs + DELETED_TX_ANTI_REPLAY_TTL_MS;

        if (this.mode === 'firestore' && this.firestoreDb) {
            const batch = this.firestoreDb.batch();
            const userRef = this.firestoreDb.collection('local_answer_users').doc(userId);
            const userSnap = await userRef.get();
            if (userSnap.exists) batch.delete(userRef);

            const rewardsSnap = await this.firestoreDb.collection('local_answer_rewards').where('userId', '==', userId).get();
            let preservedTxHashes = 0;
            for (const doc of rewardsSnap.docs) {
                const data = doc.data();
                if (data.transactionId) {
                    const txHash = hashTxId(data.transactionId);
                    batch.set(this.firestoreDb.collection('local_answer_deleted_tx_hashes').doc(txHash), { expiresAt });
                    batch.delete(this.firestoreDb.collection('local_answer_transactions').doc(data.transactionId));
                    preservedTxHashes++;
                }
                batch.delete(doc.ref);
            }
            await batch.commit();
            return { deletedUserDoc: userSnap.exists, deletedRewards: rewardsSnap.size, preservedTxHashes };
        }

        return this._withLock(async () => {
            const deletedUserDoc = Boolean(this.state.users[userId]);
            delete this.state.users[userId];
            let deletedRewards = 0;
            let preservedTxHashes = 0;
            for (const [nonce, reward] of Object.entries(this.state.rewards)) {
                if (reward.userId === userId) {
                    if (reward.transactionId) {
                        this.state.deletedTxHashes[hashTxId(reward.transactionId)] = { expiresAt };
                        delete this.state.transactions[reward.transactionId];
                        preservedTxHashes++;
                    }
                    delete this.state.rewards[nonce];
                    deletedRewards++;
                }
            }
            this._persistFile();
            return { deletedUserDoc, deletedRewards, preservedTxHashes };
        });
    }
}

module.exports = {
    LocalAnswerEntitlementService,
    LocalAnswerQuotaError,
    LOCAL_ANSWER_NONCE_PREFIX,
    DEFAULT_FREE_DAILY_LOCAL_ANSWER_LIMIT,
    isValidAnswerId
};

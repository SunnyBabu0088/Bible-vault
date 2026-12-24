/**
 * Provider-Wide Token-Aware Rate Scheduler & Capacity Ledger
 *
 * Enforces real upstream RPM, TPM, RPD, and TPD limits with ZERO paid infrastructure:
 * - Conservative Groq free-tier defaults: 10 RPM, 8,000 TPM, 100 RPD, 200,000 TPD.
 * - Dynamically honours LOWER account-specific limits from upstream HTTP response headers
 *   (`x-ratelimit-limit-*`, `x-ratelimit-remaining-*`, `x-ratelimit-reset-*`, `retry-after`).
 * - Supports expiring capacity reservations (used both before showing rewarded ads AND
 *   immediately before upstream dispatch).
 * - Atomic persistence modes:
 *     - 'firestore': Cloud Firestore document per provider (`biblenova_provider_capacity/{provider}`),
 *                    safe across process restarts AND multiple backend instances.
 *     - 'file':      Atomic temp-file + rename JSON store, safe across local restarts.
 *     - 'memory':    In-memory store strictly for unit/load tests.
 */

const fs = require('fs');
const path = require('path');

const MINUTE_MS = 60 * 1000;

const DEFAULT_LIMITS = {
    groq: { rpm: 10, tpm: 8000, rpd: 100, tpd: 200000 },
    deepseek: { rpm: 30, tpm: 60000, rpd: 200, tpd: 400000 },
    gemini: { rpm: 10, tpm: 100000, rpd: 200, tpd: 500000 }
};

function getUtcDateKey(nowMs = Date.now()) {
    const d = new Date(nowMs);
    return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, '0')}-${String(d.getUTCDate()).padStart(2, '0')}`;
}

function getNextUtcMidnightMs(nowMs = Date.now()) {
    const d = new Date(nowMs);
    return Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate() + 1, 0, 0, 0, 0);
}

/**
 * Parses Go/HTTP duration strings like "6s", "1m12.5s", "250ms", or numeric seconds.
 */
function parseDurationHeaderMs(raw) {
    if (raw === undefined || raw === null) return 0;
    const str = String(raw).trim();
    if (!str) return 0;
    if (/^\d+(\.\d+)?$/.test(str)) {
        return Math.ceil(parseFloat(str) * 1000);
    }
    let totalMs = 0;
    const re = /(\d+(?:\.\d+)?)(ms|h|m|s)/gi;
    let matched = false;
    let m;
    while ((m = re.exec(str)) !== null) {
        matched = true;
        const value = parseFloat(m[1]);
        const unit = m[2].toLowerCase();
        if (unit === 'ms') totalMs += value;
        else if (unit === 's') totalMs += value * 1000;
        else if (unit === 'm') totalMs += value * 60 * 1000;
        else if (unit === 'h') totalMs += value * 60 * 60 * 1000;
    }
    if (matched) return Math.ceil(totalMs);
    const asDate = Date.parse(str);
    if (!Number.isNaN(asDate)) {
        return Math.max(0, asDate - Date.now());
    }
    return 0;
}

function getHeader(headers, name) {
    if (!headers) return undefined;
    if (typeof headers.get === 'function') {
        const val = headers.get(name);
        return val === null ? undefined : val;
    }
    const lower = name.toLowerCase();
    for (const [k, v] of Object.entries(headers)) {
        if (k.toLowerCase() === lower) return v;
    }
    return undefined;
}

/**
 * Conservative, Telugu-safe token estimator without requiring native tokenizer binaries.
 * Telugu script uses more tokens per character than ASCII English.
 */
function estimateTokens(text = '', expectedOutputTokens = 450) {
    const str = String(text || '');
    let asciiChars = 0;
    let nonAsciiChars = 0;
    for (let i = 0; i < str.length; i++) {
        if (str.charCodeAt(i) <= 127) asciiChars++;
        else nonAsciiChars++;
    }
    const inputEstimate = Math.ceil(asciiChars / 3.5) + Math.ceil(nonAsciiChars * 1.1) + 120; // +120 system prompt cushion
    return inputEstimate + Math.max(0, expectedOutputTokens);
}

function createEmptyProviderState(nowMs, configured) {
    return {
        dateKey: getUtcDateKey(nowMs),
        dayRequests: 0,
        dayTokens: 0,
        minuteEvents: [],        // Array<{ ts, tokens }> within last 60s
        reservations: {},        // reservationId -> { tokens, createdAt, expiresAt, purpose, countedInMinute }
        cooldownUntilMs: 0,
        observedLimits: {
            rpm: null,
            tpm: null,
            rpd: null,
            tpd: null
        },
        configuredLimits: { ...configured },
        lastUpdatedMs: nowMs
    };
}

class ProviderRateScheduler {
    constructor(options = {}) {
        this.mode = options.mode || (options.firestoreDb ? 'firestore' : 'file');
        this.firestoreDb = options.firestoreDb || null;
        this.storePath = options.storePath || path.join(__dirname, '..', 'data', 'provider_capacity.json');
        this.clock = options.clock || (() => Date.now());
        this.defaultReservationTtlMs = options.defaultReservationTtlMs || 2 * 60 * 1000;
        this.configuredLimits = {
            groq: { ...DEFAULT_LIMITS.groq, ...(options.providerLimits?.groq || {}) },
            deepseek: { ...DEFAULT_LIMITS.deepseek, ...(options.providerLimits?.deepseek || {}) },
            gemini: { ...DEFAULT_LIMITS.gemini, ...(options.providerLimits?.gemini || {}) }
        };
        this.locks = new Map();
        this.fileState = this.mode === 'file' ? this._loadFileState() : {};
        this.memoryState = new Map();
    }

    _withLock(provider, fn) {
        const key = String(provider || 'default').toLowerCase();
        const prev = this.locks.get(key) || Promise.resolve();
        const next = prev.then(fn, fn);
        this.locks.set(key, next.catch(() => {}));
        return next;
    }

    _loadFileState() {
        try {
            if (fs.existsSync(this.storePath)) {
                const raw = fs.readFileSync(this.storePath, 'utf8');
                const parsed = JSON.parse(raw);
                if (parsed && typeof parsed === 'object') return parsed;
            }
        } catch (err) {
            console.warn(`[RateScheduler] Failed to load state (${this.storePath}): ${err.message}. Starting fresh.`);
        }
        return {};
    }

    _persistFileState() {
        if (this.mode !== 'file') return;
        const dir = path.dirname(this.storePath);
        if (!fs.existsSync(dir)) fs.mkdirSync(dir, { recursive: true });
        const tmp = `${this.storePath}.tmp.${process.pid}.${Date.now()}`;
        fs.writeFileSync(tmp, JSON.stringify(this.fileState), 'utf8');
        fs.renameSync(tmp, this.storePath);
    }

    _getConfigured(provider) {
        const key = String(provider || 'groq').toLowerCase();
        return this.configuredLimits[key] || DEFAULT_LIMITS.groq;
    }

    _effectiveLimits(state, provider) {
        const cfg = this._getConfigured(provider);
        const obs = state.observedLimits || {};
        const pick = (configuredVal, observedVal) => {
            if (Number.isFinite(observedVal) && observedVal > 0) {
                return Math.min(configuredVal, observedVal);
            }
            return configuredVal;
        };
        return {
            rpm: pick(cfg.rpm, obs.rpm),
            tpm: pick(cfg.tpm, obs.tpm),
            rpd: pick(cfg.rpd, obs.rpd),
            tpd: pick(cfg.tpd, obs.tpd)
        };
    }

    _normalizeAndPrune(state, provider, nowMs) {
        const cfg = this._getConfigured(provider);
        if (!state || typeof state !== 'object') {
            return createEmptyProviderState(nowMs, cfg);
        }
        const dateKey = getUtcDateKey(nowMs);
        if (state.dateKey !== dateKey) {
            state.dateKey = dateKey;
            state.dayRequests = 0;
            state.dayTokens = 0;
            // Keep unexpired pre-ad reservations only if they still fall inside TTL
        }
        if (!Array.isArray(state.minuteEvents)) state.minuteEvents = [];
        if (!state.reservations || typeof state.reservations !== 'object') state.reservations = {};
        if (!state.observedLimits || typeof state.observedLimits !== 'object') {
            state.observedLimits = { rpm: null, tpm: null, rpd: null, tpd: null };
        }

        const minuteCutoff = nowMs - MINUTE_MS;
        state.minuteEvents = state.minuteEvents.filter((e) => e && e.ts > minuteCutoff);

        for (const [resId, res] of Object.entries(state.reservations)) {
            if (!res || res.expiresAt <= nowMs) {
                delete state.reservations[resId];
            }
        }
        state.lastUpdatedMs = nowMs;
        return state;
    }

    _computeUsage(state) {
        let minuteRequests = 0;
        let minuteTokens = 0;
        for (const e of state.minuteEvents) {
            minuteRequests += 1;
            minuteTokens += e.tokens || 0;
        }
        let reservedRequests = 0;
        let reservedTokens = 0;
        for (const res of Object.values(state.reservations)) {
            reservedRequests += 1;
            reservedTokens += res.tokens || 0;
        }
        return {
            minuteRequests,
            minuteTokens,
            reservedRequests,
            reservedTokens,
            dayRequests: state.dayRequests || 0,
            dayTokens: state.dayTokens || 0
        };
    }

    _evaluateAdmission(state, provider, estimatedTokens, nowMs) {
        const limits = this._effectiveLimits(state, provider);
        const usage = this._computeUsage(state);

        if ((state.cooldownUntilMs || 0) > nowMs) {
            return {
                admitted: false,
                reason: 'PROVIDER_COOLDOWN',
                retryAfterMs: state.cooldownUntilMs - nowMs,
                resetAtMillis: state.cooldownUntilMs,
                limits,
                usage
            };
        }

        if (usage.dayRequests + usage.reservedRequests + 1 > limits.rpd) {
            const resetAt = getNextUtcMidnightMs(nowMs);
            return {
                admitted: false,
                reason: 'RPD_EXHAUSTED',
                retryAfterMs: Math.max(1000, resetAt - nowMs),
                resetAtMillis: resetAt,
                limits,
                usage
            };
        }

        if (usage.dayTokens + usage.reservedTokens + estimatedTokens > limits.tpd) {
            const resetAt = getNextUtcMidnightMs(nowMs);
            return {
                admitted: false,
                reason: 'TPD_EXHAUSTED',
                retryAfterMs: Math.max(1000, resetAt - nowMs),
                resetAtMillis: resetAt,
                limits,
                usage
            };
        }

        if (usage.minuteRequests + usage.reservedRequests + 1 > limits.rpm) {
            const oldestTs = state.minuteEvents.length > 0 ? state.minuteEvents[0].ts : nowMs;
            const retryAfterMs = Math.max(250, oldestTs + MINUTE_MS - nowMs);
            return {
                admitted: false,
                reason: 'RPM_EXHAUSTED',
                retryAfterMs,
                resetAtMillis: nowMs + retryAfterMs,
                limits,
                usage
            };
        }

        if (usage.minuteTokens + usage.reservedTokens + estimatedTokens > limits.tpm) {
            // Find earliest timestamp after which freeing tokens fits this request
            let freed = 0;
            const needed = (usage.minuteTokens + usage.reservedTokens + estimatedTokens) - limits.tpm;
            let retryAfterMs = MINUTE_MS;
            for (const ev of state.minuteEvents) {
                freed += ev.tokens || 0;
                if (freed >= needed) {
                    retryAfterMs = Math.max(250, ev.ts + MINUTE_MS - nowMs);
                    break;
                }
            }
            return {
                admitted: false,
                reason: 'TPM_EXHAUSTED',
                retryAfterMs,
                resetAtMillis: nowMs + retryAfterMs,
                limits,
                usage
            };
        }

        return { admitted: true, reason: 'ok', retryAfterMs: 0, resetAtMillis: null, limits, usage };
    }

    async _mutate(provider, fn) {
        const key = String(provider || 'groq').toLowerCase();

        if (this.mode === 'firestore' && this.firestoreDb) {
            const ref = this.firestoreDb.collection('biblenova_provider_capacity').doc(key);
            return this.firestoreDb.runTransaction(async (tx) => {
                const nowMs = this.clock();
                const snap = await tx.get(ref);
                const state = this._normalizeAndPrune(snap && snap.exists ? snap.data() : null, key, nowMs);
                const result = fn(state, nowMs);
                tx.set(ref, state);
                return result;
            });
        }

        return this._withLock(key, async () => {
            const nowMs = this.clock();
            if (this.mode === 'file') {
                const current = this._normalizeAndPrune(this.fileState[key] || null, key, nowMs);
                this.fileState[key] = current;
                const result = fn(current, nowMs);
                this._persistFileState();
                return result;
            }
            const current = this._normalizeAndPrune(this.memoryState.get(key) || null, key, nowMs);
            this.memoryState.set(key, current);
            return fn(current, nowMs);
        });
    }

    async reserveCapacity({ provider = 'groq', reservationId, estimatedTokens = 800, ttlMs = null, purpose = 'dispatch' }) {
        const tokens = Math.max(1, Math.ceil(estimatedTokens));
        const resId = String(reservationId || `cap_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`);
        const holdMs = ttlMs || this.defaultReservationTtlMs;

        return this._mutate(provider, (state, nowMs) => {
            // Re-using an active reservation (e.g. upgrading pre-ad reservation to dispatch)
            if (state.reservations[resId]) {
                state.reservations[resId].expiresAt = nowMs + holdMs;
                state.reservations[resId].purpose = purpose;
                return { admitted: true, reservationId: resId, reused: true, retryAfterMs: 0 };
            }

            const check = this._evaluateAdmission(state, provider, tokens, nowMs);
            if (!check.admitted) {
                return { ...check, reservationId: null };
            }

            state.reservations[resId] = {
                tokens,
                createdAt: nowMs,
                expiresAt: nowMs + holdMs,
                purpose
            };
            return {
                admitted: true,
                reservationId: resId,
                reused: false,
                retryAfterMs: 0,
                limits: check.limits,
                usage: this._computeUsage(state)
            };
        });
    }

    /**
     * Converts a reservation into committed minute+day usage once upstream completes,
     * OR releases it cleanly on transient failure so failed calls do not waste budget.
     */
    async reconcileUsage({ provider = 'groq', reservationId, actualTokens = null, succeeded = true, estimatedTokens = 0 }) {
        return this._mutate(provider, (state, nowMs) => {
            const res = reservationId ? state.reservations[reservationId] : null;
            if (reservationId && res) {
                delete state.reservations[reservationId];
            }
            if (!succeeded) {
                return { committed: false, released: Boolean(res) };
            }
            const usedTokens = Math.max(1, Math.ceil(
                Number.isFinite(actualTokens) && actualTokens > 0
                    ? actualTokens
                    : (res ? res.tokens : estimatedTokens || 600)
            ));
            state.dayRequests = (state.dayRequests || 0) + 1;
            state.dayTokens = (state.dayTokens || 0) + usedTokens;
            state.minuteEvents.push({ ts: nowMs, tokens: usedTokens });
            return { committed: true, usedTokens };
        });
    }

    async releaseReservation({ provider = 'groq', reservationId }) {
        if (!reservationId) return { released: false };
        return this._mutate(provider, (state) => {
            const existed = Boolean(state.reservations[reservationId]);
            delete state.reservations[reservationId];
            return { released: existed };
        });
    }

    /**
     * Reads upstream rate-limit headers (e.g. Groq / OpenAI format) and tightens
     * local limits or applies exact `Retry-After` cooldowns without ever loosening caps.
     */
    async applyUpstreamHeaders({ provider = 'groq', headers, statusCode = 200 }) {
        if (!headers && statusCode !== 429) return null;

        const retryAfterMs = parseDurationHeaderMs(getHeader(headers, 'retry-after'));
        const limitReq = parseInt(getHeader(headers, 'x-ratelimit-limit-requests'), 10);
        const limitTok = parseInt(getHeader(headers, 'x-ratelimit-limit-tokens'), 10);
        const remReq = parseInt(getHeader(headers, 'x-ratelimit-remaining-requests'), 10);
        const remTok = parseInt(getHeader(headers, 'x-ratelimit-remaining-tokens'), 10);
        const resetReqMs = parseDurationHeaderMs(getHeader(headers, 'x-ratelimit-reset-requests'));
        const resetTokMs = parseDurationHeaderMs(getHeader(headers, 'x-ratelimit-reset-tokens'));

        return this._mutate(provider, (state, nowMs) => {
            const cfg = this._getConfigured(provider);

            // Tighten effective limits if the upstream account reports LOWER limits
            if (Number.isFinite(limitReq) && limitReq > 0) {
                if (limitReq < cfg.rpd) {
                    state.observedLimits.rpd = state.observedLimits.rpd
                        ? Math.min(state.observedLimits.rpd, limitReq)
                        : limitReq;
                }
            }
            if (Number.isFinite(limitTok) && limitTok > 0) {
                if (limitTok < cfg.tpm) {
                    state.observedLimits.tpm = state.observedLimits.tpm
                        ? Math.min(state.observedLimits.tpm, limitTok)
                        : limitTok;
                }
            }

            let cooldownMs = 0;
            if (statusCode === 429) {
                cooldownMs = Math.max(retryAfterMs, resetReqMs, resetTokMs, 5000);
                // Cap runaway cooldown to 1 hour unless daily reset
                cooldownMs = Math.min(cooldownMs, 60 * 60 * 1000);
                state.cooldownUntilMs = Math.max(state.cooldownUntilMs || 0, nowMs + cooldownMs);
            } else if (remReq === 0 && resetReqMs > 0) {
                cooldownMs = Math.min(resetReqMs, 60 * 60 * 1000);
                state.cooldownUntilMs = Math.max(state.cooldownUntilMs || 0, nowMs + cooldownMs);
            } else if (remTok === 0 && resetTokMs > 0) {
                cooldownMs = Math.min(resetTokMs, 60 * 60 * 1000);
                state.cooldownUntilMs = Math.max(state.cooldownUntilMs || 0, nowMs + cooldownMs);
            }

            return {
                cooldownUntilMs: state.cooldownUntilMs,
                observedLimits: { ...state.observedLimits },
                effectiveLimits: this._effectiveLimits(state, provider)
            };
        });
    }

    async getStatus(provider = 'groq') {
        const key = String(provider || 'groq').toLowerCase();
        return this._mutate(key, (state, nowMs) => ({
            provider: key,
            mode: this.mode,
            dateKey: state.dateKey,
            limits: this._effectiveLimits(state, key),
            usage: this._computeUsage(state),
            cooldownRemainingMs: Math.max(0, (state.cooldownUntilMs || 0) - nowMs)
        }));
    }
}

module.exports = {
    ProviderRateScheduler,
    estimateTokens,
    parseDurationHeaderMs,
    DEFAULT_LIMITS
};

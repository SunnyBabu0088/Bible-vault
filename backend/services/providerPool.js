/**
 * ProviderKeyPool - Secure multi-key health and failover manager
 * 
 * Tracks:
 * - keyId (e.g. gemini_1, groq_1)
 * - status: HEALTHY | COOLDOWN | UNHEALTHY
 * - failureCount, lastSuccess, lastFailure, cooldownUntil
 * 
 * Rules:
 * - Sticky healthy key (stick with working key on success)
 * - Controlled failover on transient error (429, 503, timeout)
 * - Disqualification on auth/client error (401, 403, invalid key)
 * - NEVER log or return key values
 */

class ProviderKeyPool {
    constructor(providerName, rawKeys = []) {
        this.providerName = providerName;
        this.keys = rawKeys.map((item, index) => ({
            keyId: item.id || `${providerName.toLowerCase()}_${index + 1}`,
            keyValue: item.key,
            status: 'HEALTHY',
            failureCount: 0,
            lastSuccess: null,
            lastFailure: null,
            cooldownUntil: 0
        }));
        this.activeKeyIndex = 0;
    }

    /**
     * Check if any keys are configured in this pool
     */
    hasKeys() {
        return this.keys.length > 0;
    }

    /**
     * Get number of configured keys
     */
    getKeyCount() {
        return this.keys.length;
    }

    /**
     * Select the next healthy or recovered key.
     * Returns { keyId, keyValue } or null if all keys are unavailable.
     */
    acquireKey() {
        if (this.keys.length === 0) return null;

        const now = Date.now();

        // 1. Check if current active key is healthy or has passed cooldown
        const current = this.keys[this.activeKeyIndex];
        if (current.status === 'HEALTHY') {
            return { keyId: current.keyId, keyValue: current.keyValue };
        }
        if (current.status === 'COOLDOWN' && now >= current.cooldownUntil) {
            current.status = 'HEALTHY';
            current.failureCount = 0;
            return { keyId: current.keyId, keyValue: current.keyValue };
        }

        // 2. Scan remaining keys for a healthy or recovered key
        for (let i = 0; i < this.keys.length; i++) {
            const idx = (this.activeKeyIndex + i) % this.keys.length;
            const candidate = this.keys[idx];

            if (candidate.status === 'HEALTHY') {
                this.activeKeyIndex = idx;
                return { keyId: candidate.keyId, keyValue: candidate.keyValue };
            }
            if (candidate.status === 'COOLDOWN' && now >= candidate.cooldownUntil) {
                candidate.status = 'HEALTHY';
                candidate.failureCount = 0;
                this.activeKeyIndex = idx;
                return { keyId: candidate.keyId, keyValue: candidate.keyValue };
            }
        }

        // 3. If all keys are in cooldown or unhealthy, return null
        return null;
    }

    /**
     * Record a successful request with this key
     */
    recordSuccess(keyId) {
        const entry = this.keys.find(k => k.keyId === keyId);
        if (!entry) return;

        entry.status = 'HEALTHY';
        entry.failureCount = 0;
        entry.lastSuccess = Date.now();
        entry.cooldownUntil = 0;
    }

    /**
     * Record a failure with this key
     * @param {string} keyId
     * @param {boolean} isTransient - true for 429, 503, ETIMEDOUT; false for 401, 403
     */
    recordFailure(keyId, isTransient = true) {
        const entry = this.keys.find(k => k.keyId === keyId);
        if (!entry) return;

        entry.failureCount++;
        entry.lastFailure = Date.now();

        if (!isTransient) {
            // Non-transient auth/permission failure: disqualify permanently
            entry.status = 'UNHEALTHY';
            entry.cooldownUntil = Infinity;
            console.warn(`[${this.providerName}Pool] Key ${keyId} marked UNHEALTHY (non-retryable auth/permission error).`);
        } else {
            // Transient failure: cooldown with exponential backoff and jitter
            entry.status = 'COOLDOWN';
            const baseCooldown = Math.min(30000, Math.pow(2, Math.min(entry.failureCount, 5)) * 1000);
            const jitter = Math.floor(Math.random() * 1000);
            entry.cooldownUntil = Date.now() + baseCooldown + jitter;
            console.warn(`[${this.providerName}Pool] Key ${keyId} in COOLDOWN for ${baseCooldown + jitter}ms (failure count: ${entry.failureCount}).`);
        }

        // Advance activeKeyIndex to try the next key on future calls
        this.activeKeyIndex = (this.activeKeyIndex + 1) % this.keys.length;
    }

    /**
     * Get safe status summary for diagnostics without leaking keys
     */
    getSafeStatus() {
        const now = Date.now();
        return this.keys.map(k => ({
            keyId: k.keyId,
            status: k.status === 'COOLDOWN' && now >= k.cooldownUntil ? 'RECOVERED' : k.status,
            failureCount: k.failureCount,
            hasLastSuccess: Boolean(k.lastSuccess),
            inCooldown: k.status === 'COOLDOWN' && now < k.cooldownUntil
        }));
    }
}

module.exports = { ProviderKeyPool };

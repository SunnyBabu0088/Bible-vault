/**
 * CircuitBreaker — Protects upstream AI providers and ensures fast graceful failure
 * 
 * States:
 * - CLOSED: Normal operation; requests pass through.
 * - OPEN: Provider degraded/failing repeatedly; fail-fast with friendly busy message.
 * - HALF_OPEN: Cooldown elapsed; allow trial request to probe health.
 */

class CircuitBreaker {
    constructor(options = {}) {
        this.failureThreshold = options.failureThreshold || 5;
        this.cooldownMs = options.cooldownMs || 30000;
        this.state = 'CLOSED'; // CLOSED, OPEN, HALF_OPEN
        this.failureCount = 0;
        this.lastStateChange = Date.now();
        this.lastFailureTime = null;
    }

    /**
     * Check if request should be permitted
     */
    canExecute() {
        if (this.state === 'CLOSED') return true;

        if (this.state === 'OPEN') {
            if (Date.now() - this.lastStateChange > this.cooldownMs) {
                this.state = 'HALF_OPEN';
                this.lastStateChange = Date.now();
                return true;
            }
            return false;
        }

        // HALF_OPEN allows trial execution
        return true;
    }

    /**
     * Record successful execution
     */
    recordSuccess() {
        this.failureCount = 0;
        this.state = 'CLOSED';
        this.lastStateChange = Date.now();
    }

    /**
     * Record failure
     * @param {boolean} isTransient - Only trip circuit on transient upstream failures (5xx, 429, timeout)
     */
    recordFailure(isTransient = true) {
        if (!isTransient) return;

        this.failureCount++;
        this.lastFailureTime = Date.now();

        if (this.failureCount >= this.failureThreshold || this.state === 'HALF_OPEN') {
            this.state = 'OPEN';
            this.lastStateChange = Date.now();
            console.warn(`[CircuitBreaker] Circuit TRIPPED to OPEN. Failure count: ${this.failureCount}. Cooldown: ${this.cooldownMs}ms`);
        }
    }

    /**
     * Get circuit status
     */
    getStatus() {
        const remainingCooldown = this.state === 'OPEN'
            ? Math.max(0, this.cooldownMs - (Date.now() - this.lastStateChange))
            : 0;

        return {
            state: this.state,
            failureCount: this.failureCount,
            failureThreshold: this.failureThreshold,
            cooldownRemainingMs: remainingCooldown
        };
    }

    /**
     * Reset breaker to CLOSED
     */
    reset() {
        this.state = 'CLOSED';
        this.failureCount = 0;
        this.lastStateChange = Date.now();
    }
}

module.exports = { CircuitBreaker };

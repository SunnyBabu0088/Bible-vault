/**
 * AIProvider Base Class & Contract
 * 
 * Provides standard interface for all AI providers:
 * - name: string
 * - isConfigured(): boolean
 * - generate({ prompt, contents, messages, timeoutMs, requestId }): Promise<ProviderResponse>
 * - circuitBreaker: CircuitBreaker
 */

const { CircuitBreaker } = require('./circuitBreaker');

class BaseAIProvider {
    constructor(name, options = {}) {
        this.name = name;
        this.circuitBreaker = new CircuitBreaker(options.circuitBreaker || {});
    }

    /**
     * Whether this provider has valid credentials configured
     */
    isConfigured() {
        throw new Error('isConfigured() must be implemented by subclass');
    }

    /**
     * Generate completion
     */
    async generate(params) {
        throw new Error('generate() must be implemented by subclass');
    }

    /**
     * Get provider diagnostic status
     */
    getStatus() {
        return {
            name: this.name,
            configured: this.isConfigured(),
            circuitBreaker: this.circuitBreaker.getStatus()
        };
    }
}

module.exports = { BaseAIProvider };

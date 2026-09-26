/**
 * AI Response Cache
 * 
 * Provides an in-memory LRU cache with TTL for common, deterministic Bible questions.
 * 
 * Rules:
 * 1. Safe deterministic questions only (e.g., "Explain John 3:16", "What is salvation?").
 * 2. NEVER caches private or multi-turn conversational history.
 * 3. Cache key: SHA-256(normalized_prompt + translation + model).
 * 4. Exposes metrics (hits, misses, hitRate, size).
 */

const crypto = require('crypto');

class AICache {
    constructor(options = {}) {
        this.maxSize = options.maxSize || 500;
        this.defaultTtlMs = options.ttlMs || 60 * 60 * 1000; // 1 hour default
        this.cache = new Map(); // key -> { response, expiresAt, hits, createdAt }
        this.stats = {
            hits: 0,
            misses: 0,
            evictions: 0
        };
    }

    /**
     * Determine if a request is safe to cache
     */
    isCacheable({ message, history, bibleContext }) {
        if (!message || typeof message !== 'string') return false;
        // Do NOT cache if this request contains multi-turn history (personal conversation)
        if (history && Array.isArray(history) && history.length > 0) {
            return false;
        }
        // Do NOT cache excessively long prompts (often complex personal queries)
        const trimmed = message.trim();
        if (trimmed.length < 5 || trimmed.length > 500) {
            return false;
        }
        return true;
    }

    /**
     * Compute deterministic cache key
     */
    generateKey(message, modelName = 'gemini-2.5-flash', context = '') {
        const normalizedPrompt = message.trim().toLowerCase().replace(/[^\p{L}\p{N}\s:]/gu, '');
        const normalizedContext = (context || '').trim().toLowerCase();
        const rawKey = `${modelName}:${normalizedPrompt}:${normalizedContext}`;
        return crypto.createHash('sha256').update(rawKey).digest('hex');
    }

    /**
     * Get item from cache
     */
    get(key) {
        if (!this.cache.has(key)) {
            this.stats.misses++;
            return null;
        }

        const entry = this.cache.get(key);
        if (Date.now() > entry.expiresAt) {
            this.cache.delete(key);
            this.stats.misses++;
            return null;
        }

        // Move to end (LRU behavior)
        this.cache.delete(key);
        entry.hits++;
        this.cache.set(key, entry);
        this.stats.hits++;

        return entry.response;
    }

    /**
     * Put item into cache
     */
    set(key, response, customTtlMs = null) {
        if (this.cache.size >= this.maxSize) {
            // Evict oldest (first inserted in Map iterator)
            const oldestKey = this.cache.keys().next().value;
            this.cache.delete(oldestKey);
            this.stats.evictions++;
        }

        const ttl = customTtlMs || this.defaultTtlMs;
        this.cache.set(key, {
            response,
            expiresAt: Date.now() + ttl,
            hits: 0,
            createdAt: Date.now()
        });
    }

    /**
     * Clear expired entries
     */
    prune() {
        const now = Date.now();
        for (const [key, entry] of this.cache.entries()) {
            if (now > entry.expiresAt) {
                this.cache.delete(key);
            }
        }
    }

    /**
     * Clear entire cache
     */
    clear() {
        this.cache.clear();
        this.stats.hits = 0;
        this.stats.misses = 0;
        this.stats.evictions = 0;
    }

    /**
     * Get cache statistics
     */
    getStats() {
        const total = this.stats.hits + this.stats.misses;
        const hitRate = total > 0 ? (this.stats.hits / total * 100).toFixed(1) + '%' : '0%';
        return {
            size: this.cache.size,
            maxSize: this.maxSize,
            hits: this.stats.hits,
            misses: this.stats.misses,
            evictions: this.stats.evictions,
            hitRate
        };
    }
}

module.exports = { AICache };

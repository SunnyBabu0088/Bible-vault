/**
 * AI Response Cache
 *
 * Provides an in-memory LRU cache with TTL for common, deterministic Bible questions.
 *
 * Rules:
 * 1. Safe deterministic, non-personalized questions only (never multi-turn history or PII).
 * 2. Cache key includes language, Bible translation, Scripture reference (book:chapter:verse),
 *    provider/model, safety policy version, and age band.
 * 3. NEVER shares personalized or multi-turn chat responses between users.
 * 4. Exposes metrics (hits, misses, hitRate, size, evictions).
 */

const crypto = require('crypto');

const PERSONAL_QUERY_PATTERNS = [
    /\b(my\s+(wife|husband|son|daughter|mom|dad|mother|father|boyfriend|girlfriend|boss|friend|life|marriage|debt|salary|password|phone|email|address|medical|diagnosis|court|lawsuit))\b/i,
    /\b(i\s+(am\s+depressed|want\s+to\s+die|feel\s+suicidal|cheated|committed\s+a\s+crime|need\s+legal\s+advice))\b/i,
    /\b[\w.+-]+@[\w-]+\.[\w.-]+\b/,
    /\b\d{10,}\b/
];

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
     * Determine if a request is safe to cache and share via single-flight deduplication
     */
    isCacheable({ message, history, bibleContext }) {
        if (!message || typeof message !== 'string') return false;
        // NEVER cache or share if request contains multi-turn conversational history
        if (history && Array.isArray(history) && history.length > 0) {
            return false;
        }
        const trimmed = message.trim();
        if (trimmed.length < 5 || trimmed.length > 350) {
            return false;
        }
        // Reject likely personal/private prompts
        for (const pat of PERSONAL_QUERY_PATTERNS) {
            if (pat.test(trimmed)) return false;
        }
        // Reject user-supplied arbitrary long verseText that might carry injected personal text
        if (bibleContext && bibleContext.verseText && String(bibleContext.verseText).length > 800) {
            return false;
        }
        return true;
    }

    /**
     * Compute deterministic cache key scoped by language, Bible translation,
     * Scripture reference (book:chapter:verse), provider/model, and safety policy version.
     */
    generateKey(message, modelName = 'default', context = '', meta = null) {
        const normalizedPrompt = String(message || '')
            .trim()
            .toLowerCase()
            .replace(/[^\p{L}\p{N}\s:]/gu, '')
            .replace(/\s+/g, ' ');
        const normalizedContext = String(context || '').trim().toLowerCase();
        const lang = meta?.language ? String(meta.language).trim().toLowerCase() : 'auto';
        const translation = meta?.translation ? String(meta.translation).trim().toLowerCase() : 'default';
        const policyVersion = meta?.safetyPolicyVersion ? String(meta.safetyPolicyVersion).trim().toLowerCase() : 'v1';
        const rawKey = `${modelName}|${policyVersion}|${lang}|${translation}|${normalizedContext}|${normalizedPrompt}`;
        return crypto.createHash('sha256').update(rawKey).digest('hex');
    }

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

    set(key, response, customTtlMs = null) {
        if (this.cache.size >= this.maxSize) {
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

    prune() {
        const now = Date.now();
        for (const [key, entry] of this.cache.entries()) {
            if (now > entry.expiresAt) {
                this.cache.delete(key);
            }
        }
    }

    clear() {
        this.cache.clear();
        this.stats.hits = 0;
        this.stats.misses = 0;
        this.stats.evictions = 0;
    }

    getStats() {
        const total = this.stats.hits + this.stats.misses;
        const hitRate = total > 0 ? ((this.stats.hits / total) * 100).toFixed(1) + '%' : '0%';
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

module.exports = { AICache, PERSONAL_QUERY_PATTERNS };

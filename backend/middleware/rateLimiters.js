/**
 * Production Rate Limiting Middleware
 * 
 * Provides:
 * 1. Global API rate limiting by client IP
 * 2. Dedicated AI User Rate Limiter (by userId or IP)
 * 3. Consistent 429 responses with safe messages (never exposes quota/internals)
 */

const rateLimit = require('express-rate-limit');
const { config } = require('../config');

// Standard safe 429 response payload
const rateLimitResponse = {
    success: false,
    errorCode: 'AI_RATE_LIMIT',
    message: 'Too many AI requests. Please try again shortly.'
};

/**
 * Key generator prioritizing authenticated user ID over IP
 */
function userKeyGenerator(req) {
    if (req.userId && req.userId !== 'dev-user-local') {
        return `user:${req.userId}`;
    }
    return `ip:${req.ip}`;
}

/**
 * General API Limiter: 600 requests / min per IP (protects backend from scraping / DoS)
 */
const generalLimiter = rateLimit({
    windowMs: 60 * 1000,
    max: parseInt(process.env.GENERAL_RPM_LIMIT, 10) || 600,
    message: rateLimitResponse,
    standardHeaders: true,
    legacyHeaders: false,
    validate: { xForwardedForHeader: false }
});

/**
 * AI Endpoint Limiter: configurable via config.aiRpmLimit (default: 60 req/min per user)
 */
const aiLimiter = rateLimit({
    windowMs: 60 * 1000,
    max: config.aiRpmLimit || 60,
    keyGenerator: userKeyGenerator,
    message: rateLimitResponse,
    standardHeaders: true,
    legacyHeaders: false,
    validate: { xForwardedForHeader: false }
});

/**
 * Reward-intent limiter: prevents abuse/flooding of nonce generation (20 req/min per user)
 */
const rewardIntentLimiter = rateLimit({
    windowMs: 60 * 1000,
    max: parseInt(process.env.REWARD_INTENT_RPM_LIMIT, 10) || 20,
    keyGenerator: userKeyGenerator,
    message: {
        success: false,
        errorCode: 'AI_RATE_LIMIT',
        message: 'Too many reward requests. Please wait a moment and try again.'
    },
    standardHeaders: true,
    legacyHeaders: false,
    validate: { xForwardedForHeader: false }
});

/**
 * AI report limiter: prevents spam/flooding of Firestore ai_reports (10 req / 15 min per user/IP)
 */
const reportLimiter = rateLimit({
    windowMs: 15 * 60 * 1000,
    max: parseInt(process.env.AI_REPORT_LIMIT_15M, 10) || 10,
    keyGenerator: userKeyGenerator,
    message: {
        success: false,
        errorCode: 'AI_RATE_LIMIT',
        message: 'Too many reports submitted. Please try again later.'
    },
    standardHeaders: true,
    legacyHeaders: false,
    validate: { xForwardedForHeader: false }
});

module.exports = {
    generalLimiter,
    aiLimiter,
    rewardIntentLimiter,
    reportLimiter
};

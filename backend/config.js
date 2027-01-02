/**
 * Centralized Backend Configuration & Validation Schema
 * 
 * Responsibilities:
 * 1. Loads .env from backend and root directories without leaking secrets
 * 2. Validates schema and presence of multi-key pools (Gemini & Groq)
 * 3. Configures production scaling settings (concurrency, queue, cache, rate limits)
 * 4. Provides safe diagnostic helpers without leaking secret values
 */

const path = require('path');
const dotenv = require('dotenv');

// Load environment variables without overriding host/Render environment variables
dotenv.config({ path: path.join(__dirname, '.env'), override: false });
dotenv.config({ path: path.join(__dirname, '..', '.env'), override: false });
dotenv.config({ override: false });

function extractKeyPool(prefix, singleKeyName) {
    const keys = [];
    const seen = new Set();

    const addKey = (id, raw) => {
        if (!raw || typeof raw !== 'string') return;
        const candidates = raw.includes(',') ? raw.split(',') : [raw];
        for (const item of candidates) {
            const trimmed = item.trim();
            if (trimmed.length > 0 && !trimmed.includes('your_') && !seen.has(trimmed)) {
                seen.add(trimmed);
                keys.push({ id: id || `${prefix.toLowerCase()}_${keys.length + 1}`, key: trimmed });
            }
        }
    };

    // 1. Primary/single key (e.g. GEMINI_API_KEY)
    if (process.env[singleKeyName]) {
        addKey(`${prefix.toLowerCase()}_1`, process.env[singleKeyName]);
    }

    // 2. Numbered keys 1 through 50 (e.g. GEMINI_API_KEY_1, GEMINI_API_KEY_2, etc.)
    for (let i = 1; i <= 50; i++) {
        const val = process.env[`${prefix}_${i}`];
        if (val) {
            addKey(`${prefix.toLowerCase()}_${i}`, val);
        }
    }

    // 3. Any additional environment variables starting with prefix (e.g. GEMINI_API_KEY_BACKUP, GEMINI_API_KEYS)
    const regex = new RegExp(`^${prefix}(_.*)?$`, 'i');
    for (const [envKey, envVal] of Object.entries(process.env)) {
        if (regex.test(envKey) && envVal && typeof envVal === 'string') {
            addKey(`${envKey.toLowerCase()}`, envVal);
        }
    }

    return keys;
}

const rawGeminiKeys = extractKeyPool('GEMINI_API_KEY', 'GEMINI_API_KEY');
// Compliance safeguard: NEVER rotate multiple API keys to evade provider rate/quota limits.
const allowKeyRotation = process.env.AI_ALLOW_KEY_ROTATION === 'true';
if (!allowKeyRotation && rawGeminiKeys.length > 1) {
    console.warn(`[Config] Ignoring ${rawGeminiKeys.length - 1} extra GEMINI_API_KEY entries (single-key compliance mode enforced to respect provider limits).`);
}
const geminiKeys = allowKeyRotation ? rawGeminiKeys : rawGeminiKeys.slice(0, 1);
const deepseekKeys = extractKeyPool('DEEPSEEK_API_KEY', 'DEEPSEEK_API_KEY');
const groqKeys = extractKeyPool('GROQ_API_KEY', 'GROQ_API_KEY');
const aqKeys = extractKeyPool('AQ_API_KEY', 'AQ_API_KEY');

const CANONICAL_GOOGLE_PLAY_PACKAGE = 'com.biblevault.app';
const rawConfiguredPlayPackage = (process.env.GOOGLE_PLAY_PACKAGE_NAME || '').trim();
if (rawConfiguredPlayPackage && rawConfiguredPlayPackage !== CANONICAL_GOOGLE_PLAY_PACKAGE) {
    console.warn(`[Config] Overriding mismatched GOOGLE_PLAY_PACKAGE_NAME='${rawConfiguredPlayPackage}' with '${CANONICAL_GOOGLE_PLAY_PACKAGE}' to match Android applicationId.`);
}

const config = {
    port: parseInt(process.env.PORT, 10) || 3000,
    host: process.env.HOST || '0.0.0.0',
    nodeEnv: process.env.NODE_ENV || 'development',

    // AI Provider Configuration
    primaryProvider: (process.env.AI_PRIMARY_PROVIDER || 'deepseek').trim().toLowerCase(),
    fallbackProvider: (process.env.AI_FALLBACK_PROVIDER || 'gemini').trim().toLowerCase(),

    // Central master switch for external Live AI across all routes, fallbacks, health checks, and rewarded ads.
    // Defaults strictly to false (fail-closed) for staged local-first Google Play releases.
    liveAiEnabled: process.env.LIVE_AI_ENABLED === 'true',

    // Adult-only AI access policy mode:
    // - 'manual_review' (STRICT PRODUCTION DEFAULT): requires independent server-side verification.
    // - 'store_gated_18_plus': for 18+ Play Store builds distributed with Restrict Minor Access
    //   and neutral local DOB screening; keeps declared vs verified states strictly separate and
    //   never auto-enables ads, analytics, or personalization.
    // Any unknown value fails closed to 'manual_review'.
    adultPolicyMode: (String(process.env.ADULT_POLICY_MODE || 'manual_review').trim().toLowerCase() === 'store_gated_18_plus')
        ? 'store_gated_18_plus'
        : 'manual_review',

    // Mixed-Audience & Per-Provider Enable/Disable Flags
    // When MIXED_AUDIENCE_MODE=true, Gemini Developer API is unconditionally disabled
    // across all routing, fallback, retry, and health-check paths (18+ ToS restriction).
    mixedAudienceMode: process.env.MIXED_AUDIENCE_MODE === 'true',
    allowGemini: process.env.AI_ALLOW_GEMINI !== 'false' && process.env.MIXED_AUDIENCE_MODE !== 'true',
    allowGroq: process.env.AI_ALLOW_GROQ !== 'false',
    allowDeepseek: process.env.AI_ALLOW_DEEPSEEK !== 'false',
    // Intentional local-only mode: ONLY when all three AI_ALLOW_* flags are explicitly 'false'
    allAiProvidersExplicitlyDisabled:
        process.env.AI_ALLOW_GEMINI === 'false' &&
        process.env.AI_ALLOW_GROQ === 'false' &&
        process.env.AI_ALLOW_DEEPSEEK === 'false',
    // Never assume Groq/DeepSeek/Gemini permit 13-17 end users without verified applicable terms
    providerTeenEligible: {
        gemini: false, // Gemini Developer API ToS strictly forbids <18 API clients
        groq: process.env.GROQ_TEEN_TERMS_VERIFIED === 'true',
        deepseek: process.env.DEEPSEEK_TEEN_TERMS_VERIFIED === 'true'
    },

    deepseekModel: process.env.DEEPSEEK_MODEL || 'deepseek-chat',
    deepseekFallbackModels: ['deepseek-reasoner'],
    deepseekKeys,
    deepseekApiKey: deepseekKeys.length > 0 ? deepseekKeys[0].key : '',

    // Gemini Developer API — updated off deprecated gemini-2.5-flash to official active model
    geminiModel: process.env.GEMINI_MODEL || 'gemini-3.5-flash-lite',
    geminiFallbackModels: ['gemini-3.8-flash'],
    geminiKeys,
    geminiApiKey: geminiKeys.length > 0 ? geminiKeys[0].key : '',

    groqModel: process.env.GROQ_MODEL || 'openai/gpt-oss-20b',
    groqFallbackModels: ['qwen/qwen3.8-27b', 'openai/gpt-oss-120b', 'llama-3.3-70b-versatile'],
    groqKeys,
    groqApiKey: groqKeys.length > 0 ? groqKeys[0].key : '',

    aqKeys,

    // Production Scalability & AI Guardrails
    aiMaxConcurrentRequests: parseInt(process.env.AI_MAX_CONCURRENT_REQUESTS, 10) || 10,
    aiQueueMaxSize: parseInt(process.env.AI_QUEUE_MAX_SIZE, 10) || 500,
    aiQueueTimeoutMs: parseInt(process.env.AI_QUEUE_TIMEOUT_MS, 10) || 30000,
    aiRequestTimeoutMs: parseInt(process.env.AI_REQUEST_TIMEOUT_MS, 10) || 25000,
    aiMaxQueuedPerUser: parseInt(process.env.AI_MAX_QUEUED_PER_USER, 10) || 2,
    aiProStarvationLimit: parseInt(process.env.AI_PRO_STARVATION_LIMIT, 10) || 3,
    aiAdCapacityReserveMs: parseInt(process.env.AI_AD_CAPACITY_RESERVE_MS, 10) || 120000,
    aiSafetyPolicyVersion: (process.env.AI_SAFETY_POLICY_VERSION || 'v2-option2').trim(),
    aiRpmLimit: parseInt(process.env.AI_RPM_LIMIT, 10) || 60,
    aiDailyLimit: parseInt(process.env.AI_DAILY_LIMIT, 10) || 200,
    freeDailyAiLimit: parseInt(process.env.FREE_DAILY_AI_LIMIT, 10) || 3,
    freeDailyLocalAnswerLimit: parseInt(process.env.FREE_DAILY_LOCAL_ANSWER_LIMIT, 10) || 5,
    freeDailyStoryLimit: parseInt(process.env.FREE_DAILY_STORY_LIMIT, 10) || 3,
    proDailyAiLimit: parseInt(process.env.PRO_DAILY_AI_LIMIT, 10) || 30,
    providerLimits: {
        groq: {
            rpm: parseInt(process.env.GROQ_RPM_LIMIT, 10) || 10,
            tpm: parseInt(process.env.GROQ_TPM_LIMIT, 10) || 8000,
            rpd: parseInt(process.env.GROQ_RPD_LIMIT, 10) || 100,
            tpd: parseInt(process.env.GROQ_TPD_LIMIT, 10) || 200000
        },
        deepseek: {
            rpm: parseInt(process.env.DEEPSEEK_RPM_LIMIT, 10) || 30,
            tpm: parseInt(process.env.DEEPSEEK_TPM_LIMIT, 10) || 60000,
            rpd: parseInt(process.env.DEEPSEEK_RPD_LIMIT, 10) || (parseInt(process.env.DEEPSEEK_DAILY_LIMIT, 10) || 200),
            tpd: parseInt(process.env.DEEPSEEK_TPD_LIMIT, 10) || 400000
        },
        gemini: {
            rpm: parseInt(process.env.GEMINI_RPM_LIMIT, 10) || 10,
            tpm: parseInt(process.env.GEMINI_TPM_LIMIT, 10) || 100000,
            rpd: parseInt(process.env.GEMINI_RPD_LIMIT, 10) || (parseInt(process.env.GEMINI_DAILY_LIMIT, 10) || 200),
            tpd: parseInt(process.env.GEMINI_TPD_LIMIT, 10) || 500000
        }
    },
    providerDailyLimits: {
        deepseek: parseInt(process.env.DEEPSEEK_DAILY_LIMIT, 10) || (parseInt(process.env.AI_DAILY_LIMIT, 10) || 200),
        gemini: parseInt(process.env.GEMINI_DAILY_LIMIT, 10) || (parseInt(process.env.AI_DAILY_LIMIT, 10) || 200),
        groq: parseInt(process.env.GROQ_RPD_LIMIT, 10) || parseInt(process.env.GROQ_DAILY_LIMIT, 10) || 100
    },
    providerCapacityStorePath: process.env.PROVIDER_CAPACITY_STORE_PATH || path.join(__dirname, 'data', 'provider_capacity.json'),
    quotaStoreMode: (process.env.QUOTA_STORE || 'auto').trim().toLowerCase(),
    quotaStorePath: process.env.QUOTA_STORE_PATH || path.join(__dirname, 'data', 'quota_state.json'),
    aiCacheTtlMs: parseInt(process.env.AI_CACHE_TTL_MS, 10) || 3600000, // 1 hour

    // AdMob Rewarded Server-Side Verification (SSV)
    admobSsvEnabled: process.env.ADMOB_SSV_ENABLED === 'true',
    admobRewardedUnitId: (process.env.ADMOB_REWARDED_UNIT_ID || 'ca-app-pub-7053398139042366/3035696483').trim(),
    admobAllowTestSsv: process.env.NODE_ENV !== 'production' && process.env.ADMOB_ALLOW_TEST_SSV === 'true',
    admobSsvVerifierKeysUrl: process.env.ADMOB_SSV_VERIFIER_KEYS_URL || 'https://gstatic.com/admob/reward/verifier-keys.json',
    admobSsvRewardTtlMs: parseInt(process.env.ADMOB_SSV_REWARD_TTL_MS, 10) || 15 * 60 * 1000,
    admobSsvMaxTimestampSkewMs: parseInt(process.env.ADMOB_SSV_MAX_SKEW_MS, 10) || 24 * 60 * 60 * 1000,

    // Security & Firebase Integration
    requireAppCheck: process.env.REQUIRE_APP_CHECK === 'true',
    requireAuth: process.env.REQUIRE_AUTH === 'true',
    firebaseProjectId: process.env.FIREBASE_PROJECT_ID || '',
    googlePlayPackageName: CANONICAL_GOOGLE_PLAY_PACKAGE,
    // Google Play Reviewer Pro Entitlement (strictly verified Firebase UIDs; empty by default)
    reviewerProUids: (process.env.REVIEWER_PRO_UIDS || '')
        .split(',')
        .map(s => s.trim())
        .filter(Boolean),
    allowedOrigins: (process.env.ALLOWED_ORIGINS || '')
        .split(',')
        .map(s => s.trim())
        .filter(Boolean)
};

/**
 * Validate configuration schema
 */
function validateConfig() {
    const errors = [];

    if (config.deepseekKeys.length === 0 && config.geminiKeys.length === 0 && config.groqKeys.length === 0) {
        errors.push('No AI provider keys configured. Add DEEPSEEK_API_KEY or GEMINI_API_KEY in backend/.env');
    }

    if (isNaN(config.port) || config.port <= 0 || config.port > 65535) {
        errors.push(`PORT must be a valid port number between 1 and 65535 (received: ${process.env.PORT})`);
    }

    return {
        isValid: errors.length === 0,
        errors,
        config: {
            port: config.port,
            nodeEnv: config.nodeEnv,
            primaryProvider: config.primaryProvider,
            fallbackProvider: config.fallbackProvider,
            deepseekModel: config.deepseekModel,
            geminiModel: config.geminiModel,
            groqModel: config.groqModel,
            deepseekKeyCount: config.deepseekKeys.length,
            geminiKeyCount: config.geminiKeys.length,
            groqKeyCount: config.groqKeys.length,
            isDeepseekConfigured: config.deepseekKeys.length > 0,
            isGeminiConfigured: config.geminiKeys.length > 0,
            isGroqConfigured: config.groqKeys.length > 0,
            aiMaxConcurrentRequests: config.aiMaxConcurrentRequests,
            aiRpmLimit: config.aiRpmLimit,
            requireAppCheck: config.requireAppCheck,
            requireAuth: config.requireAuth
        }
    };
}

/**
 * Safe diagnostic status (NEVER exposes API keys or key values)
 */
function getDiagnostics() {
    return {
        deepseekConfigured: config.deepseekKeys.length > 0,
        deepseekKeyCount: config.deepseekKeys.length,
        deepseekModel: config.deepseekModel,
        geminiConfigured: config.geminiKeys.length > 0,
        geminiKeyCount: config.geminiKeys.length,
        geminiModel: config.geminiModel,
        primaryProvider: config.primaryProvider,
        fallbackProvider: config.fallbackProvider,
        groqConfigured: config.groqKeys.length > 0,
        groqKeyCount: config.groqKeys.length,
        groqModel: config.groqModel,
        aqConfigured: config.aqKeys.length > 0,
        aqKeyCount: config.aqKeys.length,
        port: config.port,
        nodeEnv: config.nodeEnv,
        aiMaxConcurrentRequests: config.aiMaxConcurrentRequests,
        aiRpmLimit: config.aiRpmLimit,
        freeDailyAiLimit: config.freeDailyAiLimit,
        proDailyAiLimit: config.proDailyAiLimit,
        providerDailyLimit: config.aiDailyLimit,
        admobSsvEnabled: config.admobSsvEnabled,
        quotaStoreMode: config.quotaStoreMode,
        requireAppCheck: config.requireAppCheck,
        requireAuth: config.requireAuth,
        mixedAudienceMode: config.mixedAudienceMode,
        adultPolicyMode: config.adultPolicyMode,
        liveAiEnabled: config.liveAiEnabled,
        allowGemini: config.allowGemini,
        allowGroq: config.allowGroq,
        allowDeepseek: config.allowDeepseek,
        reviewerProConfigured: config.reviewerProUids.length > 0,
        googlePlayPackageName: config.googlePlayPackageName
    };
}

module.exports = {
    config,
    validateConfig,
    getDiagnostics
};

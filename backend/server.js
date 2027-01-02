/**
 * BibleVault AI Production Backend Server
 * 
 * Endpoints:
 * - GET  /health           Application health check ({"status": "ok", "service": "biblevault-backend"})
 * - GET  /ready            Readiness health check (infrastructure status without secret leakage)
 * - GET  /health/ai        AI Readiness health check
 * - GET  /api/metrics      Sanitized metrics & monitoring endpoint
 * - POST /api/v1/chat      Android Client Chat Endpoint (AiChatResponseDto contract)
 * - POST /api/ai/bible     Direct Bible AI Endpoint
 * 
 * Reliability & Scalability:
 * - Concurrency control & bounded AI request queue
 * - Idempotency & duplicate request deduplication (clientMessageId / idempotencyKey)
 * - AI Response Cache for deterministic scripture questions
 * - Circuit Breaker around upstream AI providers
 * - Exponential backoff with jitter on transient retries
 * - Firebase Authentication & Firebase App Check (Play Integrity) verification
 * - Rate limiting (global & per-user)
 * - Graceful shutdown on SIGTERM / SIGINT
 * - Zero secret leakage (keys strictly backend-only)
 */

const fs = require('fs');
const path = require('path');
require('dotenv').config({ path: path.join(__dirname, '.env') });
const express = require('express');
const cors = require('cors');
const helmet = require('helmet');
const { v4: uuidv4 } = require('uuid');

const { getFirestore } = require('firebase-admin/firestore');
const { config, validateConfig, getDiagnostics } = require('./config');
const { AIProviderRouter } = require('./services/aiRouter');
const { BibleSearchService } = require('./services/bibleSearch');
const { BibleAgent } = require('./services/bibleAgent');
const { AIQueue } = require('./services/aiQueue');
const { AICache } = require('./services/aiCache');
const { aiMetrics } = require('./services/aiMetrics');
const { AdMobSsvService } = require('./services/admobSsvService');
const { DailyQuotaService, QuotaError } = require('./services/dailyQuotaService');
const { StoryEntitlementService, StoryQuotaError } = require('./services/storyEntitlementService');
const { LocalAnswerEntitlementService } = require('./services/localAnswerEntitlementService');
const { AiReportService } = require('./services/aiReportService');
const { AgePolicyService, buildDefaultPolicy } = require('./services/agePolicyService');
const { AgeVerificationProviderService } = require('./services/ageVerificationProviderService');
const { ProviderRateScheduler, estimateTokens } = require('./services/providerRateScheduler');
const { isVerifiedReviewerUser, isReviewerAccessConfigured } = require('./services/reviewerEntitlementService');
const { authenticateFirebaseToken, requireVerifiedFirebaseUser, isVerifiedAuthenticatedUser, verifyAppCheck, isFirebaseInitialized, getFirebaseApp, deleteFirebaseUser } = require('./middleware/auth');
const { generalLimiter, aiLimiter, rewardIntentLimiter, reportLimiter } = require('./middleware/rateLimiters');

const app = express();
const PORT = config.port;

// Trust reverse proxy (for correct IP detection behind load balancers like ALB, Nginx, Cloudflare)
app.set('trust proxy', 1);

// Production CORS Configuration
const allowedOriginsList = [
    'https://biblevault.app',
    'https://www.biblevault.app',
    'https://staging.biblevault.app',
    ...config.allowedOrigins
];

const corsOptions = {
    origin: (origin, callback) => {
        // Native mobile apps (Android OkHttp/Retrofit) send no Origin header
        if (!origin) return callback(null, true);

        // Development mode: allow localhost / 127.0.0.1
        if (config.nodeEnv !== 'production') {
            if (/^https?:\/\/localhost(:\d+)?$/.test(origin) || /^https?:\/\/127\.0\.0\.1(:\d+)?$/.test(origin)) {
                return callback(null, true);
            }
        }

        // Match explicit allowed origins or .biblevault.app or onrender.com
        if (
            allowedOriginsList.includes(origin) ||
            /^https:\/\/[a-zA-Z0-9-]+\.biblevault\.app$/.test(origin) ||
            /^https:\/\/[a-zA-Z0-9-]+\.onrender\.com$/.test(origin)
        ) {
            return callback(null, true);
        }

        return callback(new Error(`Origin ${origin} not allowed by CORS`));
    },
    methods: ['GET', 'POST', 'OPTIONS'],
    allowedHeaders: [
        'Content-Type',
        'Authorization',
        'x-request-id',
        'x-client-request-id',
        'idempotency-key',
        'x-firebase-appcheck',
        'x-pro-purchase-token',
        'x-pro-product-id'
    ],
    credentials: true,
    maxAge: 86400
};

app.use(helmet());

// Android App Links for the signed direct-install APK. Add the Play app signing
// certificate only after checking the actual fingerprint in Play Console.
app.get('/.well-known/assetlinks.json', (_req, res) => {
    res.set('Cache-Control', 'public, max-age=300').json([
        {
            "relation": [
                "delegate_permission/common.handle_all_urls"
            ],
            "target": {
                "namespace": "android_app",
                "package_name": "com.biblevault.app",
                "sha256_cert_fingerprints": [
                    "3F:53:E7:0B:2F:9B:D3:58:E0:70:9C:F0:37:D4:60:2D:C3:49:4E:0E:B9:A2:3E:0F:70:39:44:6D:0D:9B:97:E9"
                ]
            }
        }
    ]);
});

// The Android app alone handles the token fragment. Never reflect a URL or
// process a token here. Remove the fragment if the browser kept the redirect.
app.get('/agekey/callback', (_req, res) => {
    const nonce = require('node:crypto').randomBytes(18).toString('base64');
    res.set({
        'Cache-Control': 'no-store',
        'Referrer-Policy': 'no-referrer',
        'Content-Security-Policy': `default-src 'none'; script-src 'nonce-${nonce}'; base-uri 'none'; frame-ancestors 'none'`
    }).type('html').send(`<!doctype html><html lang="en"><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>BibleNovaAI age verification</title>
        <script nonce="${nonce}">history.replaceState(null,'','/agekey/callback')</script>
        <h1>Return to BibleNovaAI</h1>
        <p>Verification did not open in the app. Enable Open supported links for BibleNovaAI in Android settings, then retry in the app.</p></html>`);
});
app.use(cors(corsOptions));
app.options('*', cors(corsOptions));
app.use(express.json({ limit: '10mb' }));
app.use(express.urlencoded({ extended: true, limit: '10mb' }));

// Safe Request Tracing Middleware
app.use((req, res, next) => {
    req.requestId = req.headers['x-request-id'] || req.headers['x-client-request-id'] || `BV-${new Date().toISOString().slice(0, 10).replace(/-/g, '')}-${uuidv4().slice(0, 6)}`;
    const startedAt = Date.now();

    res.on('finish', () => {
        const durationMs = Date.now() - startedAt;
        if (process.env.SILENT_LOGS !== 'true') {
            // Never log secrets or auth headers
            console.log(`[Trace] requestId=${req.requestId} method=${req.method} path=${req.path} status=${res.statusCode} durationMs=${durationMs}`);
        }
    });

    next();
});

// Services Initialization
const aiRouter = new AIProviderRouter();
const bibleSearchService = new BibleSearchService();
const aiCache = new AICache({
    maxSize: 1000,
    ttlMs: config.aiCacheTtlMs || 3600000
});
const bibleAgent = new BibleAgent(aiRouter, bibleSearchService, { cache: aiCache });
const aiQueue = new AIQueue({
    maxConcurrent: config.aiMaxConcurrentRequests || 10,
    maxQueueSize: config.aiQueueMaxSize || 500,
    maxQueuedPerUser: config.aiMaxQueuedPerUser || 2,
    proStarvationLimit: config.aiProStarvationLimit || 3,
    queueTimeoutMs: config.aiQueueTimeoutMs || 30000
});

// AdMob SSV cryptographic verifier (fails closed when ADMOB_SSV_ENABLED !== 'true')
const admobSsvService = new AdMobSsvService({
    enabled: config.admobSsvEnabled,
    expectedAdUnitId: config.admobRewardedUnitId,
    allowTestAdUnit: config.admobAllowTestSsv,
    verifierKeysUrl: config.admobSsvVerifierKeysUrl,
    rewardTtlMs: config.admobSsvRewardTtlMs,
    maxTimestampSkewMs: config.admobSsvMaxTimestampSkewMs
});

const resolveQuotaStoreMode = () => {
    if (config.quotaStoreMode === 'memory') return 'memory';
    if (config.quotaStoreMode === 'file') return 'file';
    if (config.quotaStoreMode === 'firestore') {
        return isFirebaseInitialized() ? 'firestore' : 'unavailable';
    }
    if (config.quotaStoreMode === 'auto' && isFirebaseInitialized()) return 'firestore';
    return 'file';
};

const resolvedQuotaMode = resolveQuotaStoreMode();
let quotaFirestoreDb = null;
let firestoreConnected = false;
if (resolvedQuotaMode === 'firestore') {
    try {
        quotaFirestoreDb = getFirestore(getFirebaseApp());
    } catch (err) {
        console.error(`[DailyQuota] Firestore initialization failed: ${err.message}`);
        quotaFirestoreDb = null;
    }
}

// Fail closed when QUOTA_STORE=firestore was explicitly requested — NEVER silently fall back to local JSON
const effectiveQuotaMode = (() => {
    if (config.quotaStoreMode === 'firestore') {
        return quotaFirestoreDb ? 'firestore' : 'unavailable';
    }
    if (quotaFirestoreDb) return 'firestore';
    return resolvedQuotaMode === 'memory' ? 'memory' : 'file';
})();

const dailyQuotaService = new DailyQuotaService({
    freeDailyLimit: config.freeDailyAiLimit,
    proDailyLimit: config.proDailyAiLimit,
    providerDailyLimit: config.aiDailyLimit,
    providerDailyLimits: config.providerDailyLimits,
    rewardTtlMs: config.admobSsvRewardTtlMs,
    ssvService: admobSsvService,
    mode: effectiveQuotaMode,
    storePath: config.quotaStorePath,
    firestoreDb: quotaFirestoreDb
});

const aiReportService = new AiReportService({
    mode: quotaFirestoreDb ? 'firestore' : (process.env.NODE_ENV === 'test' ? 'memory' : 'unavailable'),
    firestoreDb: quotaFirestoreDb
});

const agePolicyService = new AgePolicyService({
    mode: quotaFirestoreDb ? 'firestore' : (process.env.NODE_ENV === 'test' ? 'memory' : 'unavailable'),
    adultPolicyMode: config.adultPolicyMode,
    firestoreDb: quotaFirestoreDb
});

const ageVerificationProviderService = new AgeVerificationProviderService({
    ageKeyAdapter: require('./services/ageKeyUse').createAgeKeyUse(agePolicyService),
    agePolicyService
});

const providerRateScheduler = new ProviderRateScheduler({
    mode: quotaFirestoreDb ? 'firestore' : (process.env.NODE_ENV === 'test' ? 'memory' : 'file'),
    firestoreDb: quotaFirestoreDb,
    storePath: config.providerCapacityStorePath,
    providerLimits: config.providerLimits,
    defaultReservationTtlMs: config.aiAdCapacityReserveMs || 120000
});
aiRouter.setScheduler(providerRateScheduler);

/**
 * Resolves authoritative server-side age eligibility strictly from verified Firebase UID.
 * Security: NEVER reads or trusts client-supplied ageBand in body, query, or headers.
 * Missing, unauthenticated, unverified, or unavailable records ALWAYS fail closed to UNKNOWN.
 */
const testEligibility = require('./services/closedAdultTest').closedAdultTest();
async function resolveServerAgeEligibility(req) {
    if (!isVerifiedAuthenticatedUser(req)) {
        return { ...buildDefaultPolicy(null), storeUnavailable: false };
    }
    if (process.env.CLOSED_ADULT_TEST === 'true' && req.user.firebase?.sign_in_provider === 'anonymous') {
        return { ...buildDefaultPolicy(null), storeUnavailable: false };
    }
    return testEligibility(req.user.uid, await agePolicyService.resolveEffectivePolicySafe(req.user.uid));
}

if (effectiveQuotaMode === 'unavailable') {
    console.error('[DailyQuota] ERROR: QUOTA_STORE=firestore is explicitly required, but Firebase/Firestore is unavailable. Quota requests will fail closed with 503 QUOTA_STORE_UNAVAILABLE.');
}

async function verifyFirestoreConnectivity() {
    if (!quotaFirestoreDb) {
        firestoreConnected = false;
        return { connected: false, reason: effectiveQuotaMode === 'unavailable' ? 'firestore_required_unavailable' : 'not_configured' };
    }
    try {
        const ref = quotaFirestoreDb.collection('biblenova_quota_state').doc('_health_check');
        const ts = new Date().toISOString();
        await ref.set({ lastCheckedAt: ts, service: 'biblevault-backend' }, { merge: true });
        const snap = await ref.get();
        firestoreConnected = Boolean(snap && snap.exists);
        console.log(`[Firestore] Connectivity verified (read/write ok=${firestoreConnected})`);
        return { connected: firestoreConnected, reason: firestoreConnected ? 'ok' : 'readback_missing' };
    } catch (err) {
        firestoreConnected = false;
        console.error(`[Firestore] Connectivity check failed: ${err.message}`);
        return { connected: false, reason: 'connectivity_error' };
    }
}

if (!admobSsvService.isConfigured()) {
    console.log('[AdMob SSV] Notice: ADMOB_SSV_ENABLED is not true. Free-tier AI requests will fail closed with 503 REWARD_VERIFICATION_UNAVAILABLE until SSV is configured.');
}
if (config.nodeEnv === 'production' && !quotaFirestoreDb) {
    console.warn('[DailyQuota] Warning: Firebase Firestore not active; quota uses local file persistence (ephemeral on Render redeploys). Configure FIREBASE_SERVICE_ACCOUNT_PATH for durable cross-instance persistence.');
}

async function resolveVerifiedEntitlement(proPurchaseToken, proProductId, verifiedUser = null) {
    // 1. Server-side Google Play Reviewer entitlement (strictly verified Firebase UID + email_verified)
    if (isVerifiedReviewerUser(verifiedUser)) {
        return {
            tier: 'PRO',
            isPro: true,
            entitlementSource: 'REVIEWER',
            isReviewerAccess: true
        };
    }

    // 2. Normal Google Play Billing server-side subscription verification
    if (
        proPurchaseToken &&
        typeof proPurchaseToken === 'string' &&
        proPurchaseToken.trim().length >= 10 &&
        proProductId &&
        VALID_SUBSCRIPTION_PRODUCTS[proProductId] &&
        googlePlayBillingService.isConfigured
    ) {
        try {
            const verification = await googlePlayBillingService.verifySubscriptionV2(
                googlePlayBillingService.expectedPackageName,
                proPurchaseToken.trim()
            );
            if (verification?.verified && verification?.isPro) {
                return {
                    tier: 'PRO',
                    isPro: true,
                    entitlementSource: 'GOOGLE_PLAY',
                    isReviewerAccess: false
                };
            }
        } catch (_) {
            // Fail closed: never grant Pro on verification failure
        }
    }

    return {
        tier: 'FREE',
        isPro: false,
        entitlementSource: 'NONE',
        isReviewerAccess: false
    };
}

async function resolveVerifiedSubscriptionTier(proPurchaseToken, proProductId, verifiedUser = null) {
    const entitlement = await resolveVerifiedEntitlement(proPurchaseToken, proProductId, verifiedUser);
    return entitlement.tier;
}

function attachEntitlementToQuota(quota, entitlement) {
    if (!quota) return quota;
    return {
        ...quota,
        entitlementSource: entitlement?.entitlementSource || 'NONE',
        isReviewerAccess: Boolean(entitlement?.isReviewerAccess)
    };
}

function mapProviderFailureResponse(result) {
    const code = result?.body?.errorCode || '';
    const status = result?.status || 500;
    if (status === 429 || code === 'AI_RATE_LIMIT' || code === 'QUOTA_EXCEEDED' || code === 'RESOURCE_EXHAUSTED') {
        return {
            status: 503,
            body: {
                ...result.body,
                success: false,
                errorCode: 'AI_PROVIDER_QUOTA_EXHAUSTED',
                message: 'BibleNova AI is temporarily at capacity. Your daily quota was not charged — please try again shortly.'
            }
        };
    }
    return result;
}

async function initializeServices() {
    const diag = aiRouter.getDiagnostics();
    console.log(`[Diagnostic] Primary: ${diag.primaryProvider} | Fallback: ${diag.fallbackProvider}`);
    console.log(`[Diagnostic] DeepSeek keys: ${diag.deepseekKeyCount} (configured: ${diag.deepseekConfigured})`);
    console.log(`[Diagnostic] Gemini keys: ${diag.geminiKeyCount} (configured: ${diag.geminiConfigured})`);
    console.log(`[Diagnostic] Groq keys: ${diag.groqKeyCount} (configured: ${diag.groqConfigured})`);

    const localAssetsPath = path.join(__dirname, 'assets');
    const fallbackAssetsPath = path.join(__dirname, '..', 'app', 'src', 'main', 'assets');
    const assetsPath = fs.existsSync(path.join(localAssetsPath, 'seed')) ? localAssetsPath : fallbackAssetsPath;
    await bibleSearchService.loadBibleData(assetsPath);
    if (quotaFirestoreDb) {
        await verifyFirestoreConnectivity();
    }

    console.log('[Server] Core services initialized successfully');
}

// ── Health & Readiness Endpoints (MUST NOT call Gemini) ──────────────────────────

// GET /health & GET /api/health — Lightweight liveness probes
app.get(['/health', '/api/health'], (req, res) => {
    res.json({
        status: 'ok',
        service: 'BibleVault API'
    });
});

// GET /ready — Readiness probe verifying subsystems without exposing secrets
app.get('/ready', (req, res) => {
    const diag = aiRouter.getDiagnostics();
    const aiReady = diag.deepseekConfigured || diag.geminiConfigured || diag.groqConfigured;
    const localOnlyMode = !config.liveAiEnabled || Boolean(
        config.allAiProvidersExplicitlyDisabled &&
        process.env.AI_ALLOW_GEMINI === 'false' &&
        process.env.AI_ALLOW_GROQ === 'false' &&
        process.env.AI_ALLOW_DEEPSEEK === 'false'
    );
    const liveAiEnabled = Boolean(config.liveAiEnabled) && !localOnlyMode && aiReady;
    const mode = localOnlyMode ? 'local_only' : 'ai_enabled';
    const quotaStoreReady = dailyQuotaService.mode !== 'unavailable';
    const firebaseRequired = config.nodeEnv === 'production' || config.quotaStoreMode === 'firestore';
    const firebaseReady = !firebaseRequired || (isFirebaseInitialized() && firestoreConnected);
    const isReady = quotaStoreReady && firebaseReady && (localOnlyMode || aiReady);

    res.status(isReady ? 200 : 503).json({
        status: isReady ? 'ready' : 'not_ready',
        mode,
        backend: true,
        service: 'BibleVault API',
        aiConfigured: localOnlyMode ? false : aiReady,
        liveAiEnabled,
        primaryProvider: diag.primaryProvider,
        fallbackProvider: diag.fallbackProvider,
        deepseekConfigured: diag.deepseekConfigured,
        geminiConfigured: diag.geminiConfigured,
        groqConfigured: diag.groqConfigured,
        database: bibleSearchService.loaded,
        cache: true,
        queue: !aiQueue.isShuttingDown,
        firebaseInitialized: isFirebaseInitialized(),
        firestoreConnected,
        ssvConfigured: admobSsvService.isConfigured(),
        reviewerProConfigured: isReviewerAccessConfigured(),
        mixedAudienceMode: config.mixedAudienceMode,
        adultPolicyMode: config.adultPolicyMode,
        closedAdultTestEnabled: process.env.CLOSED_ADULT_TEST === "true",
        ageKeyUseConfigured: ageVerificationProviderService.providers.get('agekey_oidc')?.isConfigured() === true,
        ageKeyUmpEnabled: process.env.AGEKEY_ENABLED === 'true' && process.env.AGEKEY_UMP_ENABLED === 'true',
        freeDailyAiLimit: config.freeDailyAiLimit,
        proDailyAiLimit: config.proDailyAiLimit,
        eligibleTeenProviders: aiRouter.getProviderOrder('AGE_13_15'),
        eligibleAdultProviders: aiRouter.getProviderOrder('ADULT_18_PLUS'),
        reportStoreMode: aiReportService.mode,
        agePolicyStoreMode: agePolicyService.mode,
        quotaStoreMode: dailyQuotaService.mode === 'unavailable' ? 'firestore_unavailable' : dailyQuotaService.mode
    });
});

// GET /health/ai & GET /api/ai/health — Deep AI readiness check
async function handleAiHealth(req, res) {
    if (!config.liveAiEnabled) {
        return res.status(200).json({
            status: 'disabled',
            mode: 'local_only',
            liveAiEnabled: false,
            backend: 'ok',
            service: 'BibleVault API',
            providersReachable: false,
            deepseekReachable: false,
            geminiReachable: false
        });
    }
    const diag = aiRouter.getDiagnostics();
    const deepseekConfigured = diag.deepseekConfigured;
    const geminiConfigured = diag.geminiConfigured;
    const groqConfigured = diag.groqConfigured;

    let providersReachable = false;
    let deepseekReachable = false;
    let geminiReachable = false;

    if (deepseekConfigured) {
        const test = await aiRouter.testDeepSeekDirect();
        if (test.success) {
            deepseekReachable = true;
            providersReachable = true;
        }
    }

    if (geminiConfigured) {
        const test = await aiRouter.testGeminiDirect();
        if (test.success) {
            geminiReachable = true;
            providersReachable = true;
        }
    }

    if (!providersReachable && groqConfigured) {
        const groqTest = await aiRouter.testGroqDirect();
        if (groqTest.success) {
            providersReachable = true;
        }
    }

    const isHealthy = providersReachable;

    res.status(isHealthy ? 200 : 503).json({
        status: isHealthy ? 'ok' : 'degraded',
        backend: 'ok',
        service: 'BibleVault API',
        primaryProvider: diag.primaryProvider,
        fallbackProvider: diag.fallbackProvider,
        deepseekConfigured,
        geminiConfigured,
        deepseekReachable,
        geminiReachable,
        providersReachable
    });
}

app.get('/health/ai', handleAiHealth);
app.get('/api/ai/health', handleAiHealth);

// Backward compatibility health check
app.get('/api/v1/health', (req, res) => {
    const diag = aiRouter.getDiagnostics();
    res.json({
        status: 'ok',
        backend: 'ok',
        geminiConfigured: diag.geminiConfigured,
        groqConfigured: diag.groqConfigured,
        bibleLoaded: bibleSearchService.loaded,
        timestamp: new Date().toISOString()
    });
});

// ── Metrics & Observability Endpoint ───────────────────────────────────────────
// GET /api/metrics — Sanitized backend performance statistics
app.get('/api/metrics', (req, res) => {
    const mem = process.memoryUsage();
    const snapshot = aiMetrics.getSnapshot({
        queueStats: aiQueue.getStats(),
        cacheStats: aiCache.getStats(),
        circuitBreakerStatus: {
            deepseek: aiRouter.deepseek.circuitBreaker.getStatus(),
            gemini: aiRouter.gemini.circuitBreaker.getStatus(),
            groq: aiRouter.groq.circuitBreaker.getStatus()
        },
        system: {
            rssMb: parseFloat((mem.rss / 1024 / 1024).toFixed(1)),
            heapUsedMb: parseFloat((mem.heapUsed / 1024 / 1024).toFixed(1)),
            heapTotalMb: parseFloat((mem.heapTotal / 1024 / 1024).toFixed(1)),
            uptimeSeconds: Math.floor(process.uptime())
        }
    });
    res.json(snapshot);
});

// ── Protected AI API Routes ───────────────────────────────────────────────────

// Apply General Rate Limiter to all /api/ routes
app.use('/api/', generalLimiter);

// ── Canonical Bible Reading & Search Endpoints ─────────────────────────────────
// GET /api/bible/read — Retrieve scripture passage with verses
app.get('/api/bible/read', (req, res) => {
    const { ref, book, chapter, verse, lang = 'en' } = req.query;
    if (ref) {
        const parsed = bibleSearchService.parseReference(ref);
        if (!parsed) {
            return res.status(400).json({ success: false, error: 'Invalid scripture reference' });
        }
        const verses = bibleSearchService.getVersesWithContext(parsed.bookId, parsed.chapter, parsed.verseStart, parsed.verseEnd, false, lang);
        return res.json({ success: true, reference: ref, bookId: parsed.bookId, chapter: parsed.chapter, verses, count: verses.length });
    }
    const bookId = (book || 'JHN').toUpperCase();
    const ch = parseInt(chapter, 10) || 1;
    const v = verse ? parseInt(verse, 10) : null;
    const verses = bibleSearchService.getVersesWithContext(bookId, ch, v, v, false, lang);
    return res.json({ success: true, bookId, chapter: ch, verse: v, verses, count: verses.length });
});

// GET /api/bible/search — Scripture keyword & text search
app.get('/api/bible/search', (req, res) => {
    const query = req.query.q || req.query.query || '';
    if (!query || query.trim().length === 0) {
        return res.status(400).json({ success: false, error: 'Search query is required' });
    }
    const lang = req.query.lang || bibleSearchService.detectLanguage(query);
    const limit = Math.min(parseInt(req.query.limit, 10) || 10, 50);
    const results = bibleSearchService.searchText(query, lang, limit);
    return res.json({
        success: true,
        query,
        language: lang,
        count: results.length,
        results
    });
});


// ── Daily AI Quota & AdMob SSV Reward Endpoints ──────────────────────────────

function classifyAgePolicyDenial(agePolicy) {
    if (agePolicy?.storeUnavailable) {
        return {
            statusCode: 503,
            errorCode: 'AGE_POLICY_STORE_UNAVAILABLE',
            reason: 'database_unavailable',
            message: 'Age verification database is temporarily unavailable. No ad or quota is required.'
        };
    }
    const status = String(agePolicy?.verificationStatus || 'unverified').toLowerCase();
    const declared = String(agePolicy?.declaredAgeBand || 'UNKNOWN').toUpperCase();
    if (status === 'pending_review') {
        return {
            statusCode: 403,
            errorCode: 'AGE_VERIFICATION_PENDING',
            reason: 'verification_pending',
            message: 'Your 18+ verification request is pending manual review. Local Scripture, Bible Q&A, and Stories remain available.'
        };
    }
    if (status === 'rejected') {
        return {
            statusCode: 403,
            errorCode: 'AGE_VERIFICATION_REJECTED',
            reason: 'verification_rejected',
            message: 'Your previous 18+ verification request was not approved. Submit a new request for review. Local Scripture, Bible Q&A, and Stories remain available.'
        };
    }
    if (status === 'revoked') {
        return {
            statusCode: 403,
            errorCode: 'AGE_VERIFICATION_REVOKED',
            reason: 'verification_revoked',
            message: 'Age verification was revoked for this account. Local Scripture, Bible Q&A, and Stories remain available.'
        };
    }
    if (declared === 'UNDER_13' || declared === 'AGE_13_15' || declared === 'AGE_16_17') {
        return {
            statusCode: 403,
            errorCode: 'AI_AGE_RESTRICTED',
            reason: 'under_18_restricted',
            message: 'Live AI is unavailable for under-18 accounts. Local Scripture, Bible Q&A, and Stories remain available.'
        };
    }
    return {
        statusCode: 403,
        errorCode: 'AI_AGE_RESTRICTED',
        reason: 'age_restricted',
        message: 'Ask AI is restricted to age-verified adult accounts (18+). Offline Bible reading remains fully available.'
    };
}

// POST & GET /api/v1/ai/quota — Server-enforced daily remaining answers & UTC reset time
async function handleGetQuota(req, res) {
    try {
        const proPurchaseToken = req.body?.proPurchaseToken || req.headers['x-pro-purchase-token'];
        const proProductId = req.body?.proProductId || req.headers['x-pro-product-id'];
        // Security: never trust client-provided isPro / tier / email / ageBand fields
        const agePolicy = await resolveServerAgeEligibility(req);
        const effectiveBand = agePolicy.effectiveEligibilityBand;
        const entitlement = await resolveVerifiedEntitlement(proPurchaseToken, proProductId, req.user);
        const quota = await dailyQuotaService.getQuotaStatus({ userId: req.userId, tier: entitlement.tier });
        const aiAgeAllowed = !agePolicy.storeUnavailable && (
            effectiveBand === 'ADULT_18_PLUS' ||
            agePolicy.aiAgeEligible === true
        );
        const aiProviderBand = aiAgeAllowed ? 'ADULT_18_PLUS' : effectiveBand;
        const hasProvider = Boolean(config.liveAiEnabled) && aiAgeAllowed && aiRouter.hasEligibleProvider(aiProviderBand);
        const freeAdEligible = entitlement.isPro || Boolean(agePolicy.adAgeEligible);
        const rewardReady = entitlement.isPro || admobSsvService.isConfigured();
        const aiEligible = Boolean(!agePolicy.storeUnavailable && hasProvider && freeAdEligible && rewardReady);
        const activeProvider = aiRouter.getProviderOrder(aiProviderBand)[0] || config.primaryProvider || 'gemini';
        const capStatus = config.liveAiEnabled
            ? await providerRateScheduler.getStatus(activeProvider).catch(() => null)
            : null;
        const capBlocked = Boolean(
            capStatus && (
                capStatus.cooldownRemainingMs > 0 ||
                capStatus.usage.dayRequests + capStatus.usage.reservedRequests >= capStatus.limits.rpd ||
                capStatus.usage.dayTokens + capStatus.usage.reservedTokens >= capStatus.limits.tpd
            )
        );
        const ageDenial = !aiAgeAllowed || agePolicy.storeUnavailable
            ? classifyAgePolicyDenial(agePolicy)
            : null;
        const ageEligibilityReason = ageDenial ? ageDenial.reason : 'ok';
        const aiAccessReason =
            agePolicy.storeUnavailable ? 'database_unavailable' :
                !config.liveAiEnabled ? 'live_ai_disabled' :
                    ageDenial ? ageDenial.reason :
                        !hasProvider ? 'provider_unavailable' :
                            (!entitlement.isPro && !agePolicy.adAgeEligible) ? 'ad_consent_required' :
                                !rewardReady ? 'ssv_unavailable' :
                                capBlocked ? 'capacity_exhausted' :
                                    entitlement.isPro ? 'pro_ad_free' : 'ok';
        const [localAnswersQuota, storiesQuota] = await Promise.all([
            localAnswerEntitlementService.getQuota({ userId: req.userId, isPro: entitlement.isPro }),
            storyEntitlementService.getQuota({ userId: req.userId, isPro: entitlement.isPro })
        ]);
        return res.json({
            success: true,
            quota: {
                ...attachEntitlementToQuota(quota, entitlement),
                liveAiEnabled: Boolean(config.liveAiEnabled),
                providerAvailable: Boolean(config.liveAiEnabled && quota.providerAvailable && aiEligible && !capBlocked),
                aiEligible,
                adAgeEligible: Boolean(agePolicy.adAgeEligible),
                aiAccessReason,
                ageEligibilityReason,
                agePolicyStoreUnavailable: Boolean(agePolicy.storeUnavailable),
                adultPolicyMode: agePolicy.adultPolicyMode || config.adultPolicyMode,
                aiEligibilityBasis: agePolicy.aiEligibilityBasis || 'none',
                declaredAgeBand: agePolicy.declaredAgeBand,
                effectiveEligibilityBand: effectiveBand,
                ageVerificationStatus: agePolicy.verificationStatus,
                verificationSource: agePolicy.verificationSource || 'NONE',
                isAgeVerified: agePolicy.isAgeVerified,
                analyticsAgeEligible: Boolean(agePolicy.analyticsAgeEligible),
                personalizationAllowed: Boolean(agePolicy.personalizationAllowed),
                localAnswers: localAnswersQuota,
                stories: storiesQuota
            }
        });
    } catch (err) {
        const statusCode = err.statusCode || 500;
        return res.status(statusCode).json({
            success: false,
            errorCode: err.errorCode || 'QUOTA_ERROR',
            message: err.message || 'Unable to load daily quota status.'
        });
    }
}

app.post(['/api/v1/ai/quota', '/api/ai/quota'], generalLimiter, verifyAppCheck, authenticateFirebaseToken, handleGetQuota);
app.get(['/api/v1/ai/quota', '/api/ai/quota'], generalLimiter, verifyAppCheck, authenticateFirebaseToken, handleGetQuota);

// ── Server-Side Age Policy Endpoints (strict verified Firebase UID required) ─
app.get('/api/v1/age-policy',
    generalLimiter,
    verifyAppCheck,
    requireVerifiedFirebaseUser,
    async (req, res) => {
        try {
            const policy = await agePolicyService.getPolicy(req.user.uid);
            return res.json({ success: true, agePolicy: testEligibility(req.user.uid, policy) });
        } catch (err) {
            return res.status(err.statusCode || 500).json({
                success: false,
                errorCode: err.errorCode || 'AGE_POLICY_ERROR',
                message: err.message || 'Unable to load age policy.'
            });
        }
    }
);

app.post('/api/v1/age-policy',
    generalLimiter,
    verifyAppCheck,
    requireVerifiedFirebaseUser,
    async (req, res) => {
        try {
            // Security: ONLY accept self-declared coarse band; ignore any client-supplied
            // uid, verifiedAgeBand, verificationStatus, verificationSource, or effectiveEligibilityBand.
            const declaredAgeBand = req.body?.declaredAgeBand;
            await agePolicyService.setDeclaredAgeBand({
                userId: req.user.uid,
                declaredAgeBand
            });
            const policy = await agePolicyService.getPolicy(req.user.uid);
            return res.json({ success: true, agePolicy: testEligibility(req.user.uid, policy) });
        } catch (err) {
            return res.status(err.statusCode || 500).json({
                success: false,
                errorCode: err.errorCode || 'AGE_POLICY_ERROR',
                message: err.message || 'Unable to update age policy.'
            });
        }
    }
);

app.get('/api/v1/age-policy/providers',
    generalLimiter,
    verifyAppCheck,
    requireVerifiedFirebaseUser,
    async (req, res) => {
        try {
            const policy = await agePolicyService.getPolicy(req.user.uid);
            return res.json({
                success: true,
                verificationStatus: policy.verificationStatus,
                isAgeVerified: policy.isAgeVerified,
                providers: ageVerificationProviderService.listProviders()
            });
        } catch (err) {
            return res.status(err.statusCode || 500).json({
                success: false,
                errorCode: err.errorCode || 'AGE_PROVIDER_ERROR',
                message: err.message || 'Unable to list age verification providers.'
            });
        }
    }
);

app.post('/api/v1/age-policy/challenge',
    reportLimiter, verifyAppCheck, requireVerifiedFirebaseUser,
    async (req, res) => {
        res.set('Cache-Control', 'no-store');
        try {
            const challenge = await ageVerificationProviderService.issueChallenge(req.user.uid);
            return res.json({ success: true, ...challenge });
        } catch (err) {
            return res.status(err.statusCode || 503).json({
                success: false, errorCode: err.errorCode || 'AGE_PROVIDER_UNAVAILABLE'
            });
        }
    }
);

app.post('/api/v1/age-policy/verify',
    reportLimiter,
    verifyAppCheck,
    requireVerifiedFirebaseUser,
    async (req, res) => {
        try {
            // Security: ignore any client-supplied ageBand, isVerified, email, or uid;
            // only accept provider id + verifiable assertion + single-use nonce.
            const { provider, assertion, idToken, nonce } = req.body || {};
            const outcome = await ageVerificationProviderService.verifyAndApply({
                userId: req.user.uid,
                providerId: provider,
                assertion: assertion || idToken,
                nonce,
                forceRevalidate: false // Revalidation is controlled by the server.
            });
            const statusCode = outcome.verificationState === 'unavailable'
                ? 503
                : outcome.verificationState === 'rejected'
                    ? 403
                    : 200;
            return res.status(statusCode).json({
                success: outcome.verificationState === 'verified',
                ...outcome
            });
        } catch (err) {
            return res.status(err.statusCode || 500).json({
                success: false,
                errorCode: err.errorCode || 'AGE_VERIFICATION_ERROR',
                message: err.message || 'Unable to verify age assertion.'
            });
        }
    }
);

app.post('/api/v1/age-policy/correction-request',
    reportLimiter,
    verifyAppCheck,
    requireVerifiedFirebaseUser,
    async (req, res) => {
        try {
            const { requestedAgeBand, reason } = req.body || {};
            const saved = await agePolicyService.submitCorrectionRequest({
                userId: req.user.uid,
                requestedAgeBand,
                reason
            });
            return res.status(200).json({
                success: true,
                requestId: saved.requestId,
                status: saved.status,
                message: 'Age correction request recorded for review. Current access limits remain active until verified.'
            });
        } catch (err) {
            return res.status(err.statusCode || 500).json({
                success: false,
                errorCode: err.errorCode || 'AGE_CORRECTION_ERROR',
                message: err.message || 'Unable to submit age correction request.'
            });
        }
    }
);

// GET /api/v1/ads/ssv-status — Sanitized SSV readiness diagnostic (no secrets)
app.get('/api/v1/ads/ssv-status', (req, res) => {
    res.json({
        success: true,
        ...admobSsvService.getStatusSummary()
    });
});

// POST /api/v1/ads/reward-intent — Issue single-use server nonce bound to (userId, clientMessageId, messageHash)
app.post('/api/v1/ads/reward-intent',
    rewardIntentLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        if (!config.liveAiEnabled) {
            const agePolicy = await resolveServerAgeEligibility(req);
            return res.status(503).json({
                success: false,
                errorCode: 'LIVE_AI_DISABLED',
                liveAiEnabled: false,
                ageVerificationStatus: agePolicy.verificationStatus,
                isAgeVerified: agePolicy.isAgeVerified,
                agePolicyStoreUnavailable: Boolean(agePolicy.storeUnavailable),
                message: 'Live AI explanations are temporarily unavailable in this release. No ad or quota is required.'
            });
        }
        try {
            const { proPurchaseToken, proProductId } = req.body || {};
            const tier = await resolveVerifiedEntitlement(proPurchaseToken, proProductId, req.user);
            if (tier.isPro || proPurchaseToken || proProductId) {
                return res.status(409).json({
                    success: false,
                    errorCode: 'REFRESH_ENTITLEMENT',
                    message: 'Please refresh your subscription entitlement before requesting an ad reward.'
                });
            }
            const { clientMessageId, message } = req.body || {};
            const agePolicy = await resolveServerAgeEligibility(req);
            const aiAgeAllowed = !agePolicy.storeUnavailable && (
                agePolicy.effectiveEligibilityBand === 'ADULT_18_PLUS' ||
                agePolicy.aiAgeEligible === true
            );
            const ageBand = aiAgeAllowed ? 'ADULT_18_PLUS' : agePolicy.effectiveEligibilityBand;
            if (!aiAgeAllowed) {
                const denial = classifyAgePolicyDenial(agePolicy);
                return res.status(denial.statusCode).json({
                    success: false,
                    errorCode: denial.errorCode,
                    ageEligibilityReason: denial.reason,
                    ageVerificationStatus: agePolicy.verificationStatus,
                    message: denial.message
                });
            }
            // Prevent impossible rewarded-ad loops when AI is verified but ad eligibility is OFF
            if (!agePolicy.adAgeEligible) {
                return res.status(403).json({
                    success: false,
                    errorCode: 'AD_ELIGIBILITY_REQUIRED',
                    message: 'Free ad-supported AI answers require advertising eligibility on this account. Upgrade to Pro for ad-free Ask AI, or continue reading the offline Bible for free.'
                });
            }
            if (!admobSsvService.isConfigured()) {
                return res.status(503).json({
                    success: false,
                    errorCode: 'SSV_UNAVAILABLE',
                    message: 'Ad reward verification is currently unavailable.'
                });
            }
            // Never require rewarded ads when no eligible AI provider is configured for this audience
            if (!aiRouter.hasEligibleProvider(ageBand)) {
                return res.status(503).json({
                    success: false,
                    errorCode: 'AI_NO_ELIGIBLE_PROVIDER',
                    message: 'BibleNova AI is currently unavailable for your account age group. No ad is required.'
                });
            }
            // Reserve expiring provider capacity BEFORE issuing a reward nonce so users
            // are NEVER shown a wasted rewarded ad when AI capacity is exhausted!
            const eligibleProviders = aiRouter.getProviderOrder(ageBand);
            const primaryEligible = eligibleProviders[0];
            const estTokens = estimateTokens(message);
            const capResId = `adcap_${req.userId}_${String(clientMessageId || Date.now()).slice(0, 40)}`;
            const capReservation = await providerRateScheduler.reserveCapacity({
                provider: primaryEligible,
                reservationId: capResId,
                estimatedTokens: estTokens,
                ttlMs: config.aiAdCapacityReserveMs || 120000,
                purpose: 'reward_intent'
            });
            if (!capReservation.admitted) {
                const retryAfterSec = Math.max(1, Math.ceil((capReservation.retryAfterMs || 5000) / 1000));
                res.set('Retry-After', String(retryAfterSec));
                return res.status(503).json({
                    success: false,
                    errorCode: 'AI_PROVIDER_QUOTA_EXHAUSTED',
                    message: 'BibleNova AI is temporarily at capacity. Please wait a moment before watching an ad.',
                    retryAfterSeconds: retryAfterSec
                });
            }

            let intent;
            try {
                intent = await dailyQuotaService.createRewardIntent({
                    userId: req.userId,
                    clientMessageId,
                    message
                });
            } catch (intentErr) {
                await providerRateScheduler.releaseReservation({
                    provider: primaryEligible,
                    reservationId: capResId
                }).catch(() => {});
                throw intentErr;
            }
            return res.json({
                success: true,
                ...intent
            });
        } catch (err) {
            const statusCode = err.statusCode || 500;
            return res.status(statusCode).json({
                success: false,
                errorCode: err.errorCode || 'REWARD_INTENT_ERROR',
                message: err.message || 'Unable to prepare ad reward verification.',
                quota: err.quota || undefined
            });
        }
    }
);

// Separate Bible Stories quota, permanent rewarded unlocks & SSV ledger (zero AI capacity used)
const storyEntitlementService = new StoryEntitlementService({
    freeDailyLimit: config.freeDailyStoryLimit,
    rewardTtlMs: config.admobSsvRewardTtlMs,
    mode: effectiveQuotaMode === 'firestore' ? 'firestore' : (effectiveQuotaMode === 'memory' ? 'memory' : 'file'),
    firestoreDb: quotaFirestoreDb
});

// Separate Prepared Bible Answers quota, permanent rewarded unlocks & SSV ledger (zero AI capacity used)
const localAnswerEntitlementService = new LocalAnswerEntitlementService({
    freeDailyLimit: config.freeDailyLocalAnswerLimit,
    rewardTtlMs: config.admobSsvRewardTtlMs,
    mode: effectiveQuotaMode === 'firestore' ? 'firestore' : (effectiveQuotaMode === 'memory' ? 'memory' : 'file'),
    firestoreDb: quotaFirestoreDb
});

// GET /api/v1/ads/admob-ssv — Official Google AdMob Server-Side Verification callback
app.get('/api/v1/ads/admob-ssv', async (req, res) => {
    try {
        const verification = await admobSsvService.verifyCallback({
            originalUrl: req.originalUrl,
            query: req.query
        });

        if (!verification.valid) {
            const statusCode = verification.statusCode || 403;
            const d = verification.diagnostics || {};
            if (process.env.SILENT_LOGS !== 'true') {
                // Sanitized diagnostic log: NEVER logs signature, user_id, custom_data, or transaction_id
                console.warn(
                    `[AdMob SSV] requestId=${req.requestId} outcome=rejected status=${statusCode} reason=${verification.errorCode || 'SSV_INVALID'} ` +
                    `probe=${Boolean(d.probe)} hasUserId=${Boolean(d.hasUserId)} hasCustomData=${Boolean(d.hasCustomData)} ` +
                    `hasAdUnit=${Boolean(d.hasAdUnit)} adUnitMatched=${Boolean(d.adUnitMatched)} pctEncoded=${Boolean(d.hasPctEncodedPrefix)} ` +
                    `sigLen=${d.sigLen || 0} keyId=${d.keyId || 'none'}`
                );
            }
            return res.status(statusCode).json({
                success: false,
                errorCode: verification.errorCode || 'SSV_INVALID',
                message: verification.message || 'SSV verification failed.'
            });
        }

        // AdMob Console "Verify URL" signed probe: return 200 OK without granting or storing any reward
        if (verification.isVerificationProbe) {
            const d = verification.diagnostics || {};
            if (process.env.SILENT_LOGS !== 'true') {
                console.log(
                    `[AdMob SSV] requestId=${req.requestId} outcome=probe_verified status=200 grantRecorded=false ` +
                    `mode=${d.verificationMode || 'unknown'} keyId=${d.keyId || 'none'}`
                );
            }
            return res.status(200).json({
                success: true,
                verified: true,
                grantRecorded: false,
                status: 'callback_verified'
            });
        }

        const rewardPurpose = verification.reward?.purpose || 'ai_answer';
        const recorded = rewardPurpose === 'story_unlock'
            ? await storyEntitlementService.recordVerifiedSsvReward(verification.reward)
            : (rewardPurpose === 'local_answer'
                ? await localAnswerEntitlementService.recordVerifiedSsvReward(verification.reward)
                : await dailyQuotaService.recordVerifiedSsvReward(verification.reward));
        if (!recorded.accepted) {
            if (process.env.SILENT_LOGS !== 'true') {
                console.warn(
                    `[AdMob SSV] requestId=${req.requestId} outcome=reward_rejected purpose=${rewardPurpose} status=${recorded.statusCode || 409} ` +
                    `reason=${recorded.errorCode || 'REWARD_REJECTED'}`
                );
            }
            return res.status(recorded.statusCode || 409).json({
                success: false,
                errorCode: recorded.errorCode || 'REWARD_REJECTED',
                message: recorded.message || 'Reward callback rejected.'
            });
        }

        if (process.env.SILENT_LOGS !== 'true') {
            const d = verification.diagnostics || {};
            console.log(
                `[AdMob SSV] requestId=${req.requestId} outcome=reward_verified purpose=${rewardPurpose} status=200 grantRecorded=true ` +
                `mode=${d.verificationMode || 'unknown'} keyId=${d.keyId || 'none'}`
            );
        }

        return res.status(200).json({
            success: true,
            status: 'verified'
        });
    } catch (err) {
        console.error(`[AdMob SSV Error] [${req.requestId}]: ${err.message}`);
        return res.status(500).json({
            success: false,
            errorCode: 'SSV_INTERNAL_ERROR',
            message: 'Internal error processing SSV callback.'
        });
    }
});

// GET /api/v1/ads/reward-status — Poll verification status for caller's own reward nonce
app.get('/api/v1/ads/reward-status',
    rewardIntentLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            const nonce = req.query?.nonce || req.query?.rewardNonce;
            const status = await dailyQuotaService.getRewardStatus({
                userId: req.userId,
                nonce
            });
            return res.json({
                success: true,
                ...status
            });
        } catch (err) {
            const statusCode = err.statusCode || 500;
            return res.status(statusCode).json({
                success: false,
                errorCode: err.errorCode || 'REWARD_STATUS_ERROR',
                message: err.message || 'Unable to check reward verification status.'
            });
        }
    }
);

// ── Direct Bible AI Endpoint ───────────────────────────────────────────────────
// POST /api/ai/bible
app.post('/api/ai/bible',
    aiLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        if (!config.liveAiEnabled) {
            const agePolicy = await resolveServerAgeEligibility(req);
            return res.status(503).json({
                success: false,
                errorCode: 'LIVE_AI_DISABLED',
                liveAiEnabled: false,
                ageVerificationStatus: agePolicy.verificationStatus,
                isAgeVerified: agePolicy.isAgeVerified,
                agePolicyStoreUnavailable: Boolean(agePolicy.storeUnavailable),
                message: 'Live AI explanations are temporarily unavailable in this release. Prepared Bible answers and Scripture reading remain available.'
            });
        }
        const { message, language, clientRequestId, rewardNonce, proPurchaseToken, proProductId } = req.body || {};
        const agePolicy = await resolveServerAgeEligibility(req);
        const aiAgeAllowed = !agePolicy.storeUnavailable && (
            agePolicy.effectiveEligibilityBand === 'ADULT_18_PLUS' ||
            agePolicy.aiAgeEligible === true
        );
        const ageBand = aiAgeAllowed ? 'ADULT_18_PLUS' : agePolicy.effectiveEligibilityBand;
        if (!aiAgeAllowed) {
            const denial = classifyAgePolicyDenial(agePolicy);
            return res.status(denial.statusCode).json({
                success: false,
                errorCode: denial.errorCode,
                ageEligibilityReason: denial.reason,
                ageVerificationStatus: agePolicy.verificationStatus,
                message: denial.message
            });
        }
        if (!aiRouter.hasEligibleProvider(ageBand)) {
            return res.status(503).json({
                success: false,
                errorCode: 'AI_NO_ELIGIBLE_PROVIDER',
                message: 'BibleNova AI is currently unavailable for your account age group. Your daily quota was not charged.'
            });
        }
        const rawIdempotencyKey = clientRequestId || req.headers['idempotency-key'] || `${message}`;
        const idempotencyKey = `${req.userId}:${rawIdempotencyKey}`;
        const entitlement = await resolveVerifiedEntitlement(proPurchaseToken, proProductId, req.user);
        const tier = entitlement.tier;
        const isPriority = entitlement.isPro;
        if (!entitlement.isPro && !agePolicy.adAgeEligible) {
            return res.status(403).json({
                success: false,
                errorCode: 'AD_ELIGIBILITY_REQUIRED',
                message: 'Free ad-supported AI answers require advertising eligibility on this account. Upgrade to Pro for ad-free Ask AI.'
            });
        }

        let reservation = null;
        try {
            reservation = await dailyQuotaService.reserveQuota({
                userId: req.userId,
                tier,
                requestId: req.requestId,
                idempotencyKey,
                clientMessageId: clientRequestId,
                message,
                rewardNonce
            });

            if (reservation.alreadyCompleted) {
                const cached = aiQueue.completed.get(idempotencyKey);
                if (cached && cached.result?.status === 200) {
                    return res.json({
                        success: true,
                        answer: cached.result.body.reply,
                        references: cached.result.body.references,
                        provider: cached.result.body.provider,
                        cacheHit: true,
                        latencyMs: cached.result.body.latencyMs,
                        quota: reservation.quota
                    });
                }
                return res.status(409).json({
                    success: false,
                    errorCode: 'DUPLICATE_REQUEST_COMPLETED',
                    message: 'This question was already answered.',
                    quota: reservation.quota
                });
            }

            const primaryForRelease = aiRouter.getProviderOrder(ageBand)[0];
            if (primaryForRelease && clientRequestId) {
                await providerRateScheduler.releaseReservation({
                    provider: primaryForRelease,
                    reservationId: `adcap_${req.userId}_${String(clientRequestId).slice(0, 40)}`
                }).catch(() => {});
            }
            const singleFlightKey = bibleAgent.buildSingleFlightKey({
                message,
                language,
                ageBand
            });
            const result = await aiQueue.enqueue({
                idempotencyKey,
                singleFlightKey,
                userId: req.userId,
                requestId: req.requestId,
                priority: isPriority,
                task: async () => {
                    return bibleAgent.processRequest({
                        requestId: req.requestId,
                        userId: req.userId,
                        endpoint: '/api/ai/bible',
                        message,
                        language,
                        ageBand
                    });
                }
            });

            if (result.status !== 200 || !result.body?.reply) {
                await dailyQuotaService.releaseQuota({
                    userId: req.userId,
                    reservationId: reservation.reservationId,
                    tier
                });
                const safeResult = mapProviderFailureResponse(result);
                return res.status(safeResult.status).json(safeResult.body);
            }

            const updatedQuota = await dailyQuotaService.commitQuota({
                userId: req.userId,
                reservationId: reservation.reservationId,
                providerName: result.body.provider,
                tier
            });

            return res.json({
                success: true,
                answer: result.body.reply,
                references: result.body.references,
                provider: result.body.provider,
                cacheHit: result.body.cacheHit || false,
                latencyMs: result.body.latencyMs,
                quota: updatedQuota
            });
        } catch (e) {
            if (reservation && reservation.reservationId) {
                await dailyQuotaService.releaseQuota({
                    userId: req.userId,
                    reservationId: reservation.reservationId,
                    tier
                }).catch(() => {});
            }
            const statusCode = e.statusCode || 500;
            const errorCode = e.errorCode || 'INTERNAL_SERVER_ERROR';
            const safeMessage = (e instanceof QuotaError || statusCode === 429 || statusCode === 504 || errorCode === 'AI_PROVIDER_QUOTA_EXHAUSTED')
                ? e.message
                : 'An unexpected internal error occurred. Please try again.';

            console.error(`[Error] [${req.requestId}] POST /api/ai/bible: ${e.message}`);
            res.status(statusCode).json({
                success: false,
                errorCode,
                message: safeMessage,
                quota: e.quota || undefined
            });
        }
    }
);

// ── Main Chat Endpoint (Android Contract: POST /api/v1/chat & POST /api/ai/chat) ──
app.post(['/api/v1/chat', '/api/ai/chat'],
    aiLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        if (!config.liveAiEnabled) {
            const agePolicy = await resolveServerAgeEligibility(req);
            return res.status(503).json({
                success: false,
                errorCode: 'LIVE_AI_DISABLED',
                liveAiEnabled: false,
                ageVerificationStatus: agePolicy.verificationStatus,
                isAgeVerified: agePolicy.isAgeVerified,
                agePolicyStoreUnavailable: Boolean(agePolicy.storeUnavailable),
                message: 'Live AI explanations are temporarily unavailable in this release. Prepared Bible answers and Scripture reading remain available.'
            });
        }
        const { conversationId, message, bibleContext, history, clientMessageId, language, proPurchaseToken, proProductId, rewardNonce } = req.body || {};
        const agePolicy = await resolveServerAgeEligibility(req);
        const aiAgeAllowed = !agePolicy.storeUnavailable && (
            agePolicy.effectiveEligibilityBand === 'ADULT_18_PLUS' ||
            agePolicy.aiAgeEligible === true
        );
        const ageBand = aiAgeAllowed ? 'ADULT_18_PLUS' : agePolicy.effectiveEligibilityBand;
        if (!aiAgeAllowed) {
            const denial = classifyAgePolicyDenial(agePolicy);
            return res.status(denial.statusCode).json({
                success: false,
                errorCode: denial.errorCode,
                ageEligibilityReason: denial.reason,
                ageVerificationStatus: agePolicy.verificationStatus,
                message: denial.message
            });
        }
        if (!aiRouter.hasEligibleProvider(ageBand)) {
            return res.status(503).json({
                success: false,
                errorCode: 'AI_NO_ELIGIBLE_PROVIDER',
                message: 'BibleNova AI is currently unavailable for your account age group. Your daily quota was not charged.'
            });
        }
        const rawIdempotencyKey = clientMessageId || req.headers['idempotency-key'] || req.headers['x-client-request-id'] || `${conversationId}:${message}`;
        const idempotencyKey = `${req.userId}:${rawIdempotencyKey}`;

        // Security: tier is strictly derived from verified reviewer UID or verified Google Play purchase token (never client Pro flags)
        const entitlement = await resolveVerifiedEntitlement(proPurchaseToken, proProductId, req.user);
        const tier = entitlement.tier;
        const isPriority = entitlement.isPro;
        if (!entitlement.isPro && !agePolicy.adAgeEligible) {
            return res.status(403).json({
                success: false,
                errorCode: 'AD_ELIGIBILITY_REQUIRED',
                message: 'Free ad-supported AI answers require advertising eligibility on this account. Upgrade to Pro for ad-free Ask AI.'
            });
        }

        let reservation = null;
        try {
            reservation = await dailyQuotaService.reserveQuota({
                userId: req.userId,
                tier,
                requestId: req.requestId,
                idempotencyKey,
                clientMessageId,
                message,
                rewardNonce
            });

            if (reservation.alreadyCompleted) {
                const cached = aiQueue.completed.get(idempotencyKey);
                if (cached && cached.result?.status === 200) {
                    return res.json({
                        id: cached.result.body.id,
                        reply: cached.result.body.reply,
                        message: cached.result.body.reply,
                        references: cached.result.body.references,
                        provider: cached.result.body.provider,
                        success: true,
                        requestId: req.requestId,
                        priorityProcessed: isPriority,
                        cacheHit: true,
                        quota: attachEntitlementToQuota(reservation.quota, entitlement)
                    });
                }
                return res.status(409).json({
                    success: false,
                    errorCode: 'DUPLICATE_REQUEST_COMPLETED',
                    message: 'This question was already answered.',
                    quota: attachEntitlementToQuota(reservation.quota, entitlement)
                });
            }

            const primaryForRelease = aiRouter.getProviderOrder(ageBand)[0];
            if (primaryForRelease && clientMessageId) {
                await providerRateScheduler.releaseReservation({
                    provider: primaryForRelease,
                    reservationId: `adcap_${req.userId}_${String(clientMessageId).slice(0, 40)}`
                }).catch(() => {});
            }
            const singleFlightKey = bibleAgent.buildSingleFlightKey({
                message,
                bibleContext,
                history,
                language: language || (bibleContext && bibleContext.language),
                ageBand
            });
            const result = await aiQueue.enqueue({
                idempotencyKey,
                singleFlightKey,
                userId: req.userId,
                requestId: req.requestId,
                priority: isPriority,
                task: async () => {
                    return bibleAgent.processRequest({
                        requestId: req.requestId,
                        userId: req.userId,
                        endpoint: req.path,
                        conversationId,
                        message,
                        bibleContext,
                        history,
                        language: language || (bibleContext && bibleContext.language),
                        ageBand
                    });
                }
            });

            if (result.status !== 200 || !result.body?.reply) {
                await dailyQuotaService.releaseQuota({
                    userId: req.userId,
                    reservationId: reservation.reservationId,
                    tier
                });
                const safeResult = mapProviderFailureResponse(result);
                return res.status(safeResult.status).json(safeResult.body);
            }

            const updatedQuota = await dailyQuotaService.commitQuota({
                userId: req.userId,
                reservationId: reservation.reservationId,
                providerName: result.body.provider,
                tier
            });

            const responsePayload = {
                id: result.body.id,
                reply: result.body.reply,
                message: result.body.reply,
                references: result.body.references,
                provider: result.body.provider,
                success: true,
                requestId: req.requestId,
                priorityProcessed: isPriority,
                cacheHit: result.body.cacheHit || false,
                quota: attachEntitlementToQuota(updatedQuota, entitlement)
            };

            return res.json(responsePayload);
        } catch (e) {
            if (reservation && reservation.reservationId) {
                await dailyQuotaService.releaseQuota({
                    userId: req.userId,
                    reservationId: reservation.reservationId,
                    tier
                }).catch(() => {});
            }
            const statusCode = e.statusCode || 500;
            const errorCode = e.errorCode || 'INTERNAL_SERVER_ERROR';
            const safeMessage = (e instanceof QuotaError || statusCode === 429 || statusCode === 504 || errorCode === 'AI_PROVIDER_QUOTA_EXHAUSTED')
                ? e.message
                : 'Something went wrong on the backend. Please try again.';

            console.error(`[Error] [${req.requestId}] POST ${req.path}: ${e.message}`);
            res.status(statusCode).json({
                success: false,
                errorCode,
                error: safeMessage,
                message: safeMessage,
                quota: e.quota ? attachEntitlementToQuota(e.quota, entitlement) : undefined
            });
        }
    }
);

// ── Unified API Subsystem Routes (Auth, Profile, Vault, Messages, Stories, Posts, Uploads) ──
app.all(['/api/auth', '/api/auth/*'], authenticateFirebaseToken, (req, res) => {
    res.json({
        success: true,
        authenticated: !req.user?.isAnonymous,
        userId: req.userId,
        timestamp: new Date().toISOString()
    });
});

app.all(['/api/profile', '/api/profile/*'], authenticateFirebaseToken, (req, res) => {
    res.json({
        success: true,
        userId: req.userId,
        email: req.user?.email || null,
        displayName: req.user?.name || 'BibleNova AI Believer',
        preferences: {}
    });
});

app.all(['/api/vault', '/api/vault/*'], authenticateFirebaseToken, (req, res) => {
    res.json({
        success: true,
        vaultItems: [],
        timestamp: new Date().toISOString()
    });
});

app.all(['/api/messages', '/api/messages/*'], authenticateFirebaseToken, (req, res) => {
    res.json({
        success: true,
        messages: [],
        timestamp: new Date().toISOString()
    });
});

app.all(['/api/stories', '/api/stories/*', '/api/posts', '/api/posts/*'], authenticateFirebaseToken, (req, res) => {
    res.json({
        success: true,
        items: [],
        timestamp: new Date().toISOString()
    });
});

app.all(['/api/uploads', '/api/uploads/*'], authenticateFirebaseToken, (req, res) => {
    res.json({
        success: true,
        status: 'ready',
        timestamp: new Date().toISOString()
    });
});

// ── Static app-ads.txt (Google AdMob Verification) ──────────────────────────
app.get('/app-ads.txt', (req, res) => {
    res.type('text/plain');
    res.send('google.com, pub-7053398139042366, DIRECT, f08c47fec0942fa0\n');
});

// ── Server-Side Subscription Verification (Google Play Billing) ─────────────
const googlePlayBillingService = require('./services/googlePlayBillingService');

const VALID_SUBSCRIPTION_PRODUCTS = {
    // Current User-Specified Official Google Play Product IDs
    'biblenova_pro_monthly': { durationDays: 30, name: '1 Month', priceInr: 99 },
    'biblenova_pro_six_months': { durationDays: 180, name: '6 Months', priceInr: 199 },
    'biblenova_pro_yearly': { durationDays: 365, name: '12 Months', priceInr: 299 },
    // Backwards-compatible aliases
    'biblenova_pro_1m': { durationDays: 30, name: '1 Month', priceInr: 99 },
    'biblenova_pro_6m': { durationDays: 180, name: '6 Months', priceInr: 199 },
    'biblenova_pro_12m': { durationDays: 365, name: '12 Months', priceInr: 299 }
};

if (googlePlayBillingService.isConfigured) {
    console.log(`[Billing] Google Play AndroidPublisher Service Account credentials detected (package=${googlePlayBillingService.expectedPackageName}).`);
} else {
    console.log(`[Billing] Notice: GOOGLE_PLAY_SERVICE_ACCOUNT_KEY is not set (package=${googlePlayBillingService.expectedPackageName}). Subscription verification will return 503 BILLING_VERIFICATION_UNAVAILABLE without granting Pro.`);
}

app.post(['/api/v1/billing/verify', '/api/billing/verify'], generalLimiter, authenticateFirebaseToken, async (req, res) => {
    try {
        const { purchaseToken, productId, packageName } = req.body;
        const expectedPackage = googlePlayBillingService.expectedPackageName;

        if (!productId || !VALID_SUBSCRIPTION_PRODUCTS[productId]) {
            return res.status(400).json({
                success: false,
                verified: false,
                isPro: false,
                errorCode: 'INVALID_PRODUCT_ID',
                message: `Product ID '${productId}' is not a recognized subscription plan. Valid plans: biblenova_pro_monthly, biblenova_pro_six_months, biblenova_pro_yearly`
            });
        }

        if (!purchaseToken || typeof purchaseToken !== 'string' || purchaseToken.trim().length === 0) {
            return res.status(400).json({
                success: false,
                verified: false,
                isPro: false,
                errorCode: 'MISSING_PURCHASE_TOKEN',
                message: 'A valid Google Play purchase token is required for verification.'
            });
        }

        if (packageName && packageName !== expectedPackage) {
            return res.status(403).json({
                success: false,
                verified: false,
                isPro: false,
                errorCode: 'PACKAGE_MISMATCH',
                message: `Package name mismatch. Expected '${expectedPackage}', received '${packageName}'.`
            });
        }

        const plan = VALID_SUBSCRIPTION_PRODUCTS[productId];
        const now = Date.now();

        // If Google Play Service Account credentials exist, verify with AndroidPublisher v3 API
        if (googlePlayBillingService.isConfigured) {
            const googleVerification = await googlePlayBillingService.verifySubscriptionV2(expectedPackage, purchaseToken);
            if (googleVerification.verified) {
                return res.json({
                    success: true,
                    verified: true,
                    isPro: googleVerification.isPro,
                    productId: googleVerification.productId || productId,
                    planName: plan.name,
                    packageName: expectedPackage,
                    entitlement: googleVerification.isPro ? 'pro_access' : 'none',
                    expiryTimeMillis: googleVerification.expiryTimeMillis || (now + (plan.durationDays * 24 * 60 * 60 * 1000)),
                    purchaseState: 'PURCHASED',
                    acknowledgementState: googleVerification.acknowledgementState || 'ACKNOWLEDGED',
                    subscriptionState: googleVerification.subscriptionState,
                    autoRenewing: Boolean(googleVerification.autoRenewing),
                    isCanceled: Boolean(googleVerification.isCanceled),
                    isExpired: Boolean(googleVerification.isExpired),
                    isGracePeriod: Boolean(googleVerification.isGracePeriod),
                    isAccountHold: Boolean(googleVerification.isAccountHold),
                    infrastructureStatus: 'LIVE_PLAY_API',
                    serverVerificationTimestamp: new Date().toISOString()
                });
            } else {
                return res.json({
                    success: false,
                    verified: false,
                    isPro: false,
                    entitlement: 'none',
                    packageName: expectedPackage,
                    errorCode: googleVerification.errorCode || 'GOOGLE_PLAY_VERIFICATION_FAILED',
                    message: googleVerification.message || 'Google Play Developer API rejected the subscription token.',
                    infrastructureStatus: 'LIVE_PLAY_API',
                    serverVerificationTimestamp: new Date().toISOString()
                });
            }
        }

        // Fail closed when Google Play Service Account credentials are missing — never grant automatic Pro
        return res.status(503).json({
            success: false,
            verified: false,
            isPro: false,
            entitlement: 'none',
            packageName: expectedPackage,
            errorCode: 'BILLING_VERIFICATION_UNAVAILABLE',
            message: 'Subscription verification is currently unavailable because Google Play Developer API credentials are not configured on the server.',
            isGooglePlayServiceAccountConfigured: false,
            missingInfrastructure: 'GOOGLE_PLAY_SERVICE_ACCOUNT_KEY',
            infrastructureStatus: 'VERIFICATION_UNAVAILABLE',
            serverVerificationTimestamp: new Date().toISOString()
        });
    } catch (e) {
        console.error(`[Billing Error] Verification failed: ${e.message}`);
        return res.status(500).json({
            success: false,
            verified: false,
            isPro: false,
            errorCode: 'VERIFICATION_ERROR',
            message: 'Server-side subscription verification encountered an internal error.'
        });
    }
});

// ── Cloud Backup & Restore Endpoints (Honest Status — Local SAF Backup Used) ─
app.post(['/api/v1/backup/export', '/api/backup/export'], generalLimiter, authenticateFirebaseToken, (req, res) => {
    return res.status(501).json({
        success: false,
        errorCode: 'CLOUD_BACKUP_NOT_AVAILABLE',
        message: 'Server-side cloud backup is not enabled. Use local device Backup Export/Import in Settings.'
    });
});

app.post(['/api/v1/backup/restore', '/api/backup/restore'], generalLimiter, authenticateFirebaseToken, (req, res) => {
    return res.status(501).json({
        success: false,
        errorCode: 'CLOUD_BACKUP_NOT_AVAILABLE',
        message: 'Server-side cloud restore is not enabled. Use local device Backup Export/Import in Settings.'
    });
});

// ── Notes & Bookmarks Sync Endpoints ──────────────────────────────────────────
app.all(['/api/notes', '/api/notes/*'], authenticateFirebaseToken, (req, res) => {
    res.json({
        success: true,
        notes: [],
        timestamp: new Date().toISOString()
    });
});

app.all(['/api/bookmarks', '/api/bookmarks/*'], authenticateFirebaseToken, (req, res) => {
    res.json({
        success: true,
        bookmarks: [],
        timestamp: new Date().toISOString()
    });
});

// ── Closed Tester Feedback Collection System (Google Play Compliance) ──────
const feedbackStore = [];

app.post(['/api/v1/feedback', '/api/feedback'], generalLimiter, (req, res) => {
    try {
        const {
            deviceModel,
            androidVersion,
            appVersion,
            featureTested,
            stepsToReproduce,
            expectedResult,
            actualResult,
            severity,
            testerEmail
        } = req.body || {};

        const reportId = `tst-${Date.now().toString(36)}-${Math.random().toString(36).substring(2, 6)}`;
        const feedbackEntry = {
            reportId,
            timestamp: new Date().toISOString(),
            deviceModel: deviceModel || 'Unknown Device',
            androidVersion: androidVersion || 'Unknown Android Version',
            appVersion: appVersion || '1.0.2 (3)',
            featureTested: featureTested || 'General',
            stepsToReproduce: stepsToReproduce || '',
            expectedResult: expectedResult || '',
            actualResult: actualResult || '',
            severity: severity || 'Normal',
            testerEmail: testerEmail || 'anonymous-tester@closedtesting.internal'
        };

        feedbackStore.push(feedbackEntry);
        console.log(`[Feedback] Received tester report [${reportId}] on feature: ${feedbackEntry.featureTested} (Severity: ${feedbackEntry.severity})`);

        return res.json({
            success: true,
            reportId,
            message: 'Feedback received successfully. Thank you for contributing to closed testing!'
        });
    } catch (e) {
        console.error(`[Feedback Error] ${e.message}`);
        return res.status(500).json({
            success: false,
            message: 'Failed to record feedback.'
        });
    }
});

// ── AI Response Flagging / Reporting (Google Play Generative AI Policy) ────────
app.post(['/api/v1/report-ai', '/api/report-ai'],
    reportLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            if (!req.userId || req.user?.isDev || req.user?.isAnonymous) {
                return res.status(401).json({
                    success: false,
                    errorCode: 'AI_AUTH_ERROR',
                    message: 'Please sign in to submit an AI response report.'
                });
            }

            const {
                messageId,
                query,
                responseSnippet,
                reason,
                details
            } = req.body || {};

            const saved = await aiReportService.submitReport({
                userId: req.userId,
                messageId,
                reason,
                details,
                query,
                responseSnippet
            });

            // Privacy-safe log: never log private user prompts or AI response text
            if (process.env.SILENT_LOGS !== 'true') {
                console.log(`[AI Policy] requestId=${req.requestId} reportId=${saved.reportId} status=${saved.status}`);
            }

            return res.status(200).json({
                success: true,
                flagId: saved.reportId,
                status: saved.status,
                message: 'Report saved for moderation and theological review. Thank you.'
            });
        } catch (e) {
            const statusCode = e.statusCode || 500;
            const errorCode = e.errorCode || 'REPORT_SAVE_FAILED';
            console.warn(`[AI Report] requestId=${req.requestId} outcome=failed code=${errorCode} status=${statusCode}`);
            return res.status(statusCode).json({
                success: false,
                errorCode,
                message: e.message || 'Unable to submit report right now. Please try again.'
            });
        }
    }
);

// ── Bible Stories Quota, Entitlements & Rewarded SSV Endpoints ────────────────
// Zero external AI API usage; completely separate from AI quota & AI reward intents.
async function resolveStoryCallerTier(req) {
    if (!req.userId || req.user?.isDev || req.user?.isAnonymous) {
        return { authenticated: false, isPro: false };
    }
    if (isVerifiedReviewerUser(req.user)) {
        return { authenticated: true, isPro: true };
    }
    const purchaseToken = req.body?.purchaseToken || req.query?.purchaseToken || null;
    if (purchaseToken && googlePlayBillingService.isConfigured()) {
        try {
            const expectedPackage = config.googlePlayPackageName || 'com.biblevault.app';
            const sub = await googlePlayBillingService.verifySubscriptionV2(expectedPackage, purchaseToken);
            if (sub && sub.isProActive) return { authenticated: true, isPro: true };
        } catch (_) {}
    }
    return { authenticated: true, isPro: false };
}

app.get('/api/v1/stories/quota',
    generalLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            const tier = await resolveStoryCallerTier(req);
            if (!tier.authenticated) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const quota = await storyEntitlementService.getQuota({ userId: req.userId, isPro: tier.isPro });
            return res.json({ success: true, quota });
        } catch (err) {
            return res.status(err.statusCode || 500).json({ success: false, errorCode: err.errorCode || 'STORY_QUOTA_ERROR', message: err.message });
        }
    }
);

app.get('/api/v1/stories/entitlements',
    generalLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            const tier = await resolveStoryCallerTier(req);
            if (!tier.authenticated) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const data = await storyEntitlementService.getEntitlements({ userId: req.userId, isPro: tier.isPro });
            return res.json({ success: true, ...data });
        } catch (err) {
            return res.status(err.statusCode || 500).json({ success: false, errorCode: err.errorCode || 'STORY_ENTITLEMENT_ERROR', message: err.message });
        }
    }
);

app.post('/api/v1/stories/reward-intent',
    rewardIntentLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            const tier = await resolveStoryCallerTier(req);
            if (!tier.authenticated) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const ageDecision = await agePolicyService.resolveEffectivePolicySafe(req.userId);
            if (!tier.isPro && !ageDecision.adAgeEligible) {
                return res.status(403).json({
                    success: false,
                    errorCode: 'AD_ELIGIBILITY_REQUIRED',
                    message: 'Rewarded story unlocks require verified adult advertising eligibility.'
                });
            }
            if (!tier.isPro && !admobSsvService.isConfigured()) {
                return res.status(503).json({
                    success: false,
                    errorCode: 'REWARD_VERIFICATION_UNAVAILABLE',
                    message: 'Story reward verification is temporarily unavailable.'
                });
            }
            const result = await storyEntitlementService.createRewardIntent({
                userId: req.userId,
                storyId: req.body?.storyId,
                isPro: tier.isPro
            });
            return res.json({ success: true, ...result });
        } catch (err) {
            return res.status(err.statusCode || 500).json({
                success: false,
                errorCode: err.errorCode || 'STORY_REWARD_INTENT_ERROR',
                message: err.message,
                quota: err.quota || undefined
            });
        }
    }
);

app.post('/api/v1/stories/release-intent',
    rewardIntentLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            if (!req.userId || req.user?.isDev || req.user?.isAnonymous) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const result = await storyEntitlementService.releaseRewardIntent({
                userId: req.userId,
                nonce: req.body?.rewardNonce || req.body?.nonce
            });
            return res.json({ success: true, ...result });
        } catch (err) {
            return res.status(err.statusCode || 500).json({ success: false, errorCode: err.errorCode || 'STORY_RELEASE_ERROR', message: err.message });
        }
    }
);

app.get('/api/v1/stories/reward-status',
    rewardIntentLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            if (!req.userId || req.user?.isDev || req.user?.isAnonymous) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const status = await storyEntitlementService.getRewardStatus({
                userId: req.userId,
                nonce: req.query?.nonce || req.query?.rewardNonce
            });
            return res.json({ success: true, ...status });
        } catch (err) {
            return res.status(err.statusCode || 500).json({ success: false, errorCode: err.errorCode || 'STORY_STATUS_ERROR', message: err.message });
        }
    }
);

// ── Prepared Bible Answers Quota, Entitlements & Rewarded SSV Endpoints ───────
// Zero external AI API usage; strictly independent from Live AI (3/day) & Stories (3/day).
app.get('/api/v1/local-answers/quota',
    generalLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            const tier = await resolveStoryCallerTier(req);
            if (!tier.authenticated) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const quota = await localAnswerEntitlementService.getQuota({ userId: req.userId, isPro: tier.isPro });
            return res.json({ success: true, quota });
        } catch (err) {
            return res.status(err.statusCode || 500).json({ success: false, errorCode: err.errorCode || 'LOCAL_ANSWER_QUOTA_ERROR', message: err.message });
        }
    }
);

app.get('/api/v1/local-answers/entitlements',
    generalLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            const tier = await resolveStoryCallerTier(req);
            if (!tier.authenticated) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const data = await localAnswerEntitlementService.getEntitlements({ userId: req.userId, isPro: tier.isPro });
            return res.json({ success: true, ...data });
        } catch (err) {
            return res.status(err.statusCode || 500).json({ success: false, errorCode: err.errorCode || 'LOCAL_ANSWER_ENTITLEMENT_ERROR', message: err.message });
        }
    }
);

app.post('/api/v1/local-answers/reward-intent',
    rewardIntentLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            const tier = await resolveStoryCallerTier(req);
            if (!tier.authenticated) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const ageDecision = await agePolicyService.resolveEffectivePolicySafe(req.userId);
            if (!tier.isPro && !ageDecision.adAgeEligible) {
                return res.status(403).json({
                    success: false,
                    errorCode: 'AD_ELIGIBILITY_REQUIRED',
                    message: 'Rewarded Bible answer unlocks require verified adult advertising eligibility.'
                });
            }
            if (!tier.isPro && !admobSsvService.isConfigured()) {
                return res.status(503).json({
                    success: false,
                    errorCode: 'REWARD_VERIFICATION_UNAVAILABLE',
                    message: 'Reward verification is temporarily unavailable.'
                });
            }
            const result = await localAnswerEntitlementService.createRewardIntent({
                userId: req.userId,
                answerId: req.body?.answerId,
                isPro: tier.isPro
            });
            return res.json({ success: true, ...result });
        } catch (err) {
            return res.status(err.statusCode || 500).json({
                success: false,
                errorCode: err.errorCode || 'LOCAL_ANSWER_REWARD_INTENT_ERROR',
                message: err.message,
                quota: err.quota || undefined
            });
        }
    }
);

app.post('/api/v1/local-answers/release-intent',
    rewardIntentLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            if (!req.userId || req.user?.isDev || req.user?.isAnonymous) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const result = await localAnswerEntitlementService.releaseRewardIntent({
                userId: req.userId,
                nonce: req.body?.rewardNonce || req.body?.nonce
            });
            return res.json({ success: true, ...result });
        } catch (err) {
            return res.status(err.statusCode || 500).json({ success: false, errorCode: err.errorCode || 'LOCAL_ANSWER_RELEASE_ERROR', message: err.message });
        }
    }
);

app.get('/api/v1/local-answers/reward-status',
    rewardIntentLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            if (!req.userId || req.user?.isDev || req.user?.isAnonymous) {
                return res.status(401).json({ success: false, errorCode: 'AI_AUTH_ERROR', message: 'Authentication required.' });
            }
            const status = await localAnswerEntitlementService.getRewardStatus({
                userId: req.userId,
                nonce: req.query?.nonce || req.query?.rewardNonce
            });
            return res.json({ success: true, ...status });
        } catch (err) {
            return res.status(err.statusCode || 500).json({ success: false, errorCode: err.errorCode || 'LOCAL_ANSWER_STATUS_ERROR', message: err.message });
        }
    }
);

// ── Account / Data Deletion Endpoint (Google Play Compliance) ─────────────────
// POST /api/v1/user/delete
app.post('/api/v1/user/delete',
    generalLimiter,
    authenticateFirebaseToken,
    async (req, res) => {
        let dataDeletion = null;
        try {
            const userId = req.userId;
            if (!userId || req.user?.isDev || req.user?.isAnonymous) {
                return res.status(401).json({
                    success: false,
                    errorCode: 'AI_AUTH_ERROR',
                    message: 'Authentication is required to delete an account.'
                });
            }
            console.log(`[Account] Deletion requested for user: ${userId}`);
            dataDeletion = await dailyQuotaService.deleteUserData(userId);
            const localAnswerDeletion = await localAnswerEntitlementService.deleteUserData(userId);
            const storyDeletion = await storyEntitlementService.deleteUserData(userId);
            const ageDeletion = await agePolicyService.deleteUserData(userId);
            let firebaseAuthDeleted = false;
            if (isFirebaseInitialized()) {
                firebaseAuthDeleted = await deleteFirebaseUser(userId);
            }
            return res.json({
                success: true,
                message: 'User account and all associated server data successfully deleted.',
                deleted: {
                    firebaseAuthDeleted,
                    userQuotaDeleted: dataDeletion.deletedUserQuota,
                    rewardIntentsDeleted: dataDeletion.deletedRewardCount,
                    transactionsDeleted: dataDeletion.deletedTransactionCount,
                    antiReplayHashesRetained: dataDeletion.antiReplayHashesRetained,
                    storyEntitlementsDeleted: storyDeletion.deletedUser,
                    storyRewardsDeleted: storyDeletion.deletedRewards,
                    storyAntiReplayHashesRetained: storyDeletion.antiReplayHashesRetained,
                    localAnswersDeleted: localAnswerDeletion.deletedUserDoc,
                    localAnswerRewardsDeleted: localAnswerDeletion.deletedRewards,
                    localAnswerAntiReplayHashesRetained: localAnswerDeletion.preservedTxHashes,
                    agePolicyDeleted: ageDeletion.deletedAgePolicy,
                    ageCorrectionRequestsDeleted: ageDeletion.deletedCorrectionRequests
                }
            });
        } catch (e) {
            const isPartial = Boolean(dataDeletion);
            console.error(`[Error] [${req.requestId}] Account deletion ${isPartial ? 'partial failure' : 'failed'}: ${e.message}`);
            return res.status(500).json({
                success: false,
                errorCode: isPartial ? 'DELETION_PARTIAL_FAILURE' : 'DELETION_FAILED',
                retrySafe: true,
                deleted: isPartial ? {
                    firebaseAuthDeleted: false,
                    userQuotaDeleted: dataDeletion.deletedUserQuota,
                    rewardIntentsDeleted: dataDeletion.deletedRewardCount,
                    transactionsDeleted: dataDeletion.deletedTransactionCount,
                    antiReplayHashesRetained: dataDeletion.antiReplayHashesRetained
                } : undefined,
                message: isPartial
                    ? 'Server data was deleted, but account deletion could not finish. Please retry safely.'
                    : 'Failed to process account deletion request. Please try again.'
            });
        }
    }
);

// 404 Handler
app.use((req, res) => {
    res.status(404).json({
        success: false,
        errorCode: 'NOT_FOUND',
        message: `Endpoint ${req.method} ${req.path} not found.`
    });
});

// Global Error Handler
app.use((err, req, res, next) => {
    console.error(`[Server] Error on ${req.method} ${req.path}:`, err.message);
    const statusCode = err.status || err.statusCode || 500;
    const errorCode = (err.type === 'entity.too.large' || statusCode === 413) 
        ? 'PAYLOAD_TOO_LARGE' 
        : 'INTERNAL_SERVER_ERROR';
    res.status(statusCode).json({
        success: false,
        errorCode,
        message: err.message || 'Internal server error.'
    });
});

// Process-Level Crash Protection
process.on('unhandledRejection', (reason) => {
    console.error('[Process] Unhandled Rejection:', reason);
});

process.on('uncaughtException', (err) => {
    console.error('[Process] Uncaught Exception:', err);
});

// ── Server Lifecycle & Graceful Shutdown ───────────────────────────────────────
let server = null;
let keepAliveInterval = null;

/**
 * Keep-alive self-ping for Render.com free-tier deployments.
 * Render free tier spins down services after ~15 min of inactivity.
 * Pinging /health every 14 min keeps the process alive without cost.
 * Only active in production (NODE_ENV=production) with a configured public URL.
 */
function startKeepAlive(port) {
    if (config.nodeEnv !== 'production') return;

    // Render sets RENDER_EXTERNAL_URL; fall back to the service name
    const selfUrl = process.env.RENDER_EXTERNAL_URL
        ? `${process.env.RENDER_EXTERNAL_URL}/health`
        : `http://localhost:${port}/health`;

    const INTERVAL_MS = 14 * 60 * 1000; // 14 minutes

    keepAliveInterval = setInterval(async () => {
        try {
            const r = await fetch(selfUrl);
            console.log(`[KeepAlive] Self-ping ${selfUrl} → ${r.status}`);
        } catch (e) {
            console.warn(`[KeepAlive] Self-ping failed: ${e.message}`);
        }
    }, INTERVAL_MS);

    console.log(`[KeepAlive] Self-ping active every 14min → ${selfUrl}`);
}

async function startServer() {
    await initializeServices();
    server = app.listen(PORT, config.host, () => {
        console.log(`[Server] BibleVault backend running on http://${config.host}:${PORT} (env: ${config.nodeEnv})`);
        console.log(`[Server] Concurrency limit: ${config.aiMaxConcurrentRequests}, RPM limit: ${config.aiRpmLimit}`);
        console.log(`[Server] Health: GET http://localhost:${PORT}/health`);
        console.log(`[Server] Readiness: GET http://localhost:${PORT}/ready`);
        console.log(`[Server] Metrics: GET http://localhost:${PORT}/api/metrics`);
        console.log(`[Server] Android Chat: POST http://localhost:${PORT}/api/v1/chat`);
        startKeepAlive(PORT);
    });

    // Graceful Shutdown Handlers
    const shutdown = async (signal) => {
        console.log(`[Server] Received ${signal}. Starting graceful shutdown...`);
        if (keepAliveInterval) clearInterval(keepAliveInterval);
        if (server) {
            server.close(() => {
                console.log('[Server] HTTP listener closed.');
            });
        }

        try {
            await aiQueue.shutdown(10000);
            console.log('[Server] AI Queue drained successfully.');
        } catch (e) {
            console.warn('[Server] AI Queue drain warning:', e.message);
        }

        console.log('[Server] Graceful shutdown complete.');
        process.exit(0);
    };

    process.on('SIGTERM', () => shutdown('SIGTERM'));
    process.on('SIGINT', () => shutdown('SIGINT'));
}

if (require.main === module) {
    startServer();
}

module.exports = {
    app,
    startServer,
    initializeServices,
    aiRouter,
    bibleSearchService,
    bibleAgent,
    aiQueue,
    aiCache,
    aiMetrics,
    admobSsvService,
    dailyQuotaService,
    agePolicyService,
    providerRateScheduler,
    verifyFirestoreConnectivity
};

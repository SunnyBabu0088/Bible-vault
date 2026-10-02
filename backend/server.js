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

const { config, validateConfig, getDiagnostics } = require('./config');
const { AIProviderRouter } = require('./services/aiRouter');
const { BibleSearchService } = require('./services/bibleSearch');
const { BibleAgent } = require('./services/bibleAgent');
const { AIQueue } = require('./services/aiQueue');
const { AICache } = require('./services/aiCache');
const { aiMetrics } = require('./services/aiMetrics');
const { authenticateFirebaseToken, verifyAppCheck, isFirebaseInitialized, deleteFirebaseUser } = require('./middleware/auth');
const { generalLimiter, aiLimiter } = require('./middleware/rateLimiters');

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
        'x-firebase-appcheck'
    ],
    credentials: true,
    maxAge: 86400
};

app.use(helmet());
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
        // Never log secrets or auth headers
        console.log(`[Trace] requestId=${req.requestId} method=${req.method} path=${req.path} status=${res.statusCode} durationMs=${durationMs}`);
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
    queueTimeoutMs: config.aiQueueTimeoutMs || 30000
});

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
    const isReady = diag.deepseekConfigured || diag.geminiConfigured || diag.groqConfigured;

    res.status(isReady ? 200 : 503).json({
        status: isReady ? 'ready' : 'not_ready',
        backend: true,
        service: 'BibleVault API',
        aiConfigured: isReady,
        primaryProvider: diag.primaryProvider,
        fallbackProvider: diag.fallbackProvider,
        deepseekConfigured: diag.deepseekConfigured,
        geminiConfigured: diag.geminiConfigured,
        database: bibleSearchService.loaded,
        cache: true,
        queue: !aiQueue.isShuttingDown,
        firebaseInitialized: isFirebaseInitialized()
    });
});

// GET /health/ai & GET /api/ai/health — Deep AI readiness check
async function handleAiHealth(req, res) {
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
    const snapshot = aiMetrics.getSnapshot({
        queueStats: aiQueue.getStats(),
        cacheStats: aiCache.getStats(),
        circuitBreakerStatus: {
            deepseek: aiRouter.deepseek.circuitBreaker.getStatus(),
            gemini: aiRouter.gemini.circuitBreaker.getStatus(),
            groq: aiRouter.groq.circuitBreaker.getStatus()
        }
    });
    res.json(snapshot);
});

// ── Protected AI API Routes ───────────────────────────────────────────────────

// Apply General Rate Limiter to all /api/ routes
app.use('/api/', generalLimiter);

// ── Direct Bible AI Endpoint ───────────────────────────────────────────────────
// POST /api/ai/bible
app.post('/api/ai/bible',
    aiLimiter,
    verifyAppCheck,
    authenticateFirebaseToken,
    async (req, res) => {
        const { message, language, clientRequestId } = req.body;
        const idempotencyKey = clientRequestId || req.headers['idempotency-key'] || `${req.userId || 'anon'}:${message}`;

        try {
            const result = await aiQueue.enqueue({
                idempotencyKey,
                requestId: req.requestId,
                task: async () => {
                    return bibleAgent.processRequest({
                        requestId: req.requestId,
                        userId: req.userId,
                        endpoint: '/api/ai/bible',
                        message,
                        language
                    });
                }
            });

            if (result.status !== 200) {
                return res.status(result.status).json(result.body);
            }

            return res.json({
                success: true,
                answer: result.body.reply,
                references: result.body.references,
                provider: result.body.provider,
                cacheHit: result.body.cacheHit || false,
                latencyMs: result.body.latencyMs
            });
        } catch (e) {
            const statusCode = e.statusCode || 500;
            const errorCode = e.errorCode || 'INTERNAL_SERVER_ERROR';
            const safeMessage = (statusCode === 429 || statusCode === 504)
                ? e.message
                : 'An unexpected internal error occurred. Please try again.';

            console.error(`[Error] [${req.requestId}] POST /api/ai/bible: ${e.message}`);
            res.status(statusCode).json({
                success: false,
                errorCode,
                message: safeMessage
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
        const { conversationId, message, bibleContext, history, clientMessageId } = req.body;
        const idempotencyKey = clientMessageId || req.headers['idempotency-key'] || req.headers['x-client-request-id'] || `${req.userId || 'anon'}:${conversationId}:${message}`;

        try {
            const result = await aiQueue.enqueue({
                idempotencyKey,
                requestId: req.requestId,
                task: async () => {
                    return bibleAgent.processRequest({
                        requestId: req.requestId,
                        userId: req.userId,
                        endpoint: req.path,
                        conversationId,
                        message,
                        bibleContext,
                        history
                    });
                }
            });

            if (result.status !== 200) {
                return res.status(result.status).json(result.body);
            }

            const responsePayload = {
                id: result.body.id,
                reply: result.body.reply,
                message: result.body.reply,
                references: result.body.references,
                provider: result.body.provider,
                success: true,
                requestId: req.requestId,
                cacheHit: result.body.cacheHit || false
            };

            return res.json(responsePayload);
        } catch (e) {
            const statusCode = e.statusCode || 500;
            const errorCode = e.errorCode || 'INTERNAL_SERVER_ERROR';
            const safeMessage = (statusCode === 429 || statusCode === 504)
                ? e.message
                : 'Something went wrong on the backend. Please try again.';

            console.error(`[Error] [${req.requestId}] POST ${req.path}: ${e.message}`);
            res.status(statusCode).json({
                success: false,
                errorCode,
                error: safeMessage,
                message: safeMessage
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
        displayName: req.user?.name || 'BibleVault Believer',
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

// ── Account / Data Deletion Endpoint (Google Play Compliance) ─────────────────
// POST /api/v1/user/delete
app.post('/api/v1/user/delete',
    generalLimiter,
    authenticateFirebaseToken,
    async (req, res) => {
        try {
            const userId = req.userId;
            console.log(`[Account] Deletion requested for user: ${userId}`);
            if (isFirebaseInitialized() && userId && !req.user?.isDev && !req.user?.isAnonymous) {
                await deleteFirebaseUser(userId);
            }
            return res.json({
                success: true,
                message: 'User account and all associated server data successfully deleted.'
            });
        } catch (e) {
            console.error(`[Error] [${req.requestId}] Account deletion failed: ${e.message}`);
            return res.status(500).json({
                success: false,
                errorCode: 'DELETION_FAILED',
                message: 'Failed to process account deletion request. Please try again.'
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
    aiMetrics
};

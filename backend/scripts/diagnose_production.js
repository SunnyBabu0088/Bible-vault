/**
 * BibleVault Production Diagnostics Script
 * 
 * Tests the full production path:
 *   Android → Render backend → AI Router → Gemini/Groq → Response
 * 
 * Usage:
 *   node scripts/diagnose_production.js
 * 
 * Checks:
 *   1. Backend environment (key pool counts)
 *   2. AI provider connectivity (Gemini, Groq, DeepSeek if configured)
 *   3. Full AI routing chain (primary → fallback)
 *   4. Production Render backend reachability
 */

'use strict';

require('dotenv').config({ path: require('path').join(__dirname, '..', '.env') });

const { AIProviderRouter } = require('../services/aiRouter');
const { config } = require('../config');

const RENDER_URL = process.env.RENDER_EXTERNAL_URL || 'https://biblevault-backend.onrender.com';

async function checkUrl(url, label) {
    try {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 10000);
        const r = await fetch(url, { signal: controller.signal });
        clearTimeout(timer);
        const body = await r.text();
        const isJson = body.trim().startsWith('{');
        const parsed = isJson ? JSON.parse(body) : null;
        return { ok: r.status < 400, status: r.status, body: parsed || body.slice(0, 120) };
    } catch (e) {
        return { ok: false, status: 0, body: e.message };
    }
}

async function main() {
    console.log('='.repeat(60));
    console.log('BIBLEVAULT PRODUCTION DIAGNOSTICS');
    console.log('='.repeat(60));
    console.log(`Timestamp: ${new Date().toISOString()}`);
    console.log(`Node.js: ${process.version}`);
    console.log(`Environment: ${config.nodeEnv}`);
    console.log('');

    // ── 1. Key Pool Status ──────────────────────────────────────────────────────
    console.log('── 1. AI Provider Key Pool ──────────────────────────────');
    const router = new AIProviderRouter();
    const diag = router.getDiagnostics();

    console.log(`  Primary provider : ${diag.primaryProvider}`);
    console.log(`  Fallback provider: ${diag.fallbackProvider}`);
    console.log(`  DeepSeek keys    : ${diag.deepseekKeyCount} (configured: ${diag.deepseekConfigured})`);
    console.log(`  Gemini keys      : ${diag.geminiKeyCount} (configured: ${diag.geminiConfigured})`);
    console.log(`  Groq keys        : ${diag.groqKeyCount} (configured: ${diag.groqConfigured})`);
    console.log('');

    if (!diag.geminiConfigured && !diag.groqConfigured && !diag.deepseekConfigured) {
        console.error('  CRITICAL: No AI provider keys configured! Set GEMINI_API_KEY in .env');
        process.exit(1);
    }

    // ── 2. Gemini Connectivity ────────────────────────────────────────────────
    if (diag.geminiConfigured) {
        console.log('── 2. Gemini Direct Connectivity ────────────────────────');
        const geminiResult = await router.testGeminiDirect();
        if (geminiResult.success) {
            console.log(`  ✅ PASS  (keyId: ${geminiResult.keyId}, model: ${geminiResult.model}, ${geminiResult.durationMs}ms)`);
            console.log(`  Reply  : "${geminiResult.reply}"`);
        } else {
            console.error(`  ❌ FAIL  (${geminiResult.errorCode}): ${geminiResult.errorMessage}`);
        }
        console.log('');
    }

    // ── 3. Groq Connectivity ──────────────────────────────────────────────────
    if (diag.groqConfigured) {
        console.log('── 3. Groq Direct Connectivity ──────────────────────────');
        const groqResult = await router.testGroqDirect();
        if (groqResult.success) {
            console.log(`  ✅ PASS  (keyId: ${groqResult.keyId}, model: ${groqResult.model}, ${groqResult.durationMs}ms)`);
            console.log(`  Reply  : "${groqResult.reply}"`);
        } else {
            console.error(`  ❌ FAIL  (${groqResult.errorCode}): ${groqResult.errorMessage}`);
        }
        console.log('');
    }

    // ── 4. DeepSeek Connectivity ────────────────────────────────────────────
    if (diag.deepseekConfigured) {
        console.log('── 4. DeepSeek Direct Connectivity ──────────────────────');
        const dsResult = await router.testDeepSeekDirect();
        if (dsResult.success) {
            console.log(`  ✅ PASS  (keyId: ${dsResult.keyId}, model: ${dsResult.model}, ${dsResult.durationMs}ms)`);
        } else {
            console.error(`  ❌ FAIL  (${dsResult.errorCode}): ${dsResult.errorMessage}`);
        }
        console.log('');
    }

    // ── 5. Full AI Routing Test ───────────────────────────────────────────────
    console.log('── 5. Full AI Routing Chain Test ────────────────────────');
    const routeResult = await router.routeChat({
        userMessage: 'What is John 3:16?',
        requestId: 'DIAG-ROUTE-TEST',
        timeoutMs: 30000
    });
    if (routeResult.success) {
        console.log(`  ✅ PASS  provider: ${routeResult.provider}, model: ${routeResult.model}, ${routeResult.durationMs}ms`);
        console.log(`  Reply  : "${routeResult.reply.slice(0, 120)}..."`);
    } else {
        console.error(`  ❌ FAIL  (${routeResult.errorCode}): ${routeResult.errorMessage}`);
    }
    console.log('');

    // ── 6. Production Render Endpoints ──────────────────────────────────────
    console.log('── 6. Production Render Backend Reachability ────────────');
    console.log(`  Render URL: ${RENDER_URL}`);

    const health    = await checkUrl(`${RENDER_URL}/health`, 'GET /health');
    const ready     = await checkUrl(`${RENDER_URL}/ready`, 'GET /ready');
    const apiHealth = await checkUrl(`${RENDER_URL}/api/health`, 'GET /api/health');

    console.log(`  GET /health    : ${health.ok ? '✅' : '❌'} HTTP ${health.status}  ${JSON.stringify(health.body)}`);
    console.log(`  GET /ready     : ${ready.ok ? '✅' : '❌'} HTTP ${ready.status}  ${JSON.stringify(ready.body)}`);
    console.log(`  GET /api/health: ${apiHealth.ok ? '✅' : '❌'} HTTP ${apiHealth.status}  ${JSON.stringify(apiHealth.body)}`);
    console.log('');

    if (!health.ok) {
        console.log('  ⚠️  Production Render backend is NOT reachable!');
        console.log('  Action: Push latest code to GitHub and trigger Render redeploy.');
        console.log('  Action: Set GEMINI_API_KEY_1..6 and GROQ_API_KEY_1..10 in Render Dashboard → Environment.');
    } else {
        console.log('  ✅ Production backend is live and reachable.');
    }

    console.log('');
    console.log('='.repeat(60));
    console.log('DIAGNOSIS COMPLETE');
    console.log('='.repeat(60));
}

main().catch(e => {
    console.error('[Diagnostics] Unexpected error:', e.message);
    process.exit(1);
});

/**
 * Isolated test for intentional local-only mode, Render env precedence (override: false),
 * misconfigured provider 503 rejection, AI-enabled mode, and unavailable quota store 503.
 * Zero real API calls or external spending.
 */

const assert = require('assert');
const { spawnSync } = require('child_process');
const path = require('path');

function runScenario(label, envOverrides, scriptBody) {
    const env = {
        ...process.env,
        NODE_ENV: 'test',
        SILENT_LOGS: 'true',
        QUOTA_STORE: 'memory',
        ADMOB_SSV_ENABLED: 'true',
        ADMOB_REWARDED_UNIT_ID: 'ca-app-pub-7053398139042366/3035696483',
        REQUIRE_AUTH: 'true',
        ...envOverrides
    };
    const serverPath = path.join(__dirname, 'server.js').replace(/\\/g, '/');
    const code = `
        const assert = require('assert');
        const http = require('http');
        const dotenv = require('${path.join(__dirname, 'node_modules', 'dotenv').replace(/\\/g, '/')}');
        ${envOverrides.__SKIP_DOTENV ? "dotenv.config = () => ({ parsed: {} });" : ""}
        function getJson(url) {
            return new Promise((resolve, reject) => {
                http.get(url, { agent: false }, (res) => {
                    let data = '';
                    res.on('data', (chunk) => { data += chunk; });
                    res.on('end', () => {
                        try {
                            resolve({ status: res.statusCode, json: () => Promise.resolve(JSON.parse(data)) });
                        } catch (e) {
                            resolve({ status: res.statusCode, json: () => Promise.reject(e) });
                        }
                    });
                }).on('error', reject);
            });
        }
        const mod = require('${serverPath}');
        const srv = mod.app.listen(0, '127.0.0.1', async () => {
            const port = srv.address().port;
            try {
                ${scriptBody}
            } catch (err) {
                console.error('SCENARIO_FAIL [${label}]:', err);
                process.exitCode = 1;
            } finally {
                if (typeof srv.closeAllConnections === 'function') srv.closeAllConnections();
                srv.close(() => {
                    setImmediate(() => process.exit(process.exitCode || 0));
                });
            }
        });
    `;
    const res = spawnSync(process.execPath, ['-e', code], { env, encoding: 'utf8' });
    if (res.status !== 0) {
        console.error(res.stdout);
        console.error(res.stderr);
        throw new Error(`Scenario "${label}" failed (exit ${res.status})`);
    }
    console.log(`PASS: ${label}`);
}

// 1. Render env precedence: host AI_ALLOW_*='false' MUST NOT be overridden by local backend/.env
runScenario(
    'dotenv_override_false_local_only_200',
    {
        PORT: '3291',
        AI_ALLOW_GEMINI: 'false',
        AI_ALLOW_GROQ: 'false',
        AI_ALLOW_DEEPSEEK: 'false',
        MIXED_AUDIENCE_MODE: 'true'
    },
    `
        const { config } = require('${path.join(__dirname, 'config.js').replace(/\\/g, '/')}');
        assert.strictEqual(config.port, 3291, 'Host PORT must not be overridden by .env');
        assert.strictEqual(config.allowGemini, false);
        assert.strictEqual(config.allowGroq, false);
        assert.strictEqual(config.allowDeepseek, false);
        assert.strictEqual(config.allAiProvidersExplicitlyDisabled, true);

        const r = await getJson('http://127.0.0.1:' + port + '/ready');
        const body = await r.json();
        assert.strictEqual(r.status, 200, 'Expected HTTP 200 in intentional local_only mode');
        assert.strictEqual(body.status, 'ready');
        assert.strictEqual(body.mode, 'local_only');
        assert.strictEqual(body.aiConfigured, false);
        assert.strictEqual(body.liveAiEnabled, false);
        assert.strictEqual(body.ssvConfigured, true);
        assert.deepStrictEqual(body.eligibleAdultProviders, []);

        // Independent subsystems keep functioning
        const ssv = await getJson('http://127.0.0.1:' + port + '/api/v1/ads/ssv-status');
        assert.strictEqual(ssv.status, 200);
        const age = await getJson('http://127.0.0.1:' + port + '/api/v1/age-policy');
        assert.strictEqual(age.status, 401);
        const st = await getJson('http://127.0.0.1:' + port + '/api/v1/stories/quota');
        assert.strictEqual(st.status, 401);
        const loc = await getJson('http://127.0.0.1:' + port + '/api/v1/local-answers/quota');
        assert.strictEqual(loc.status, 401);
    `
);

// 2. Misconfigured enabled provider (LIVE_AI_ENABLED=true, AI_ALLOW_GROQ=true, no keys) MUST return HTTP 503
runScenario(
    'misconfigured_enabled_provider_returns_503',
    {
        __SKIP_DOTENV: '1',
        LIVE_AI_ENABLED: 'true',
        AI_ALLOW_GEMINI: 'false',
        AI_ALLOW_GROQ: 'true',
        AI_ALLOW_DEEPSEEK: 'false',
        GROQ_API_KEY: '',
        GEMINI_API_KEY: '',
        DEEPSEEK_API_KEY: ''
    },
    `
        const r = await getJson('http://127.0.0.1:' + port + '/ready');
        const body = await r.json();
        assert.strictEqual(r.status, 503, 'Misconfigured enabled provider must return 503');
        assert.strictEqual(body.status, 'not_ready');
        assert.strictEqual(body.mode, 'ai_enabled');
        assert.strictEqual(body.aiConfigured, false);
        assert.strictEqual(body.liveAiEnabled, false);
    `
);

// 3. AI-enabled mode with LIVE_AI_ENABLED=true and dummy key MUST return HTTP 200 with liveAiEnabled=true
runScenario(
    'ai_enabled_with_key_returns_200',
    {
        __SKIP_DOTENV: '1',
        LIVE_AI_ENABLED: 'true',
        MIXED_AUDIENCE_MODE: 'true',
        AI_ALLOW_GEMINI: 'false',
        AI_ALLOW_GROQ: 'true',
        AI_ALLOW_DEEPSEEK: 'false',
        AI_PRIMARY_PROVIDER: 'groq',
        GROQ_API_KEY_1: 'dummy_isolated_test_key_001'
    },
    `
        const r = await getJson('http://127.0.0.1:' + port + '/ready');
        const body = await r.json();
        assert.strictEqual(r.status, 200);
        assert.strictEqual(body.status, 'ready');
        assert.strictEqual(body.mode, 'ai_enabled');
        assert.strictEqual(body.aiConfigured, true);
        assert.strictEqual(body.liveAiEnabled, true);
        assert.strictEqual(body.groqConfigured, true);
        assert.strictEqual(body.geminiConfigured, false);
        assert.deepStrictEqual(body.eligibleAdultProviders, ['groq']);
    `
);

// 4. Genuine Firestore/quota store failure MUST return HTTP 503 even in local_only mode
runScenario(
    'firestore_unavailable_returns_503_even_in_local_only',
    {
        __SKIP_DOTENV: '1',
        QUOTA_STORE: 'firestore',
        FIREBASE_PROJECT_ID: '',
        FIREBASE_SERVICE_ACCOUNT_PATH: '',
        AI_ALLOW_GEMINI: 'false',
        AI_ALLOW_GROQ: 'false',
        AI_ALLOW_DEEPSEEK: 'false'
    },
    `
        const r = await getJson('http://127.0.0.1:' + port + '/ready');
        const body = await r.json();
        assert.strictEqual(r.status, 503, 'Unavailable quota store must return 503 even in local_only');
        assert.strictEqual(body.mode, 'local_only');
        assert.strictEqual(body.quotaStoreMode, 'firestore_unavailable');
    `
);

// 5. LIVE_AI_ENABLED=false (and default unset) blocks all Live AI & reward-intent routes even if keys exist
runScenario(
    'live_ai_disabled_blocks_external_routes_even_with_keys',
    {
        __SKIP_DOTENV: '1',
        LIVE_AI_ENABLED: 'false',
        REQUIRE_AUTH: 'false',
        AI_ALLOW_GROQ: 'true',
        GROQ_API_KEY_1: 'dummy_key_must_not_be_used'
    },
    `
        function postJson(url, payload) {
            return new Promise((resolve, reject) => {
                const bodyStr = JSON.stringify(payload || {});
                const req = http.request(url, {
                    method: 'POST',
                    agent: false,
                    headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(bodyStr) }
                }, (res) => {
                    let data = '';
                    res.on('data', (c) => { data += c; });
                    res.on('end', () => resolve({ status: res.statusCode, json: () => Promise.resolve(JSON.parse(data)) }));
                });
                req.on('error', reject);
                req.write(bodyStr);
                req.end();
            });
        }
        const ready = await getJson('http://127.0.0.1:' + port + '/ready');
        const readyBody = await ready.json();
        assert.strictEqual(ready.status, 200);
        assert.strictEqual(readyBody.mode, 'local_only');
        assert.strictEqual(readyBody.liveAiEnabled, false);
        assert.deepStrictEqual(readyBody.eligibleAdultProviders, []);

        const aiHealth = await getJson('http://127.0.0.1:' + port + '/api/ai/health');
        const aiHealthBody = await aiHealth.json();
        assert.strictEqual(aiHealth.status, 200);
        assert.strictEqual(aiHealthBody.liveAiEnabled, false);
        assert.strictEqual(aiHealthBody.status, 'disabled');

        for (const p of ['/api/v1/ads/reward-intent', '/api/ai/bible', '/api/v1/chat', '/api/ai/chat']) {
            const resp = await postJson('http://127.0.0.1:' + port + p, { message: 'John 3:16' });
            const json = await resp.json();
            assert.strictEqual(resp.status, 503, p + ' must return 503 when LIVE_AI_ENABLED=false');
            assert.strictEqual(json.errorCode, 'LIVE_AI_DISABLED');
        }
    `
);

console.log('ALL_LOCAL_ONLY_MODE_TESTS_PASSED (5 scenarios)');

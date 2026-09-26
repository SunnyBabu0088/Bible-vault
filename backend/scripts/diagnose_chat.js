/**
 * Diagnostic Script: Full End-to-End Test for "Explain John 3:16"
 * Boots server, checks endpoints, tests Gemini call, prints full network logs.
 */

const http = require('http');
const { app, initializeServices } = require('../server');
const { config, getDiagnostics } = require('../config');

async function runDiagnostic() {
    console.log('=== STEP 1: ENVIRONMENT VARIABLES RESOLUTION ===');
    const diag = getDiagnostics();
    console.log('Port:', config.port);
    console.log('Node Env:', config.nodeEnv);
    console.log('Gemini Configured:', diag.geminiConfigured, '(Count:', diag.geminiKeyCount, ')');
    console.log('Groq Configured:', diag.groqConfigured, '(Count:', diag.groqKeyCount, ')');
    console.log('Gemini Model:', config.geminiModel);
    console.log('Require Auth:', config.requireAuth);
    console.log('Require AppCheck:', config.requireAppCheck);

    console.log('\n=== STEP 2: INITIALIZING SERVICES ===');
    await initializeServices();

    const server = http.createServer(app);
    await new Promise((resolve) => {
        server.listen(3000, '0.0.0.0', () => {
            console.log('[Server] Diagnostic server listening on port 3000');
            resolve();
        });
    });

    console.log('\n=== STEP 3: TESTING /health & /ready ENDPOINTS ===');
    const health = await makeRequest('GET', '/health');
    console.log('GET /health -> HTTP', health.status, JSON.stringify(health.data));

    const ready = await makeRequest('GET', '/ready');
    console.log('GET /ready  -> HTTP', ready.status, JSON.stringify(ready.data));

    console.log('\n=== STEP 4: SUBMITTING QUERY: "Explain John 3:16" ===');
    console.log('Sending POST /api/v1/chat ...');
    const startTime = Date.now();

    try {
        const chatRes = await makeRequest('POST', '/api/v1/chat', {
            conversationId: 'diag-test-conv-001',
            message: 'Explain John 3:16',
            history: []
        });

        const duration = Date.now() - startTime;
        console.log(`\n=== STEP 5: RESPONSE RECEIVED in ${duration}ms ===`);
        console.log('POST /api/v1/chat -> HTTP Status:', chatRes.status);
        console.log('Provider:', chatRes.data?.provider, '| References count:', chatRes.data?.references?.length);

        console.log('\n=== STEP 6: TESTING ALTERNATE ROUTE: POST /api/ai/chat ===');
        const aiChatRes = await makeRequest('POST', '/api/ai/chat', {
            conversationId: 'diag-test-conv-002',
            message: 'What is faith in Hebrews 11:1?',
            history: []
        });
        console.log('POST /api/ai/chat -> HTTP Status:', aiChatRes.status);
        console.log('Provider:', aiChatRes.data?.provider, '| CacheHit:', aiChatRes.data?.cacheHit);
    } catch (e) {
        console.error('\n!!! ERROR DURING CHAT REQUEST !!!');
        console.error('Error message:', e.message);
        console.error('Stack:', e.stack);
    } finally {
        server.close(() => {
            console.log('\n[Diagnostic Server Closed]');
            process.exit(0);
        });
    }
}

function makeRequest(method, path, body = null) {
    return new Promise((resolve, reject) => {
        const payload = body ? JSON.stringify(body) : null;
        const req = http.request({
            hostname: '127.0.0.1',
            port: 3000,
            path: path,
            method: method,
            headers: {
                'Content-Type': 'application/json',
                ...(payload ? { 'Content-Length': Buffer.byteLength(payload) } : {})
            }
        }, (res) => {
            let data = '';
            res.on('data', chunk => data += chunk);
            res.on('end', () => {
                try {
                    resolve({ status: res.statusCode, data: JSON.parse(data) });
                } catch {
                    resolve({ status: res.statusCode, data: data });
                }
            });
        });
        req.on('error', reject);
        if (payload) req.write(payload);
        req.end();
    });
}

runDiagnostic();

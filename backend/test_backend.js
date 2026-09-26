/**
 * Backend Diagnostics & Verification Script
 * Tests:
 * 1. Key configuration & Gemini direct connection (PART 3 & 4)
 * 2. Backend endpoints (PART 2, 7 & Android /api/v1/chat)
 */

const path = require('path');
require('dotenv').config({ path: path.join(__dirname, '.env') });
require('dotenv').config({ path: path.join(__dirname, '..', '.env') });
require('dotenv').config();
const http = require('http');
const { GeminiService } = require('./services/gemini');

async function runDiagnostics() {
    console.log('==================================================');
    console.log('BIBLEVAULT AI BACKEND DIAGNOSTICS');
    console.log('==================================================');

    const gemini = new GeminiService();
    const keyDiag = gemini.getKeyDiagnostics();

    console.log(`KEY_PRESENT: ${keyDiag.KEY_PRESENT}`);
    console.log(`KEY_TYPE: ${keyDiag.KEY_TYPE}`);
    console.log(`MODEL: ${keyDiag.MODEL}`);

    console.log('\n--- PART 3: Testing Gemini Minimal ("Reply exactly with BIBLEVAULT_AI_OK") ---');
    const minTest = await gemini.testMinimal();

    if (minTest.success) {
        console.log('KEY_STATUS: VALID');
        console.log('GEMINI STATUS: PASS');
        console.log(`RESPONSE: "${minTest.reply}"`);
    } else {
        console.log('KEY_STATUS: INVALID');
        console.log('GEMINI STATUS: FAIL');
        console.log(`HTTP STATUS: ${minTest.httpStatus}`);
        console.log(`ERROR CODE: ${minTest.errorCode}`);
        console.log(`ERROR STATUS: ${minTest.errorStatus}`);
        console.log(`ERROR MESSAGE: ${minTest.sanitizedError}`);
    }

    console.log('\n--- PART 2 & 7: Testing Backend HTTP Endpoints ---');
    try {
        const healthRes = await makeRequest('GET', '/api/health');
        console.log(`GET /api/health: HTTP ${healthRes.status}`);
        console.log('Response:', healthRes.data);
    } catch (e) {
        console.log('GET /api/health failed:', e.message);
    }

    try {
        const aiHealthRes = await makeRequest('GET', '/api/ai/health');
        console.log(`GET /api/ai/health: HTTP ${aiHealthRes.status}`);
        console.log('Response:', aiHealthRes.data);
    } catch (e) {
        console.log('GET /api/ai/health failed:', e.message);
    }

    try {
        const bibleRes = await makeRequest('POST', '/api/ai/bible', {
            message: 'Explain John 3:16',
            language: 'en'
        });
        console.log(`POST /api/ai/bible: HTTP ${bibleRes.status}`);
        console.log('Response:', JSON.stringify(bibleRes.data, null, 2));
    } catch (e) {
        console.log('POST /api/ai/bible failed:', e.message);
    }

    try {
        const chatRes = await makeRequest('POST', '/api/v1/chat', {
            conversationId: 'test-conv-123',
            message: 'Explain John 3:16'
        });
        console.log(`POST /api/v1/chat (Android endpoint): HTTP ${chatRes.status}`);
        console.log('Response:', JSON.stringify(chatRes.data, null, 2));
    } catch (e) {
        console.log('POST /api/v1/chat failed:', e.message);
    }

    console.log('==================================================');
}

function makeRequest(method, path, body = null) {
    return new Promise((resolve, reject) => {
        const payload = body ? JSON.stringify(body) : null;
        const req = http.request({
            hostname: 'localhost',
            port: process.env.PORT || 3000,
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

runDiagnostics();

/**
 * High-Concurrency Load Testing Script
 * 
 * Simulates concurrent traffic for 10, 25, 50, 100, 250, 500, 1000 simulated requests.
 * Uses MOCK_AI=true to avoid spending Gemini API quota while thoroughly stress-testing
 * the backend's HTTP pipeline, concurrency controller, queue, rate limiting, and cache.
 */

const http = require('http');

const PORT = process.env.PORT || 3000;
const HOST = 'localhost';

const agent = new http.Agent({
    keepAlive: true,
    maxSockets: 150,
    maxFreeSockets: 50,
    timeout: 60000
});

function sendChatRequest(userIndex, message, clientMessageId = null) {
    return new Promise((resolve) => {
        const start = Date.now();
        const payload = JSON.stringify({
            conversationId: `load-conv-${userIndex}`,
            message: message || `Explain John 3:${(userIndex % 30) + 1}`,
            clientMessageId: clientMessageId || `req-${userIndex}-${Date.now()}`
        });

        const simulatedIp = `10.0.${Math.floor(userIndex / 250)}.${(userIndex % 250) + 1}`;

        const req = http.request({
            hostname: HOST,
            port: PORT,
            path: '/api/v1/chat',
            method: 'POST',
            agent: agent,
            headers: {
                'Content-Type': 'application/json',
                'Content-Length': Buffer.byteLength(payload),
                'x-mock-user-id': `load-user-${userIndex % 100}`,
                'X-Forwarded-For': simulatedIp
            }
        }, (res) => {
            let data = '';
            res.on('data', chunk => data += chunk);
            res.on('end', () => {
                const duration = Date.now() - start;
                let parsed = null;
                try { parsed = JSON.parse(data); } catch (e) {}
                resolve({
                    status: res.statusCode,
                    duration,
                    success: res.statusCode === 200,
                    data: parsed
                });
            });
        });

        req.on('error', (err) => {
            resolve({
                status: 0,
                duration: Date.now() - start,
                success: false,
                error: err.message
            });
        });

        req.write(payload);
        req.end();
    });
}

async function runStage(concurrency) {
    console.log(`\n==================================================`);
    console.log(`TEST STAGE: ${concurrency} Concurrent Simulated Requests`);
    console.log(`==================================================`);

    const start = Date.now();
    const promises = [];

    for (let i = 0; i < concurrency; i++) {
        // Half common deterministic queries (cache hits), half distinct
        const msg = (i % 2 === 0) ? 'Explain John 3:16' : `Theological question from user ${i}`;
        promises.push(sendChatRequest(i, msg));
    }

    const results = await Promise.all(promises);
    const totalTimeMs = Date.now() - start;

    let successful = 0;
    let rateLimited = 0;
    let errors = 0;
    const latencies = [];

    for (const r of results) {
        if (r.status === 200) successful++;
        else if (r.status === 429) rateLimited++;
        else errors++;

        latencies.push(r.duration);
    }

    latencies.sort((a, b) => a - b);
    const p50 = latencies[Math.floor(latencies.length * 0.5)] || 0;
    const p95 = latencies[Math.floor(latencies.length * 0.95)] || 0;
    const p99 = latencies[Math.floor(latencies.length * 0.99)] || 0;
    const avg = Math.round(latencies.reduce((a, b) => a + b, 0) / latencies.length);
    const rps = (concurrency / (totalTimeMs / 1000)).toFixed(1);

    console.log(`Total Completed: ${concurrency} requests in ${totalTimeMs}ms`);
    console.log(`Requests/sec:    ${rps} req/sec`);
    console.log(`Successful:      ${successful}`);
    console.log(`Rate Limited:    ${rateLimited} (safe 429 responses as intended)`);
    console.log(`Server Errors:   ${errors} (5xx / network errors)`);
    console.log(`Latency p50:     ${p50}ms`);
    console.log(`Latency p95:     ${p95}ms`);
    console.log(`Latency p99:     ${p99}ms`);
    console.log(`Latency Avg:     ${avg}ms`);

    return { concurrency, totalTimeMs, successful, rateLimited, errors, p50, p95, p99, avg, rps };
}

async function runLoadSuite() {
    console.log('STARTING LOAD TEST SUITE (MOCK AI MODE)');
    const stages = [10, 25, 50, 100, 250, 500, 1000];
    const summary = [];

    for (const stage of stages) {
        const res = await runStage(stage);
        summary.push(res);
        await new Promise(r => setTimeout(r, 600));
    }

    console.log('\n==================================================');
    console.log('LOAD TEST SUMMARY TABLE');
    console.log('==================================================');
    console.log('Concurrency | Total Time | RPS    | Success | RateLim(429) | Errors | Avg(ms) | p95(ms)');
    console.log('-----------------------------------------------------------------------------------');
    for (const s of summary) {
        console.log(`${String(s.concurrency).padEnd(11)} | ${String(s.totalTimeMs + 'ms').padEnd(10)} | ${String(s.rps).padEnd(6)} | ${String(s.successful).padEnd(7)} | ${String(s.rateLimited).padEnd(12)} | ${String(s.errors).padEnd(6)} | ${String(s.avg).padEnd(7)} | ${s.p95}`);
    }
}

if (require.main === module) {
    runLoadSuite();
}

module.exports = { runLoadSuite };

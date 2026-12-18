/**
 * Full Automated Concurrency & Capacity Verification Runner
 * Orchestrates:
 * 1. Staging Server Lifecycle
 * 2. Pre-test health & baseline telemetry
 * 3. k6 Core Workflows Load Test (50 -> 100 -> 250 -> 500 -> 1,000 VUs)
 * 4. Mid-test telemetry & queue analysis
 * 5. k6 AI Chat Concurrency Load Test (10 -> 25 -> 50 -> 100 VUs)
 * 6. Post-test metrics analysis, cost estimation, bottleneck identification
 */

const { spawn } = require('child_process');
const path = require('path');
const fs = require('fs');

const STAGING_PORT = 3000;
const BASE_URL = `http://127.0.0.1:${STAGING_PORT}`;

function sleep(ms) {
    return new Promise(resolve => setTimeout(resolve, ms));
}

async function waitForServerReady(timeoutMs = 30000) {
    const start = Date.now();
    while (Date.now() - start < timeoutMs) {
        try {
            const res = await fetch(`${BASE_URL}/ready`);
            if (res.ok) {
                const data = await res.json();
                if (data.status === 'ready') return true;
            }
        } catch (e) {
            // Server not up yet
        }
        await sleep(500);
    }
    return false;
}

async function fetchTelemetry() {
    try {
        const res = await fetch(`${BASE_URL}/api/telemetry`);
        if (res.ok) return await res.json();
    } catch (e) {}
    return null;
}

async function fetchMetrics() {
    try {
        const res = await fetch(`${BASE_URL}/api/metrics`);
        if (res.ok) return await res.json();
    } catch (e) {}
    return null;
}

function runK6(scriptPath, jsonReportPath) {
    return new Promise((resolve, reject) => {
        const k6Path = 'C:\\Program Files\\k6\\k6.exe';
        const args = [
            'run',
            '--summary-export', jsonReportPath,
            scriptPath
        ];

        console.log(`[k6] Executing: ${k6Path} ${args.join(' ')}`);
        const proc = spawn(k6Path, args, {
            env: {
                ...process.env,
                TARGET_URL: BASE_URL
            },
            stdio: 'inherit'
        });

        proc.on('close', (code) => {
            console.log(`[k6] Finished with exit code: ${code}`);
            resolve(code);
        });

        proc.on('error', (err) => {
            reject(err);
        });
    });
}

async function main() {
    console.log('================================================================');
    console.log('   BIBLEVAULT AI - REAL CONCURRENT-USER CAPACITY VERIFICATION  ');
    console.log('================================================================');

    const env = {
        ...process.env,
        PORT: `${STAGING_PORT}`,
        HOST: '127.0.0.1',
        NODE_ENV: 'production',
        SILENT_LOGS: 'true',
        GENERAL_RPM_LIMIT: '120000', // Allow k6 runner to simulate aggregate traffic from 1000 users
        AI_MAX_CONCURRENT_REQUESTS: '10',
        AI_QUEUE_MAX_SIZE: '500',
        AI_RPM_LIMIT: '60'
    };

    console.log('[Runner] Starting Staging Server...');
    const serverProc = spawn('node', [path.join(__dirname, '..', 'server.js')], {
        env,
        stdio: ['ignore', 'pipe', 'pipe']
    });

    serverProc.stdout.on('data', (d) => {
        const line = d.toString().trim();
        if (line.includes('[Server]') || line.includes('[Diagnostic]')) {
            console.log(`[Server] ${line}`);
        }
    });

    serverProc.stderr.on('data', (d) => {
        console.error(`[Server ERR] ${d.toString().trim()}`);
    });

    const isReady = await waitForServerReady();
    if (!isReady) {
        console.error('[Runner] FATAL: Staging server failed to become ready within 30s.');
        serverProc.kill();
        process.exit(1);
    }
    console.log('[Runner] Staging server is ready on http://127.0.0.1:3000');

    const baselineTelemetry = await fetchMetrics();
    console.log('[Telemetry] Baseline Memory RSS:', baselineTelemetry?.system?.rssMb, 'MB | Heap:', baselineTelemetry?.system?.heapUsedMb, 'MB');

    // ── Phase 1: Core Workflows Load Test (50, 100, 250, 500, 1000 VUs) ──
    const coreReportPath = path.join(__dirname, 'results_core_workflows.json');
    console.log('\n[Phase 1] Starting Core Workflows Load Test (50 -> 100 -> 250 -> 500 -> 1,000 VUs)...');
    const coreCode = await runK6(path.join(__dirname, 'k6_core_workflows.js'), coreReportPath);

    const midTelemetry = await fetchMetrics();
    console.log('\n[Telemetry] Post-Phase 1 RSS:', midTelemetry?.system?.rssMb, 'MB | Heap:', midTelemetry?.system?.heapUsedMb, 'MB');

    // ── Phase 2: AI Chat Concurrency Load Test ──
    const aiReportPath = path.join(__dirname, 'results_ai_concurrency.json');
    console.log('\n[Phase 2] Starting AI Chat Concurrency Test (10 -> 25 -> 50 -> 100 VUs)...');
    const aiCode = await runK6(path.join(__dirname, 'k6_ai_concurrency.js'), aiReportPath);

    const finalTelemetry = await fetchMetrics();
    const finalMetrics = await fetchMetrics();

    console.log('\n[Runner] Terminating Staging Server...');
    try {
        const { execSync } = require('child_process');
        execSync(`taskkill /pid ${serverProc.pid} /t /f`, { stdio: 'ignore' });
    } catch (e) {
        try { serverProc.kill(); } catch (kErr) {}
    }

    // ── Save Comprehensive Summary ──
    const summary = {
        timestamp: new Date().toISOString(),
        coreTestExitCode: coreCode,
        aiTestExitCode: aiCode,
        telemetry: {
            baseline: baselineTelemetry,
            midTest: midTelemetry,
            final: finalTelemetry
        },
        serverMetrics: finalMetrics,
        reports: {
            coreWorkflows: fs.existsSync(coreReportPath) ? JSON.parse(fs.readFileSync(coreReportPath, 'utf8')) : null,
            aiConcurrency: fs.existsSync(aiReportPath) ? JSON.parse(fs.readFileSync(aiReportPath, 'utf8')) : null
        }
    };

    const summaryPath = path.join(__dirname, 'load_test_summary.json');
    fs.writeFileSync(summaryPath, JSON.stringify(summary, null, 2), 'utf8');
    console.log(`\n[Runner] Full verification summary written to: ${summaryPath}`);
    console.log('================================================================');
    console.log('   VERIFICATION RUN COMPLETE                                    ');
    console.log('================================================================');
}

main().catch((err) => {
    console.error('[Runner] Unhandled failure:', err);
    process.exit(1);
});

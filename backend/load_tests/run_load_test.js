const { spawn } = require('child_process');
const path = require('path');
const fs = require('fs');

const PORT = 3000;
const BASE_URL = `http://127.0.0.1:${PORT}`;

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
            // Server not ready yet
        }
        await sleep(500);
    }
    return false;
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
        const k6Path = process.platform === 'win32' ? 'k6.exe' : 'k6';
        const scriptFile = path.basename(scriptPath);
        const reportFile = path.basename(jsonReportPath);
        const args = [
            'run',
            '--summary-export', reportFile,
            scriptFile
        ];

        console.log(`[k6] Executing in ${__dirname}: ${k6Path} ${args.join(' ')}`);
        const proc = spawn(k6Path, args, {
            env: {
                ...process.env,
                TARGET_URL: BASE_URL
            },
            cwd: __dirname,
            stdio: 'inherit',
            shell: false
        });

        proc.on('close', (code) => {
            console.log(`[k6] Finished with exit code: ${code}`);
            resolve(code);
        });

        proc.on('error', (err) => {
            console.error('[k6] Execution error:', err);
            reject(err);
        });
    });
}

async function main() {
    console.log('================================================================');
    console.log('   BIBLEVAULT AI — 100-USER PRODUCTION LOAD & CAPACITY TEST     ');
    console.log('   Testing Concurrency: 10, 25, 50, 100, 150 Virtual Users     ');
    console.log('================================================================');

    const serverScript = path.join(__dirname, '..', 'server.js');
    const env = {
        ...process.env,
        PORT: `${PORT}`,
        HOST: '127.0.0.1',
        NODE_ENV: 'production',
        SILENT_LOGS: 'true',
        GENERAL_RPM_LIMIT: '500000', // Allow aggregate simulated traffic
        AI_MAX_CONCURRENT_REQUESTS: '10',
        AI_QUEUE_MAX_SIZE: '500',
        AI_RPM_LIMIT: '120'
    };

    console.log('[Runner] Starting staging backend server...');
    const serverProc = spawn('node', [serverScript], {
        env,
        cwd: path.join(__dirname, '..'),
        stdio: 'inherit'
    });

    const isReady = await waitForServerReady();
    if (!isReady) {
        console.error('[Runner] Backend failed to start or probe timed out!');
        serverProc.kill();
        process.exit(1);
    }

    console.log('[Runner] Backend is online and ready on ' + BASE_URL);
    const initialMetrics = await fetchMetrics();
    console.log('[Runner] Initial Baseline System RSS:', initialMetrics?.system?.rssMb, 'MB, Heap:', initialMetrics?.system?.heapUsedMb, 'MB');

    const k6Script = path.join(__dirname, 'k6_complete_production_verification.js');
    const jsonReport = path.join(__dirname, 'complete_load_test_results.json');

    const exitCode = await runK6(k6Script, jsonReport);

    const postMetrics = await fetchMetrics();
    console.log('[Runner] Post-Test System RSS:', postMetrics?.system?.rssMb, 'MB, Heap:', postMetrics?.system?.heapUsedMb, 'MB');
    console.log('[Runner] Completed Queue Stats:', JSON.stringify(postMetrics?.queueStats));
    console.log('[Runner] Cache Hit Ratio:', postMetrics?.cacheStats?.hitRatio);

    console.log('[Runner] Stopping staging server...');
    serverProc.kill('SIGINT');
    await sleep(2000);

    console.log('================================================================');
    console.log(`[Runner] Load Test Completed. Exit code: ${exitCode}`);
    console.log('================================================================');
    process.exit(exitCode);
}

main().catch(err => {
    console.error('[Runner] Fatal test error:', err);
    process.exit(1);
});

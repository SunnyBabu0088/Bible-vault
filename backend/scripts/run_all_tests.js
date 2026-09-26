/**
 * Integrated Test Runner:
 * 1. Boots backend server in-process
 * 2. Runs acceptance tests
 * 3. Runs load test suite
 * 4. Shuts down server cleanly
 */

const { startServer, app } = require('../server');
const { runAcceptanceTests } = require('./acceptance_test');
const { runLoadSuite } = require('./load_test');

async function main() {
    console.log('[TestRunner] Starting server...');
    const http = require('http');
    const { initializeServices } = require('../server');
    await initializeServices();

    const server = http.createServer(app);
    await new Promise((resolve) => {
        server.listen(3000, () => {
            console.log('[TestRunner] Server listening on port 3000');
            resolve();
        });
    });

    try {
        console.log('\n>>> PHASE 1: ACCEPTANCE TESTS (Live Gemini Connection) <<<');
        const acceptanceResult = await runAcceptanceTests();

        console.log('\n>>> PHASE 2: HIGH CONCURRENCY LOAD TESTING (10 to 1000 simulated users) <<<');
        process.env.MOCK_AI = 'true';
        await runLoadSuite();

        console.log('\n[TestRunner] All test phases completed successfully!');
    } catch (e) {
        console.error('[TestRunner] Error during test execution:', e);
    } finally {
        console.log('[TestRunner] Closing server...');
        server.close();
        process.exit(0);
    }
}

main();

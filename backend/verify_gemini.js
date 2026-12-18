/**
 * Direct Gemini Connectivity Verification Script
 * Tests direct communication with Gemini using the multi-key pool.
 * Prompt: "Reply with exactly: BibleVault Gemini connection OK"
 * Expected: "BibleVault Gemini connection OK"
 * 
 * Safety: NEVER prints or logs API keys.
 */

const { AIProviderRouter } = require('./services/aiRouter');

async function verifyDirectGemini() {
    console.log('==================================================');
    console.log('DIRECT GEMINI CONNECTIVITY VERIFICATION');
    console.log('==================================================');

    const router = new AIProviderRouter();
    const diag = router.getDiagnostics();

    console.log(`Gemini Configured: ${diag.geminiConfigured}`);
    console.log(`Gemini Key Count: ${diag.geminiKeyCount}`);

    if (!diag.geminiConfigured) {
        console.error('\nFAIL: No Gemini API keys configured.');
        process.exit(1);
    }

    console.log('\nSending test prompt: "Reply with exactly: BibleVault Gemini connection OK"...');
    const result = await router.testGeminiDirect();

    if (result.success) {
        console.log(`\nTEST RESULT: PASS`);
        console.log(`Reply: "${result.reply}"`);
        console.log(`Provider: ${result.provider} (model: ${result.model}, keyId: ${result.keyId}, latency: ${result.durationMs}ms)`);
        console.log('Direct Gemini connectivity established.');
        process.exit(0);
    } else {
        console.error(`\nTEST RESULT: FAIL`);
        console.error(`HTTP Status: ${result.httpStatus}`);
        console.error(`Error Code: ${result.errorCode}`);
        console.error(`Error Status: ${result.errorStatus}`);
        console.error(`Message: ${result.errorMessage}`);
        process.exit(2);
    }
}

verifyDirectGemini();

/**
 * Direct DeepSeek Connectivity Verification Script
 * Tests direct communication with DeepSeek API.
 * Prompt: "Reply with exactly: BibleVault AI connection OK"
 * Expected: "BibleVault AI connection OK"
 * 
 * Safety: NEVER prints or logs API keys.
 */

const { AIProviderRouter } = require('./services/aiRouter');

async function verifyDirectDeepSeek() {
    console.log('==================================================');
    console.log('DIRECT DEEPSEEK CONNECTIVITY VERIFICATION');
    console.log('==================================================');

    const router = new AIProviderRouter();
    const diag = router.getDiagnostics();

    console.log(`DeepSeek Configured: ${diag.deepseekConfigured}`);
    console.log(`DeepSeek Key Count: ${diag.deepseekKeyCount}`);

    if (!diag.deepseekConfigured) {
        console.error('\nFAIL: No DeepSeek API keys configured in environment (DEEPSEEK_API_KEY).');
        process.exit(1);
    }

    console.log('\nSending test prompt: "Reply with exactly: BibleVault AI connection OK"...');
    const result = await router.testDeepSeekDirect();

    if (result.success) {
        console.log(`\nTEST RESULT: PASS`);
        console.log(`Reply: "${result.reply}"`);
        console.log(`Provider: ${result.provider} (model: ${result.model}, latency: ${result.durationMs}ms)`);
        console.log('Direct DeepSeek connectivity successfully established.');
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

verifyDirectDeepSeek();

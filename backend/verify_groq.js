/**
 * Direct Groq Connectivity Verification Script
 * Tests direct communication with Groq using the multi-key pool.
 * Prompt: "Reply exactly: BIBLEVAULT_GROQ_OK"
 * Expected: "BIBLEVAULT_GROQ_OK"
 */

const { AIProviderRouter } = require('./services/aiRouter');

async function verifyDirectGroq() {
    console.log('==================================================');
    console.log('DIRECT GROQ CONNECTIVITY VERIFICATION');
    console.log('==================================================');

    const router = new AIProviderRouter();
    const diag = router.getDiagnostics();

    console.log(`Groq Configured: ${diag.groqConfigured}`);
    console.log(`Groq Key Count: ${diag.groqKeyCount}`);

    if (!diag.groqConfigured) {
        console.log('\nNOTE: No Groq API keys configured (GROQ_API_KEY_1..5 or GROQ_API_KEY).');
        console.log('Groq fallback remains ready for when keys are supplied in backend/.env.');
        process.exit(0);
    }

    console.log('\nSending test prompt: "Reply exactly: BIBLEVAULT_GROQ_OK"...');
    const result = await router.testGroqDirect();

    if (result.success) {
        console.log(`\nTEST RESULT: PASS`);
        console.log(`Reply: "${result.reply}"`);
        console.log(`Provider: ${result.provider} (model: ${result.model}, keyId: ${result.keyId}, latency: ${result.durationMs}ms)`);
        console.log('Direct Groq connectivity established.');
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

verifyDirectGroq();

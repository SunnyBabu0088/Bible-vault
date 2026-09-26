/**
 * Failover Verification Script
 * Simulates Gemini failure and verifies controlled failover to Groq.
 */

const { AIProviderRouter, GeminiProvider, GroqProvider } = require('../services/aiRouter');
const { ProviderKeyPool } = require('../services/providerPool');

async function testFailoverSimulation() {
    console.log('==================================================');
    console.log('AI ROUTER FAILOVER SIMULATION TEST');
    console.log('==================================================');

    // Create a mock router where Gemini throws a transient 503 error
    const router = new AIProviderRouter();

    // Mock Gemini generate to simulate transient 503 failure
    router.gemini.generate = async function({ requestId }) {
        console.log(`[Simulation] Gemini simulated transient failure (503 Service Unavailable)`);
        return {
            success: false,
            reply: null,
            httpStatus: 503,
            errorCode: 'AI_PROVIDER_ERROR',
            errorStatus: 'UNAVAILABLE',
            errorMessage: 'Gemini simulated transient failure (503 Service Unavailable)',
            isTransient: true,
            provider: 'gemini'
        };
    };

    // If Groq is not configured with a live key, mock a successful Groq response to verify the router fallback logic
    if (!router.groq.isConfigured()) {
        router.groq.isConfigured = () => true;
        router.groq.generate = async function({ requestId }) {
            console.log(`[Simulation] Groq fallback triggered successfully!`);
            return {
                success: true,
                reply: 'This is the verified response delivered via Groq fallback.',
                httpStatus: 200,
                errorCode: null,
                errorStatus: null,
                isTransient: false,
                provider: 'groq',
                model: 'llama-3.3-70b-versatile',
                durationMs: 420
            };
        };
    }

    console.log('Executing routed request with simulated Gemini outage...');
    const result = await router.routeChat({
        userMessage: 'Explain John 3:16',
        bibleContext: 'John 3:16 For God so loved the world...',
        conversationHistory: [],
        requestId: 'FAILOVER-SIM-TEST'
    });

    console.log('\nFailover Test Result:');
    console.log(`Success: ${result.success}`);
    console.log(`Provider Used: ${result.provider}`);
    console.log(`Model: ${result.model}`);
    console.log(`Reply: "${result.reply}"`);

    if (result.success && result.provider === 'groq') {
        console.log('\nTEST RESULT: PASS (Controlled failover to Groq verified)');
        process.exit(0);
    } else {
        console.error('\nTEST RESULT: FAIL');
        process.exit(1);
    }
}

testFailoverSimulation();

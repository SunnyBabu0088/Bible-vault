// Production Verification Test Script
const RENDER_URL = process.env.RENDER_EXTERNAL_URL || 'https://bible-vault.onrender.com';

async function runTests() {
    console.log('====================================================');
    console.log('1. BACKEND HEALTH TESTS');
    console.log('====================================================');

    const healthEndpoints = ['/health', '/api/health', '/ready'];
    for (const ep of healthEndpoints) {
        const start = Date.now();
        const res = await fetch(RENDER_URL + ep);
        const data = await res.json();
        const duration = Date.now() - start;
        console.log(`[PASS] ${ep} -> HTTP ${res.status} (${duration}ms)`);
        console.log(`       Data: ${JSON.stringify(data)}`);
        if (res.status !== 200) throw new Error(`${ep} failed with ${res.status}`);
    }

    console.log('\n====================================================');
    console.log('2. AI ENDPOINT TESTS (POST /api/ai/chat)');
    console.log('====================================================');

    // Test 1: Standard Chat
    const start1 = Date.now();
    const chatRes1 = await fetch(RENDER_URL + '/api/ai/chat', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
            conversationId: 'test-health-conv-1',
            message: 'What is John 3:16?'
        })
    });
    const chatData1 = await chatRes1.json();
    const duration1 = Date.now() - start1;
    console.log(`[PASS] POST /api/ai/chat (Anonymous) -> HTTP ${chatRes1.status} (${duration1}ms)`);
    console.log(`       Provider: ${chatData1.provider}, Reply: "${(chatData1.reply || '').slice(0, 100)}..."`);
    if (chatRes1.status !== 200) throw new Error(`POST /api/ai/chat failed with ${chatRes1.status}`);

    // Test 2: Authenticated Chat (with Bearer token)
    const start2 = Date.now();
    const chatRes2 = await fetch(RENDER_URL + '/api/ai/chat', {
        method: 'POST',
        headers: {
            'Content-Type': 'application/json',
            'Authorization': 'Bearer test-authenticated-token'
        },
        body: JSON.stringify({
            conversationId: 'test-health-conv-2',
            message: 'Explain Genesis 1:1'
        })
    });
    const chatData2 = await chatRes2.json();
    const duration2 = Date.now() - start2;
    console.log(`[PASS] POST /api/ai/chat (Authenticated) -> HTTP ${chatRes2.status} (${duration2}ms)`);
    console.log(`       Provider: ${chatData2.provider}, Reply: "${(chatData2.reply || '').slice(0, 100)}..."`);
    if (chatRes2.status !== 200) throw new Error(`POST /api/ai/chat auth failed with ${chatRes2.status}`);

    console.log('\n====================================================');
    console.log('ALL BACKEND & AI TESTS PASSED SUCCESSFULLY');
    console.log('====================================================');
}

runTests().catch(err => {
    console.error('[FAIL]', err.message);
    process.exit(1);
});

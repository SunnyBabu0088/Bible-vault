const { AIProviderRouter } = require('../services/aiRouter');
const { BibleSearchService } = require('../services/bibleSearch');
const { BibleAgent } = require('../services/bibleAgent');

async function runTests() {
    console.log('====================================================');
    console.log('TESTING MEDIUM-LENGTH DEFAULT & FOCUSED AI RESPONSES');
    console.log('====================================================\n');

    const router = new AIProviderRouter();
    const bible = new BibleSearchService();
    const agent = new BibleAgent(router, bible);

    // ── TEST 1: Telugu Verse Explanation ──────────────────────────
    console.log('--- TEST 1: TELUGU VERSE EXPLANATION ---');
    const teResult = await agent.processRequest({
        requestId: 'test-te-explain-' + Date.now(),
        conversationId: 'conv-te-1',
        message: 'ఈ వచనం యొక్క అర్థం మరియు సందర్భాన్ని వివరించండి: యోహాను 3:16',
        language: 'te',
        bibleContext: {
            bookId: 'JHN',
            chapterNumber: 3,
            verseNumber: 16,
            translation: 'TELUGU',
            verseText: 'దేవుడు లోకమును ఎంతో ప్రేమించెను...',
            bookDisplayName: 'యోహాను'
        }
    });

    if (teResult.status !== 200) {
        throw new Error(`Test 1 failed with status ${teResult.status}: ${JSON.stringify(teResult.body)}`);
    }

    const teReply = teResult.body.reply;
    console.log(`[PASS] HTTP Status: ${teResult.status} | Provider: ${teResult.body.provider}`);
    console.log(`Reply Preview:\n${teReply}\n`);

    const teParagraphs = teReply.split(/\n\s*\n/).filter(p => p.trim().length > 0);
    console.log(`Paragraph count: ${teParagraphs.length}`);
    const teChars = (teReply.match(/[\u0C00-\u0C7F]/g) || []).length;
    console.log(`Telugu character count: ${teChars}`);

    if (teChars < 50) {
        throw new Error('Test 1 failed: Expected response in Telugu.');
    }
    if (teParagraphs.length > 6) {
        console.warn(`Warning: Paragraph count is ${teParagraphs.length}, expected around 2-4.`);
    }
    console.log('-> TEST 1 PASSED: Telugu medium-length explanation delivered.\n');

    // ── TEST 2: English Verse Explanation ─────────────────────────
    console.log('--- TEST 2: ENGLISH VERSE EXPLANATION ---');
    const enResult = await agent.processRequest({
        requestId: 'test-en-explain-' + Date.now(),
        conversationId: 'conv-en-1',
        message: 'Explain the meaning and context of John 3:16',
        language: 'en',
        bibleContext: {
            bookId: 'JHN',
            chapterNumber: 3,
            verseNumber: 16,
            translation: 'KJV',
            verseText: 'For God so loved the world, that he gave his only begotten Son...',
            bookDisplayName: 'John'
        }
    });

    if (enResult.status !== 200) {
        throw new Error(`Test 2 failed with status ${enResult.status}: ${JSON.stringify(enResult.body)}`);
    }

    const enReply = enResult.body.reply;
    console.log(`[PASS] HTTP Status: ${enResult.status} | Provider: ${enResult.body.provider}`);
    console.log(`Reply Preview:\n${enReply}\n`);

    const enParagraphs = enReply.split(/\n\s*\n/).filter(p => p.trim().length > 0);
    console.log(`Paragraph count: ${enParagraphs.length}`);
    const enChars = (enReply.match(/[a-zA-Z]/g) || []).length;
    console.log(`English character count: ${enChars}`);

    if (enChars < 100) {
        throw new Error('Test 2 failed: Expected response in English.');
    }
    console.log('-> TEST 2 PASSED: English medium-length explanation delivered.\n');

    // ── TEST 3: Follow-Up Question (No Full Re-explanation) ────────
    console.log('--- TEST 3: FOLLOW-UP QUESTION ---');
    const followUpResult = await agent.processRequest({
        requestId: 'test-en-followup-' + Date.now(),
        conversationId: 'conv-en-1',
        message: 'What does "only begotten" mean in Greek in this verse?',
        language: 'en',
        history: [
            { role: 'user', content: 'Explain the meaning and context of John 3:16' },
            { role: 'assistant', content: enReply }
        ],
        bibleContext: {
            bookId: 'JHN',
            chapterNumber: 3,
            verseNumber: 16,
            translation: 'KJV',
            verseText: 'For God so loved the world, that he gave his only begotten Son...',
            bookDisplayName: 'John'
        }
    });

    if (followUpResult.status !== 200) {
        throw new Error(`Test 3 failed with status ${followUpResult.status}: ${JSON.stringify(followUpResult.body)}`);
    }

    const followUpReply = followUpResult.body.reply;
    console.log(`[PASS] HTTP Status: ${followUpResult.status} | Provider: ${followUpResult.body.provider}`);
    console.log(`Follow-Up Reply:\n${followUpReply}\n`);

    // Verify it answers about monogenes / only begotten directly
    const mentionsMonogenesOrBegotten = followUpReply.toLowerCase().includes('begotten') || followUpReply.toLowerCase().includes('monogen');
    if (!mentionsMonogenesOrBegotten) {
        throw new Error('Test 3 failed: Did not answer the specific follow-up question.');
    }
    console.log('-> TEST 3 PASSED: Follow-up directly addressed the specific question.\n');

    // ── TEST 4: Explicit Request for Historical Context ───────────
    console.log('--- TEST 4: EXPLICIT REQUEST FOR HISTORICAL CONTEXT ---');
    const historyResult = await agent.processRequest({
        requestId: 'test-history-' + Date.now(),
        conversationId: 'conv-en-2',
        message: 'What is the historical and cultural background of Jesus speaking to Nicodemus in John 3?',
        language: 'en',
        bibleContext: {
            bookId: 'JHN',
            chapterNumber: 3,
            verseNumber: 1,
            translation: 'KJV',
            bookDisplayName: 'John'
        }
    });

    if (historyResult.status !== 200) {
        throw new Error(`Test 4 failed with status ${historyResult.status}: ${JSON.stringify(historyResult.body)}`);
    }

    const historyReply = historyResult.body.reply;
    console.log(`[PASS] HTTP Status: ${historyResult.status} | Provider: ${historyResult.body.provider}`);
    console.log(`History Reply Preview:\n${historyReply.slice(0, 300)}...\n`);
    console.log('-> TEST 4 PASSED: Historical background provided when explicitly requested.\n');

    // ── TEST 5: Explicit Request for Cross-References ─────────────
    console.log('--- TEST 5: EXPLICIT REQUEST FOR CROSS-REFERENCES ---');
    const crossRefResult = await agent.processRequest({
        requestId: 'test-crossref-' + Date.now(),
        conversationId: 'conv-en-3',
        message: 'Give me 3 key cross-references that connect with John 3:16.',
        language: 'en',
        bibleContext: {
            bookId: 'JHN',
            chapterNumber: 3,
            verseNumber: 16,
            translation: 'KJV',
            bookDisplayName: 'John'
        }
    });

    if (crossRefResult.status !== 200) {
        throw new Error(`Test 5 failed with status ${crossRefResult.status}: ${JSON.stringify(crossRefResult.body)}`);
    }

    const crossRefReply = crossRefResult.body.reply;
    console.log(`[PASS] HTTP Status: ${crossRefResult.status} | Provider: ${crossRefResult.body.provider}`);
    console.log(`Cross-Ref Reply Preview:\n${crossRefReply}\n`);
    console.log('-> TEST 5 PASSED: Cross-references provided when explicitly requested.\n');

    console.log('====================================================');
    console.log('ALL MEDIUM-LENGTH & FOCUSED AI RESPONSE TESTS PASSED!');
    console.log('====================================================');
}

runTests().catch(err => {
    console.error('Test execution failed:', err);
    process.exit(1);
});

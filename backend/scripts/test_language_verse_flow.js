// Test script to verify Telugu and English verse chat language matching
const RENDER_URL = process.env.RENDER_EXTERNAL_URL || 'https://bible-vault.onrender.com';

async function testVerseLanguageFlow() {
    console.log('====================================================');
    console.log('TESTING VERSE "ASK AI" LANGUAGE MATCHING FLOW');
    console.log('====================================================\n');

    // 1. TELUGU BIBLE TEST
    console.log('--- TEST 1: TELUGU BIBLE VERSE ---');
    const teluguPayload = {
        conversationId: 'test-telugu-verse-conv-' + Date.now(),
        message: 'ఈ వచనం యొక్క అర్థం మరియు సందర్భాన్ని వివరించండి: యోహాను 3:16',
        language: 'te',
        bibleContext: {
            bookId: 'JHN',
            chapterNumber: 3,
            verseNumber: 16,
            translation: 'TELUGU',
            verseText: 'దేవుడు లోకమును ఎంతో ప్రేమించెను, కాగా ఆయన తన అద్వితీయకుమారునిగా పుట్టిన వానియందు విశ్వాసముంచు ప్రతివాడును నశింపక నిత్యజీవము పొందునట్లు ఆయనను అనుగ్రహించెను.',
            bookDisplayName: 'యోహాను'
        }
    };

    const startTe = Date.now();
    const resTe = await fetch(RENDER_URL + '/api/ai/chat', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(teluguPayload)
    });
    const durationTe = Date.now() - startTe;
    const dataTe = await resTe.json();

    console.log(`HTTP Status: ${resTe.status} (${durationTe}ms)`);
    console.log(`Provider: ${dataTe.provider}`);
    const teReply = dataTe.reply || dataTe.message || '';
    console.log(`Reply preview (first 150 chars): "${teReply.slice(0, 150)}..."`);

    // Verify Telugu characters exist in the reply
    const teluguCharCount = (teReply.match(/[\u0C00-\u0C7F]/g) || []).length;
    console.log(`Telugu character count: ${teluguCharCount}`);
    if (resTe.status !== 200) {
        throw new Error(`Telugu request failed with HTTP ${resTe.status}`);
    }
    if (teluguCharCount < 10) {
        throw new Error(`Expected Telugu response, but found only ${teluguCharCount} Telugu characters.`);
    }
    console.log('-> [PASS] Telugu verse query generated a verified Telugu AI response!\n');

    // 2. ENGLISH BIBLE TEST
    console.log('--- TEST 2: ENGLISH BIBLE VERSE ---');
    const englishPayload = {
        conversationId: 'test-english-verse-conv-' + Date.now(),
        message: 'Explain the meaning and context of John 3:16',
        language: 'en',
        bibleContext: {
            bookId: 'JHN',
            chapterNumber: 3,
            verseNumber: 16,
            translation: 'KJV',
            verseText: 'For God so loved the world, that he gave his only begotten Son, that whosoever believeth in him should not perish, but have everlasting life.',
            bookDisplayName: 'John'
        }
    };

    const startEn = Date.now();
    const resEn = await fetch(RENDER_URL + '/api/ai/chat', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(englishPayload)
    });
    const durationEn = Date.now() - startEn;
    const dataEn = await resEn.json();

    console.log(`HTTP Status: ${resEn.status} (${durationEn}ms)`);
    console.log(`Provider: ${dataEn.provider}`);
    const enReply = dataEn.reply || dataEn.message || '';
    console.log(`Reply preview (first 150 chars): "${enReply.slice(0, 150)}..."`);

    // Verify English characters exist in the reply
    const englishCharCount = (enReply.match(/[a-zA-Z]/g) || []).length;
    console.log(`English character count: ${englishCharCount}`);
    if (resEn.status !== 200) {
        throw new Error(`English request failed with HTTP ${resEn.status}`);
    }
    if (englishCharCount < 30) {
        throw new Error(`Expected English response, but found only ${englishCharCount} English characters.`);
    }
    console.log('-> [PASS] English verse query generated a verified English AI response!\n');

    console.log('====================================================');
    console.log('ALL VERSE LANGUAGE END-TO-END TESTS PASSED!');
    console.log('====================================================');
}

testVerseLanguageFlow().catch(err => {
    console.error('Test failed:', err);
    process.exit(1);
});

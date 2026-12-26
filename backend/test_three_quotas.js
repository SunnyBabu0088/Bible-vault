/**
 * Regression test for independent 3-bucket daily quotas & SSV purpose routing:
 * - Live AI: 2/day Free, 30/day Pro (`rwd_` / `ai_answer`)
 * - Local Bible Answers: 5/day Free, unlimited Pro (`loc_` / `local_answer`)
 * - Stories: 3/day Free, unlimited Pro (`str_` / `story_unlock`)
 * - Max 10 rewarded unlocks/day across all three independent ledgers
 */

const assert = require('assert');
const crypto = require('crypto');
const { DailyQuotaService } = require('./services/dailyQuotaService');
const { LocalAnswerEntitlementService } = require('./services/localAnswerEntitlementService');
const { StoryEntitlementService } = require('./services/storyEntitlementService');
const { AdMobSsvService } = require('./services/admobSsvService');
const { config } = require('./config');

async function main() {
    let now = Date.UTC(2026, 11, 25, 4, 0, 0);
    const clock = () => now;

    // 1. Verify config defaults
    assert.strictEqual(config.freeDailyAiLimit, 2, 'FREE_DAILY_AI_LIMIT default must be 2');
    assert.strictEqual(config.freeDailyLocalAnswerLimit, 5, 'FREE_DAILY_LOCAL_ANSWER_LIMIT default must be 5');
    assert.strictEqual(config.freeDailyStoryLimit, 3, 'FREE_DAILY_STORY_LIMIT default must be 3');
    assert.strictEqual(config.proDailyAiLimit, 30, 'PRO_DAILY_AI_LIMIT default must be 30');

    // 2. Verify ECDSA SSV routes rwd_, loc_, str_ strictly to their separate purposes
    const { privateKey, publicKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
    const pubPem = publicKey.export({ type: 'spki', format: 'pem' });
    const ssv = new AdMobSsvService({
        enabled: true,
        expectedAdUnitId: 'ca-app-pub-7053398139042366/3035696483',
        staticKeys: { '9999': pubPem },
        clock
    });

    function signUrl(customData, txId, uid = 'user_free_1') {
        const prefix = `ad_network=5450213213286189855&ad_unit=3035696483&custom_data=${customData}&reward_amount=1&reward_item=unlock&timestamp=${now}&transaction_id=${txId}&user_id=${uid}`;
        const sig = crypto.sign('sha256', Buffer.from(prefix, 'utf8'), { key: privateKey, dsaEncoding: 'der' }).toString('base64url');
        return `/api/v1/ads/admob-ssv?${prefix}&signature=${sig}&key_id=9999`;
    }

    const aiLedger = new DailyQuotaService({ freeDailyLimit: 2, proDailyLimit: 30, mode: 'memory', clock, ssvService: ssv });
    const locLedger = new LocalAnswerEntitlementService({ freeDailyLimit: 5, mode: 'memory', clock });
    const strLedger = new StoryEntitlementService({ freeDailyLimit: 3, mode: 'memory', clock });

    const uid = 'user_free_1';

    // 3. Exhaust 2 Live AI answers
    for (let i = 1; i <= 2; i++) {
        const intent = await aiLedger.createRewardIntent({ userId: uid, clientMessageId: `ai_msg_${i}`, message: `Live Q ${i}` });
        assert.ok(intent.rewardNonce.startsWith('rwd_'));
        const ver = await ssv.verifyCallback({ originalUrl: signUrl(intent.rewardNonce, `tx_ai_${i}`), query: { user_id: uid, custom_data: intent.rewardNonce, ad_unit: '3035696483', transaction_id: `tx_ai_${i}`, reward_amount: '1', reward_item: 'unlock', timestamp: String(now), key_id: '9999' } });
        assert.strictEqual(ver.valid, true);
        assert.strictEqual(ver.reward.purpose, 'ai_answer');
        const rec = await aiLedger.recordVerifiedSsvReward(ver.reward);
        assert.strictEqual(rec.accepted, true);
        const resv = await aiLedger.reserveQuota({ userId: uid, tier: 'free', clientMessageId: `ai_msg_${i}`, message: `Live Q ${i}`, rewardNonce: intent.rewardNonce });
        await aiLedger.commitQuota({ userId: uid, reservationId: resv.reservationId, providerName: 'groq', tier: 'FREE' });
    }
    await assert.rejects(() => aiLedger.createRewardIntent({ userId: uid, clientMessageId: 'ai_msg_3', message: 'Live Q 3' }), /limit/i);

    // 4. Exhaust 5 Local Bible Answers (MUST succeed independently even though Live AI is 0/2!)
    for (let i = 1; i <= 5; i++) {
        const intent = await locLedger.createRewardIntent({ userId: uid, answerId: `QA_ITEM_${i}`, isPro: false });
        assert.ok(intent.rewardNonce.startsWith('loc_'));
        const ver = await ssv.verifyCallback({ originalUrl: signUrl(intent.rewardNonce, `tx_loc_${i}`), query: { user_id: uid, custom_data: intent.rewardNonce, ad_unit: '3035696483', transaction_id: `tx_loc_${i}`, reward_amount: '1', reward_item: 'unlock', timestamp: String(now), key_id: '9999' } });
        assert.strictEqual(ver.valid, true);
        assert.strictEqual(ver.reward.purpose, 'local_answer');
        const rec = await locLedger.recordVerifiedSsvReward(ver.reward);
        assert.strictEqual(rec.accepted, true);
    }
    // 6th new local answer MUST be blocked (5/5 exhausted)
    await assert.rejects(() => locLedger.createRewardIntent({ userId: uid, answerId: 'QA_ITEM_6', isPro: false }), /5\/5|limit/i);
    // Re-opening previously unlocked local answer MUST require NO ad
    const reopened = await locLedger.createRewardIntent({ userId: uid, answerId: 'QA_ITEM_1', isPro: false });
    assert.strictEqual(reopened.adRequired, false);
    assert.strictEqual(reopened.alreadyUnlocked, true);

    // Replay protection
    const replay = await locLedger.recordVerifiedSsvReward({ nonce: 'loc_fake', userId: uid, transactionId: 'tx_loc_1', verifiedAt: now });
    assert.strictEqual(replay.accepted, false);

    // 5. Exhaust 3 Stories independently
    for (let i = 1; i <= 3; i++) {
        const intent = await strLedger.createRewardIntent({ userId: uid, storyId: `ST_TEST_00${i}`, isPro: false });
        assert.ok(intent.rewardNonce.startsWith('str_'));
        const ver = await ssv.verifyCallback({ originalUrl: signUrl(intent.rewardNonce, `tx_str_${i}`), query: { user_id: uid, custom_data: intent.rewardNonce, ad_unit: '3035696483', transaction_id: `tx_str_${i}`, reward_amount: '1', reward_item: 'unlock', timestamp: String(now), key_id: '9999' } });
        assert.strictEqual(ver.valid, true);
        assert.strictEqual(ver.reward.purpose, 'story_unlock');
        const rec = await strLedger.recordVerifiedSsvReward(ver.reward);
        assert.strictEqual(rec.accepted, true);
    }
    await assert.rejects(() => strLedger.createRewardIntent({ userId: uid, storyId: 'ST_TEST_004', isPro: false }), /limit/i);

    // Total rewarded unlocks used = 2 + 5 + 3 = 10
    const qAi = await aiLedger.getQuotaStatus({ userId: uid, tier: 'free' });
    const qLoc = await locLedger.getQuota({ userId: uid, isPro: false });
    const qStr = await strLedger.getQuota({ userId: uid, isPro: false });
    assert.strictEqual(qAi.used + qLoc.used + qStr.used, 10);

    // 6. Pro users: 30 Live AI, unlimited local answers & stories, zero ads
    const pLoc = await locLedger.createRewardIntent({ userId: 'pro_user', answerId: 'QA_PRO_1', isPro: true });
    const pStr = await strLedger.createRewardIntent({ userId: 'pro_user', storyId: 'ST_PRO_001', isPro: true });
    assert.strictEqual(pLoc.adRequired, false);
    assert.strictEqual(pStr.adRequired, false);
    const pAi = await aiLedger.getQuotaStatus({ userId: 'pro_user', tier: 'PRO' });
    assert.strictEqual(pAi.limit, 30);

    // 7. Reset at 00:00 UTC preserves previously unlocked local answers
    now = Date.UTC(2026, 11, 26, 0, 0, 1);
    const qLocNextDay = await locLedger.getQuota({ userId: uid, isPro: false });
    assert.strictEqual(qLocNextDay.remaining, 5);
    const stillOwned = await locLedger.createRewardIntent({ userId: uid, answerId: 'QA_ITEM_1', isPro: false });
    assert.strictEqual(stillOwned.alreadyUnlocked, true);

    // 8. Account deletion cleans user doc and retains anti-replay hash
    const del = await locLedger.deleteUserData(uid);
    assert.strictEqual(del.deletedUserDoc, true);
    assert.ok(del.preservedTxHashes >= 5);

    console.log('TEST_THREE_QUOTAS_ALL_PASSED (AI=2/2, Local=5/5, Stories=3/3, Max=10, Pro=30/unlim)');
}

main().catch((err) => {
    console.error('TEST_THREE_QUOTAS_FAILED:', err);
    process.exit(1);
});

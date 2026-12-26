#!/usr/bin/env node
/**
 * Isolated backend unit tests for Bible Stories monetization, SSV purpose separation,
 * replay protection, concurrency safety, UTC reset, Pro expiry, and account deletion.
 */

const assert = require('assert');
const { StoryEntitlementService } = require('./services/storyEntitlementService');
const { DailyQuotaService } = require('./services/dailyQuotaService');

async function run() {
    let now = Date.UTC(2026, 11, 24, 10, 0, 0);
    const clock = () => now;
    const stories = new StoryEntitlementService({ freeDailyLimit: 3, mode: 'memory', clock });
    const aiQuota = new DailyQuotaService({ freeDailyLimit: 3, proDailyLimit: 30, mode: 'memory', clock });

    // 1. Free user starts with 3/3 story unlocks independent of AI quota
    const q0 = await stories.getQuota({ userId: 'u_free', isPro: false });
    assert.strictEqual(q0.remaining, 3);
    assert.strictEqual(q0.used, 0);

    // 2. Unlock 3 distinct stories via verified SSV rewards
    const intent1 = await stories.createRewardIntent({ userId: 'u_free', storyId: 'ST_GEN_001', isPro: false });
    assert.ok(intent1.rewardNonce.startsWith('str_'), 'Story nonce must start with str_');
    assert.strictEqual(intent1.purpose, 'story_unlock');

    // Wrong purpose (`rwd_` / `ai_answer`) MUST be rejected by story ledger
    const wrongPurpose = await stories.recordVerifiedSsvReward({
        nonce: 'rwd_fake123',
        purpose: 'ai_answer',
        userId: 'u_free',
        transactionId: 'tx_wrong'
    });
    assert.strictEqual(wrongPurpose.accepted, false);

    // Verify SSV 1 + duplicate callback idempotency
    const v1 = await stories.recordVerifiedSsvReward({
        nonce: intent1.rewardNonce,
        purpose: 'story_unlock',
        userId: 'u_free',
        transactionId: 'tx_story_1'
    });
    assert.strictEqual(v1.accepted, true);
    assert.strictEqual(v1.duplicate, false);

    const v1Dup = await stories.recordVerifiedSsvReward({
        nonce: intent1.rewardNonce,
        purpose: 'story_unlock',
        userId: 'u_free',
        transactionId: 'tx_story_1'
    });
    assert.strictEqual(v1Dup.accepted, true);
    assert.strictEqual(v1Dup.duplicate, true);

    // AI quota must remain COMPLETELY untouched (3/3!)
    const aiAfterStory = await aiQuota.getQuotaStatus({ userId: 'u_free', tier: 'free' });
    assert.strictEqual(aiAfterStory.remaining, 3);

    // 3. Re-requesting already unlocked story returns alreadyUnlocked=true, adRequired=false
    const reopen = await stories.createRewardIntent({ userId: 'u_free', storyId: 'ST_GEN_001', isPro: false });
    assert.strictEqual(reopen.adRequired, false);
    assert.strictEqual(reopen.alreadyUnlocked, true);

    // 4. Unlock stories 2 and 3; verify replay rejection
    const i2 = await stories.createRewardIntent({ userId: 'u_free', storyId: 'ST_GEN_004', isPro: false });
    // Replaying tx_story_1 for a different reward intent MUST fail
    const replay = await stories.recordVerifiedSsvReward({
        nonce: i2.rewardNonce,
        purpose: 'story_unlock',
        userId: 'u_free',
        transactionId: 'tx_story_1'
    });
    assert.strictEqual(replay.accepted, false);
    assert.strictEqual(replay.errorCode, 'SSV_TRANSACTION_REPLAYED');

    // Wrong user binding MUST fail
    const wrongUser = await stories.recordVerifiedSsvReward({
        nonce: i2.rewardNonce,
        purpose: 'story_unlock',
        userId: 'u_attacker',
        transactionId: 'tx_story_2'
    });
    assert.strictEqual(wrongUser.accepted, false);

    assert.strictEqual((await stories.recordVerifiedSsvReward({
        nonce: i2.rewardNonce,
        purpose: 'story_unlock',
        userId: 'u_free',
        transactionId: 'tx_story_2'
    })).accepted, true);

    const i3 = await stories.createRewardIntent({ userId: 'u_free', storyId: 'ST_1SA_003', isPro: false });
    // Test cancel/release BEFORE earning reward frees the slot safely without granting ownership
    const released = await stories.releaseRewardIntent({ userId: 'u_free', nonce: i3.rewardNonce });
    assert.strictEqual(released.released, true);
    const qAfterRelease = await stories.getQuota({ userId: 'u_free', isPro: false });
    assert.strictEqual(qAfterRelease.remaining, 1);

    const i3Retry = await stories.createRewardIntent({ userId: 'u_free', storyId: 'ST_1SA_003', isPro: false });
    assert.strictEqual((await stories.recordVerifiedSsvReward({
        nonce: i3Retry.rewardNonce,
        purpose: 'story_unlock',
        userId: 'u_free',
        transactionId: 'tx_story_3'
    })).accepted, true);

    // 5. 4th new story on same UTC day MUST be blocked (429 STORY_DAILY_LIMIT_REACHED)
    let fourthBlocked = false;
    try {
        await stories.createRewardIntent({ userId: 'u_free', storyId: 'ST_DAN_001', isPro: false });
    } catch (err) {
        fourthBlocked = err.statusCode === 429 && err.errorCode === 'STORY_DAILY_LIMIT_REACHED';
    }
    assert.strictEqual(fourthBlocked, true, '4th new story unlock must be blocked');

    // 6. Midnight UTC reset restores 3/3 daily unlocks while keeping permanent ownership!
    now = Date.UTC(2026, 11, 25, 0, 1, 0);
    const entNextDay = await stories.getEntitlements({ userId: 'u_free', isPro: false });
    assert.strictEqual(entNextDay.quota.remaining, 3);
    assert.deepStrictEqual(entNextDay.unlockedStoryIds.sort(), ['ST_1SA_003', 'ST_GEN_001', 'ST_GEN_004']);

    // 7. Concurrent reservations cannot exceed 3/day
    const concResults = await Promise.allSettled([
        stories.createRewardIntent({ userId: 'u_conc', storyId: 'ST_GEN_001', isPro: false }),
        stories.createRewardIntent({ userId: 'u_conc', storyId: 'ST_GEN_002', isPro: false }),
        stories.createRewardIntent({ userId: 'u_conc', storyId: 'ST_GEN_003', isPro: false }),
        stories.createRewardIntent({ userId: 'u_conc', storyId: 'ST_GEN_004', isPro: false }),
        stories.createRewardIntent({ userId: 'u_conc', storyId: 'ST_GEN_005', isPro: false })
    ]);
    const okCount = concResults.filter((r) => r.status === 'fulfilled').length;
    assert.strictEqual(okCount, 3, 'Only 3 concurrent story reservations allowed');

    // 8. Pro user gets unlimited access without ads and does NOT gain permanent ownership on expiry
    const proIntent = await stories.createRewardIntent({ userId: 'u_pro', storyId: 'ST_LUK_006', isPro: true });
    assert.strictEqual(proIntent.adRequired, false);
    const afterExpiry = await stories.getEntitlements({ userId: 'u_pro', isPro: false });
    assert.strictEqual(afterExpiry.unlockedStoryIds.length, 0, 'Temporary Pro access must NOT convert to permanent ownership');

    // 9. Account deletion removes user data & retains anti-replay tombstone
    const del = await stories.deleteUserData('u_free');
    assert.strictEqual(del.deletedUser, true);
    assert.ok(del.antiReplayHashesRetained >= 3);
    const afterDel = await stories.getEntitlements({ userId: 'u_free', isPro: false });
    assert.strictEqual(afterDel.unlockedStoryIds.length, 0);

    // Replaying a pre-deletion txId MUST still fail!
    const freshIntent = await stories.createRewardIntent({ userId: 'u_free', storyId: 'ST_GEN_001', isPro: false });
    const postDelReplay = await stories.recordVerifiedSsvReward({
        nonce: freshIntent.rewardNonce,
        purpose: 'story_unlock',
        userId: 'u_free',
        transactionId: 'tx_story_1'
    });
    assert.strictEqual(postDelReplay.accepted, false);
    assert.strictEqual(postDelReplay.errorCode, 'SSV_TRANSACTION_REPLAYED');

    console.log('ALL_STORY_MONETIZATION_TESTS_PASSED (9 groups)');
}

run().catch((err) => {
    console.error('STORY_TEST_FAILED:', err);
    process.exit(1);
});

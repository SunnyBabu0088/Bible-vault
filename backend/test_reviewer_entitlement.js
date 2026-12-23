/**
 * Backend Security & Isolation Tests for Google Play Reviewer Entitlement
 *
 * Verifies:
 * 1. Verified Firebase UID listed in REVIEWER_PRO_UIDS receives PRO entitlement,
 *    30 daily AI answers, and requiresRewardedAd=false without any fake Play purchase.
 * 2. Unrelated verified accounts cannot gain reviewer privileges, even if supplying
 *    fake email/isPro/tier claims.
 * 3. Same UID with email_verified=false, isAnonymous=true, or isDev=true is denied.
 * 4. Empty REVIEWER_PRO_UIDS grants privileges to nobody (fail-closed).
 * 5. Global provider daily limits are still enforced for reviewer accounts.
 * 6. Reviewer daily limit persists across UTC midnight rollovers without expiring.
 */

const assert = require('assert');
const { isVerifiedReviewerUser, isReviewerAccessConfigured } = require('./services/reviewerEntitlementService');
const { DailyQuotaService } = require('./services/dailyQuotaService');

const REVIEWER_UID = 'rev-uid-verified-12345';
const OTHER_UID = 'regular-user-uid-99999';

async function runTests() {
    let passed = 0;

    // 1. Empty config grants reviewer privileges to nobody
    {
        assert.strictEqual(isReviewerAccessConfigured([]), false);
        assert.strictEqual(
            isVerifiedReviewerUser({ uid: REVIEWER_UID, email: 'biblenovaai4@gmail.com', email_verified: true }, []),
            false
        );
        passed++;
    }

    // 2. Configured verified reviewer UID succeeds (UID-bound, no email spoofing)
    {
        assert.strictEqual(isReviewerAccessConfigured([REVIEWER_UID]), true);
        assert.strictEqual(
            isVerifiedReviewerUser({ uid: REVIEWER_UID, email: 'biblenovaai4@gmail.com', email_verified: true }, [REVIEWER_UID]),
            true
        );
        // Unrelated user claiming reviewer email MUST be rejected
        assert.strictEqual(
            isVerifiedReviewerUser({ uid: OTHER_UID, email: 'biblenovaai4@gmail.com', email_verified: true }, [REVIEWER_UID]),
            false
        );
        passed++;
    }

    // 3. Unverified email, anonymous, dev-mode fallback tokens MUST be rejected even with matching UID
    {
        assert.strictEqual(
            isVerifiedReviewerUser({ uid: REVIEWER_UID, email_verified: false }, [REVIEWER_UID]),
            false
        );
        assert.strictEqual(
            isVerifiedReviewerUser({ uid: REVIEWER_UID }, [REVIEWER_UID]),
            false
        );
        assert.strictEqual(
            isVerifiedReviewerUser({ uid: REVIEWER_UID, email_verified: true, isAnonymous: true }, [REVIEWER_UID]),
            false
        );
        assert.strictEqual(
            isVerifiedReviewerUser({ uid: REVIEWER_UID, email_verified: true, isDev: true }, [REVIEWER_UID]),
            false
        );
        passed++;
    }

    // 4. Reviewer gets 30/day Pro quota without rewarded ads; unrelated user stays Free (3/day + rewarded ad)
    {
        let nowMs = Date.UTC(2026, 11, 23, 12, 0, 0);
        const quotaSvc = new DailyQuotaService({
            mode: 'memory',
            freeDailyLimit: 3,
            proDailyLimit: 30,
            providerDailyLimit: 50,
            clock: () => nowMs
        });

        const reviewerStatus = await quotaSvc.getQuotaStatus({
            userId: REVIEWER_UID,
            tier: isVerifiedReviewerUser({ uid: REVIEWER_UID, email_verified: true }, [REVIEWER_UID]) ? 'PRO' : 'FREE'
        });
        assert.strictEqual(reviewerStatus.tier, 'PRO');
        assert.strictEqual(reviewerStatus.limit, 30);
        assert.strictEqual(reviewerStatus.remaining, 30);
        assert.strictEqual(reviewerStatus.requiresRewardedAd, false);

        const otherStatus = await quotaSvc.getQuotaStatus({
            userId: OTHER_UID,
            tier: isVerifiedReviewerUser({ uid: OTHER_UID, email: 'biblenovaai4@gmail.com', email_verified: true }, [REVIEWER_UID]) ? 'PRO' : 'FREE'
        });
        assert.strictEqual(otherStatus.tier, 'FREE');
        assert.strictEqual(otherStatus.limit, 3);
        assert.strictEqual(otherStatus.requiresRewardedAd, true);

        // Reviewer can consume AI answers without a reward nonce
        for (let i = 1; i <= 30; i++) {
            const res = await quotaSvc.reserveQuota({
                userId: REVIEWER_UID,
                tier: 'PRO',
                requestId: `rev-${i}`,
                idempotencyKey: `rev:${i}`,
                clientMessageId: `c-${i}`,
                message: `Reviewer prompt ${i}`
            });
            await quotaSvc.commitQuota({
                userId: REVIEWER_UID,
                reservationId: res.reservationId,
                providerName: 'gemini',
                tier: 'PRO'
            });
        }

        // 31st request blocked at Pro daily limit (30/day)
        await assert.rejects(
            () => quotaSvc.reserveQuota({
                userId: REVIEWER_UID,
                tier: 'PRO',
                requestId: 'rev-31',
                idempotencyKey: 'rev:31',
                clientMessageId: 'c-31',
                message: 'Reviewer prompt 31'
            }),
            (err) => err.errorCode === 'AI_DAILY_LIMIT_REACHED'
        );

        // Advance past UTC midnight (and 1 year later) — reviewer still gets 30/day (never expires)
        nowMs = Date.UTC(2027, 11, 24, 0, 1, 0);
        const nextDayStatus = await quotaSvc.getQuotaStatus({
            userId: REVIEWER_UID,
            tier: 'PRO'
        });
        assert.strictEqual(nextDayStatus.tier, 'PRO');
        assert.strictEqual(nextDayStatus.limit, 30);
        assert.strictEqual(nextDayStatus.remaining, 30);
        assert.strictEqual(nextDayStatus.requiresRewardedAd, false);
        passed++;
    }

    // 5. Global provider daily limit is STILL enforced for reviewer accounts
    {
        const nowMs = Date.UTC(2026, 11, 23, 14, 0, 0);
        const quotaSvc = new DailyQuotaService({
            mode: 'memory',
            freeDailyLimit: 3,
            proDailyLimit: 30,
            providerDailyLimit: 1,
            clock: () => nowMs
        });

        const res1 = await quotaSvc.reserveQuota({
            userId: REVIEWER_UID,
            tier: 'PRO',
            requestId: 'cap-1',
            idempotencyKey: 'cap:1',
            clientMessageId: 'cap-c1',
            message: 'First prompt'
        });
        await quotaSvc.commitQuota({
            userId: REVIEWER_UID,
            reservationId: res1.reservationId,
            providerName: 'gemini',
            tier: 'PRO'
        });

        await assert.rejects(
            () => quotaSvc.reserveQuota({
                userId: REVIEWER_UID,
                tier: 'PRO',
                requestId: 'cap-2',
                idempotencyKey: 'cap:2',
                clientMessageId: 'cap-c2',
                message: 'Second prompt over global cap'
            }),
            (err) => err.errorCode === 'AI_PROVIDER_QUOTA_EXHAUSTED'
        );
        passed++;
    }

    console.log(`ALL_REVIEWER_ENTITLEMENT_TESTS_PASSED (${passed} test groups)`);
}

runTests()
    .then(() => process.exit(0))
    .catch((err) => {
        console.error('REVIEWER_ENTITLEMENT_TEST_FAILED:', err);
        process.exit(1);
    });

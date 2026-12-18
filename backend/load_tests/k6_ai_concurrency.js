import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

const aiTotalLatency = new Trend('ai_chat_latency_ms');
const aiSuccessRate = new Rate('ai_success_rate');
const aiCacheHitRate = new Rate('ai_cache_hit_rate');
const aiRateLimitedRate = new Rate('ai_rate_limited_rate');
const aiQueueTimeoutRate = new Rate('ai_queue_timeout_rate');

export const options = {
    stages: [
        // Stage 1: 10 Concurrent Users (within provider concurrency cap)
        { duration: '10s', target: 10 },
        { duration: '20s', target: 10 },
        // Stage 2: 25 Concurrent Users (testing concurrency queue)
        { duration: '10s', target: 25 },
        { duration: '20s', target: 25 },
        // Stage 3: 50 Concurrent Users (testing queue depth & cache offloading)
        { duration: '10s', target: 50 },
        { duration: '20s', target: 50 },
        // Stage 4: 100 Concurrent Users (stressing queue and rate limiter)
        { duration: '15s', target: 100 },
        { duration: '25s', target: 100 },
        // Ramp down
        { duration: '10s', target: 0 }
    ],
    thresholds: {
        'ai_chat_latency_ms': ['p(95)<15000'],
        'ai_success_rate': ['rate>0.70'] // At high concurrency, excess requests safely receive 429
    }
};

const BASE_URL = __ENV.TARGET_URL || 'http://127.0.0.1:3000';

const COMMON_QUESTIONS = [
    'Explain John 3:16',
    'What does the Bible teach about love in 1 Corinthians 13:4?',
    'Explain Psalm 23:1 The Lord is my shepherd',
    'What is faith according to Hebrews 11:1?',
    'Meaning of Romans 8:28'
];

export default function () {
    const vuId = __VU;
    const iterId = __ITER;
    const clientIp = `10.0.${Math.floor(vuId / 250)}.${(vuId % 250) + 1}`;
    const userUid = `vu-ai-user-${vuId}`;

    // 60% deterministic / common questions (simulating real community reading), 40% unique
    const isCommon = (iterId % 5) < 3;
    const question = isCommon 
        ? COMMON_QUESTIONS[vuId % COMMON_QUESTIONS.length]
        : `Personal Bible study question from user ${vuId} on chapter ${(iterId % 28) + 1}`;

    const payload = JSON.stringify({
        conversationId: `conv-vu-${vuId}`,
        message: question,
        clientMessageId: `msg-${vuId}-${iterId}-${Date.now()}`
    });

    const headers = {
        'Content-Type': 'application/json',
        'X-Forwarded-For': clientIp,
        'x-mock-user-id': userUid,
        'Authorization': `Bearer dev-token-${userUid}`,
        'x-request-id': `k6-ai-${vuId}-${iterId}-${Date.now().toString(36)}`
    };

    const res = http.post(`${BASE_URL}/api/v1/chat`, payload, {
        headers,
        timeout: '35s'
    });

    aiTotalLatency.add(res.timings.duration);

    if (res.status === 200) {
        aiSuccessRate.add(1);
        aiRateLimitedRate.add(0);
        aiQueueTimeoutRate.add(0);

        try {
            const body = JSON.parse(res.body);
            if (body.cacheHit === true) {
                aiCacheHitRate.add(1);
            } else {
                aiCacheHitRate.add(0);
            }
        } catch (e) {
            aiCacheHitRate.add(0);
        }
    } else if (res.status === 429) {
        aiSuccessRate.add(0);
        aiRateLimitedRate.add(1);
        aiQueueTimeoutRate.add(0);
    } else if (res.status === 504) {
        aiSuccessRate.add(0);
        aiRateLimitedRate.add(0);
        aiQueueTimeoutRate.add(1);
    } else {
        aiSuccessRate.add(0);
        aiRateLimitedRate.add(0);
        aiQueueTimeoutRate.add(0);
    }

    check(res, {
        'response is 200 or 429/504 handled': (r) => [200, 429, 504].includes(r.status),
        'server never crashes (not 500)': (r) => r.status !== 500
    });

    // Realistic user reading/pause before next query
    sleep(1.0);
}

import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

// Custom Detailed Latency Trends
const authLatency = new Trend('latency_auth_ms');
const chapterLoadLatency = new Trend('latency_chapter_load_ms');
const englishSearchLatency = new Trend('latency_english_search_ms');
const teluguSearchLatency = new Trend('latency_telugu_search_ms');
const parallelReadingLatency = new Trend('latency_parallel_reading_ms');
const aiChatLatency = new Trend('latency_ai_chat_ms');
const vaultLatency = new Trend('latency_vault_sync_ms');
const billingVerifyLatency = new Trend('latency_billing_verify_ms');
const backupRestoreLatency = new Trend('latency_backup_restore_ms');

// Quality & Rate Metrics
const customErrorRate = new Rate('custom_error_rate');
const customTimeoutRate = new Rate('custom_timeout_rate');
const aiSuccessRate = new Rate('ai_success_rate');
const billingSuccessRate = new Rate('billing_verify_success_rate');
const totalWorkflowRequests = new Counter('total_workflow_requests');

export const options = {
    stages: [
        // Stage 1: 10 Concurrent Users
        { duration: '8s', target: 10 },
        { duration: '12s', target: 10 },
        // Stage 2: 25 Concurrent Users
        { duration: '8s', target: 25 },
        { duration: '12s', target: 25 },
        // Stage 3: 50 Concurrent Users
        { duration: '10s', target: 50 },
        { duration: '15s', target: 50 },
        // Stage 4: 100 Concurrent Users (Full Production Target)
        { duration: '12s', target: 100 },
        { duration: '20s', target: 100 },
        // Stage 5: 150 Concurrent Users (Stress / Peak Load)
        { duration: '12s', target: 150 },
        { duration: '15s', target: 150 },
        // Ramp down
        { duration: '8s', target: 0 }
    ],
    thresholds: {
        'http_req_failed': ['rate<0.02'],                // Overall failed HTTP requests < 2%
        'http_req_duration': ['p(95)<1500', 'p(99)<3000'], // p95 < 1.5s under peak 150 concurrency
        'custom_error_rate': ['rate<0.02'],
        'latency_chapter_load_ms': ['p(95)<350'],        // Fast scripture loading
        'latency_billing_verify_ms': ['p(95)<300'],      // Instant subscription verification
        'billing_verify_success_rate': ['rate>0.99']     // 100% billing verification reliability
    }
};

const BASE_URL = __ENV.TARGET_URL || 'http://127.0.0.1:3000';

const COMMON_SCRIPTURES = [
    'Genesis 1:1',
    'John 3:16',
    'Romans 8:28',
    'Psalm 23:1',
    '1 Corinthians 13:4',
    'Matthew 5:3',
    'Proverbs 3:5'
];

const TELUGU_SCRIPTURES = [
    'John 1:1',
    'Genesis 1:1',
    'Romans 8:1',
    'Psalm 23:1'
];

const COMMON_AI_QUESTIONS = [
    'Explain John 3:16',
    'What does the Bible teach about love in 1 Corinthians 13:4?',
    'Explain Psalm 23:1 The Lord is my shepherd',
    'What is faith according to Hebrews 11:1?',
    'Meaning of Romans 8:28'
];

const SUBSCRIPTION_PLANS = [
    'biblenova_pro_monthly',
    'biblenova_pro_six_months',
    'biblenova_pro_yearly',
    'biblenova_pro_1m',
    'biblenova_pro_6m',
    'biblenova_pro_12m'
];

export default function () {
    const vuId = __VU;
    const iterId = __ITER;
    const clientIp = `10.0.${Math.floor(vuId / 250)}.${(vuId % 250) + 1}`;
    const userUid = `vu-prod-user-${vuId}`;

    const headers = {
        'Content-Type': 'application/json',
        'X-Forwarded-For': clientIp,
        'x-mock-user-id': userUid,
        'Authorization': `Bearer dev-token-${userUid}`,
        'x-request-id': `k6-${vuId}-${iterId}-${Date.now().toString(36)}`
    };

    // ── 1. Authentication & Session Validation ─────────────────────────────
    const authRes = http.get(`${BASE_URL}/api/auth`, { headers, timeout: '10s' });
    authLatency.add(authRes.timings.duration);
    totalWorkflowRequests.add(1);
    const authOk = check(authRes, {
        'auth status 200': (r) => r.status === 200,
        'auth valid': (r) => {
            try { return JSON.parse(r.body).success === true; } catch (e) { return false; }
        }
    });
    customErrorRate.add(!authOk);

    // ── 2. Bible Chapter & Verse Loading (English & Telugu) ─────────────────
    const engRef = COMMON_SCRIPTURES[vuId % COMMON_SCRIPTURES.length];
    const engRes = http.get(`${BASE_URL}/api/bible/read?ref=${encodeURIComponent(engRef)}&lang=en`, { headers, timeout: '10s' });
    chapterLoadLatency.add(engRes.timings.duration);
    totalWorkflowRequests.add(1);
    const engOk = check(engRes, {
        'english chapter status 200': (r) => r.status === 200,
        'english chapter has verses': (r) => {
            try { return JSON.parse(r.body).count > 0; } catch (e) { return false; }
        }
    });
    customErrorRate.add(!engOk);

    const telRef = TELUGU_SCRIPTURES[vuId % TELUGU_SCRIPTURES.length];
    const telRes = http.get(`${BASE_URL}/api/bible/read?ref=${encodeURIComponent(telRef)}&lang=te`, { headers, timeout: '10s' });
    chapterLoadLatency.add(telRes.timings.duration);
    totalWorkflowRequests.add(1);
    const telOk = check(telRes, {
        'telugu chapter status 200': (r) => r.status === 200,
        'telugu chapter has verses': (r) => {
            try { return JSON.parse(r.body).count > 0; } catch (e) { return false; }
        }
    });
    customErrorRate.add(!telOk);

    // ── 3. Telugu and English Scripture Search ──────────────────────────────
    const searchQueriesEn = ['love', 'peace', 'grace', 'light', 'faith'];
    const queryEn = searchQueriesEn[iterId % searchQueriesEn.length];
    const searchEnRes = http.get(`${BASE_URL}/api/bible/search?q=${queryEn}&lang=en&limit=5`, { headers, timeout: '10s' });
    englishSearchLatency.add(searchEnRes.timings.duration);
    totalWorkflowRequests.add(1);
    const searchEnOk = check(searchEnRes, {
        'english search status 200': (r) => r.status === 200,
        'english search results array': (r) => {
            try { return JSON.parse(r.body).results !== undefined; } catch (e) { return false; }
        }
    });
    customErrorRate.add(!searchEnOk);

    // Telugu keyword: ప్రేమ (love) or దేవుడు (God)
    const teluguKeywords = ['ప్రేమ', 'దేవుడు', 'శాంతి', 'వెలుగు'];
    const queryTe = teluguKeywords[iterId % teluguKeywords.length];
    const searchTeRes = http.get(`${BASE_URL}/api/bible/search?q=${encodeURIComponent(queryTe)}&lang=te&limit=5`, { headers, timeout: '10s' });
    teluguSearchLatency.add(searchTeRes.timings.duration);
    totalWorkflowRequests.add(1);
    const searchTeOk = check(searchTeRes, {
        'telugu search status 200': (r) => r.status === 200,
        'telugu search results array': (r) => {
            try { return JSON.parse(r.body).results !== undefined; } catch (e) { return false; }
        }
    });
    customErrorRate.add(!searchTeOk);

    // ── 4. Parallel Bible Reading Simulation ────────────────────────────────
    const parallelRes = http.get(`${BASE_URL}/api/bible/read?book=JHN&chapter=1&lang=en`, { headers, timeout: '10s' });
    parallelReadingLatency.add(parallelRes.timings.duration);
    totalWorkflowRequests.add(1);
    const parallelOk = check(parallelRes, {
        'parallel reading status 200': (r) => r.status === 200,
        'parallel verses returned': (r) => {
            try { return JSON.parse(r.body).count > 0; } catch (e) { return false; }
        }
    });
    customErrorRate.add(!parallelOk);

    // ── 5. Notes, Highlights and Bookmarks Sync ──────────────────────────────
    const notesRes = http.get(`${BASE_URL}/api/notes`, { headers, timeout: '10s' });
    const bkmkRes = http.get(`${BASE_URL}/api/bookmarks`, { headers, timeout: '10s' });
    const vaultRes = http.get(`${BASE_URL}/api/vault`, { headers, timeout: '10s' });
    vaultLatency.add(notesRes.timings.duration + bkmkRes.timings.duration + vaultRes.timings.duration);
    totalWorkflowRequests.add(3);
    const vaultOk = check(vaultRes, {
        'vault sync status 200': (r) => r.status === 200
    });
    customErrorRate.add(!vaultOk);

    // ── 6. Google Play Subscription Verification (1M, 6M, 12M Plans) ────────
    const chosenPlan = SUBSCRIPTION_PLANS[vuId % SUBSCRIPTION_PLANS.length];
    const verifyPayload = JSON.stringify({
        purchaseToken: `token-play-store-${vuId}-${iterId}`,
        productId: chosenPlan,
        packageName: 'com.biblevault.app'
    });
    const billingRes = http.post(`${BASE_URL}/api/v1/billing/verify`, verifyPayload, { headers, timeout: '10s' });
    billingVerifyLatency.add(billingRes.timings.duration);
    totalWorkflowRequests.add(1);
    const billingOk = check(billingRes, {
        'billing verify status 200': (r) => r.status === 200,
        'billing verified is true': (r) => {
            try { return JSON.parse(r.body).verified === true && JSON.parse(r.body).isPro === true; } catch (e) { return false; }
        }
    });
    billingSuccessRate.add(billingOk);
    customErrorRate.add(!billingOk);

    // ── 7. Manual Backup & Restore Flow ─────────────────────────────────────
    const backupExportRes = http.post(`${BASE_URL}/api/v1/backup/export`, JSON.stringify({ userId: userUid }), { headers, timeout: '10s' });
    const backupRestoreRes = http.post(`${BASE_URL}/api/v1/backup/restore`, JSON.stringify({ items: [{ id: '1', type: 'bookmark' }] }), { headers, timeout: '10s' });
    backupRestoreLatency.add(backupExportRes.timings.duration + backupRestoreRes.timings.duration);
    totalWorkflowRequests.add(2);
    const backupOk = check(backupExportRes, {
        'backup export status 200': (r) => r.status === 200
    }) && check(backupRestoreRes, {
        'backup restore status 200': (r) => r.status === 200
    });
    customErrorRate.add(!backupOk);

    // ── 8. AI Assistant Chat (Bounded Concurrency & Cache Verification) ─────
    // Executed every few iterations per user to model realistic pacing
    if (iterId % 2 === 0) {
        const isCommon = (iterId % 4) < 3;
        const aiQuestion = isCommon
            ? COMMON_AI_QUESTIONS[vuId % COMMON_AI_QUESTIONS.length]
            : `Explain verse context for study group ${vuId} question ${iterId}`;

        const aiPayload = JSON.stringify({
            conversationId: `conv-user-${vuId}`,
            message: aiQuestion,
            clientMessageId: `msg-${vuId}-${iterId}-${Date.now()}`
        });

        const aiRes = http.post(`${BASE_URL}/api/v1/chat`, aiPayload, { headers, timeout: '35s' });
        aiChatLatency.add(aiRes.timings.duration);
        totalWorkflowRequests.add(1);

        const aiOk = check(aiRes, {
            'ai status is 200 or gracefully queued (429/504)': (r) => [200, 429, 504].includes(r.status),
            'ai never returns 500 error': (r) => r.status !== 500
        });
        if (aiRes.status === 200) {
            aiSuccessRate.add(1);
        } else if ([429, 504].includes(aiRes.status)) {
            aiSuccessRate.add(0);
        } else {
            customErrorRate.add(1);
        }
    }

    sleep(0.3); // Pacing between user interactions
}

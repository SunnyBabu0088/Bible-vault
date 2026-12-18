import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

// Custom Metrics
const readLatency = new Trend('read_latency_ms');
const authLatency = new Trend('auth_latency_ms');
const profileLatency = new Trend('profile_latency_ms');
const vaultLatency = new Trend('vault_latency_ms');
const bibleLookupLatency = new Trend('bible_lookup_latency_ms');
const errorRate = new Rate('custom_error_rate');
const requestCounter = new Counter('total_workflow_requests');

export const options = {
    stages: [
        // Stage 1: 50 Concurrent Users
        { duration: '10s', target: 50 },
        { duration: '20s', target: 50 },
        // Stage 2: 100 Concurrent Users
        { duration: '10s', target: 100 },
        { duration: '20s', target: 100 },
        // Stage 3: 250 Concurrent Users
        { duration: '15s', target: 250 },
        { duration: '25s', target: 250 },
        // Stage 4: 500 Concurrent Users
        { duration: '15s', target: 500 },
        { duration: '25s', target: 500 },
        // Stage 5: 1,000 Concurrent Users
        { duration: '20s', target: 1000 },
        { duration: '35s', target: 1000 },
        // Ramp down
        { duration: '15s', target: 0 }
    ],
    thresholds: {
        'http_req_failed': ['rate<0.01'],         // Less than 1% failed requests overall
        'http_req_duration': ['p(95)<500', 'p(99)<1000'], // p95 < 500ms, p99 < 1s
        'custom_error_rate': ['rate<0.01'],
        'read_latency_ms': ['p(95)<300'],
        'auth_latency_ms': ['p(95)<300'],
        'vault_latency_ms': ['p(95)<300']
    }
};

const BASE_URL = __ENV.TARGET_URL || 'http://127.0.0.1:3000';

export default function () {
    const vuId = __VU;
    const iterId = __ITER;
    const clientIp = `10.0.${Math.floor(vuId / 250)}.${(vuId % 250) + 1}`;
    const userUid = `vu-user-${vuId}`;

    const headers = {
        'Content-Type': 'application/json',
        'X-Forwarded-For': clientIp,
        'x-mock-user-id': userUid,
        'Authorization': `Bearer dev-token-${userUid}`,
        'x-request-id': `k6-${vuId}-${iterId}-${Date.now().toString(36)}`
    };

    // ── 1. App Launch / Health & Readiness Probe ─────────────────────────
    const readyRes = http.get(`${BASE_URL}/ready`, { headers, timeout: '10s' });
    readLatency.add(readyRes.timings.duration);
    requestCounter.add(1);
    const readyOk = check(readyRes, {
        'ready status is 200': (r) => r.status === 200,
        'ready backend true': (r) => {
            try { return JSON.parse(r.body).backend === true; } catch (e) { return false; }
        }
    });
    errorRate.add(!readyOk);

    sleep(0.05);

    // ── 2. Authenticate / Handshake ──────────────────────────────────────
    const authRes = http.get(`${BASE_URL}/api/auth`, { headers, timeout: '10s' });
    authLatency.add(authRes.timings.duration);
    requestCounter.add(1);
    const authOk = check(authRes, {
        'auth status is 200': (r) => r.status === 200,
        'auth authenticated': (r) => {
            try { return JSON.parse(r.body).success === true; } catch (e) { return false; }
        }
    });
    errorRate.add(!authOk);

    sleep(0.05);

    // ── 3. Profile Fetch ─────────────────────────────────────────────────
    const profileRes = http.get(`${BASE_URL}/api/profile`, { headers, timeout: '10s' });
    profileLatency.add(profileRes.timings.duration);
    requestCounter.add(1);
    const profileOk = check(profileRes, {
        'profile status is 200': (r) => r.status === 200,
        'profile returns userId': (r) => {
            try { return JSON.parse(r.body).userId !== undefined; } catch (e) { return false; }
        }
    });
    errorRate.add(!profileOk);

    sleep(0.05);

    // ── 4. Bookmarks / Vault Sync ─────────────────────────────────────────
    const vaultRes = http.get(`${BASE_URL}/api/vault`, { headers, timeout: '10s' });
    vaultLatency.add(vaultRes.timings.duration);
    requestCounter.add(1);
    const vaultOk = check(vaultRes, {
        'vault status is 200': (r) => r.status === 200,
        'vault success is true': (r) => {
            try { return JSON.parse(r.body).success === true; } catch (e) { return false; }
        }
    });
    errorRate.add(!vaultOk);

    sleep(0.05);

    // ── 5. Bible Reading (Scripture Passage Retrieval) ───────────────────
    const scriptures = ['John 3:16', 'Romans 8:28', 'Psalm 23:1', 'Genesis 1:1', '1 Corinthians 13:4'];
    const selectedRef = scriptures[vuId % scriptures.length];
    const readRes = http.get(`${BASE_URL}/api/bible/read?ref=${encodeURIComponent(selectedRef)}&lang=en`, { headers, timeout: '10s' });
    readLatency.add(readRes.timings.duration);
    requestCounter.add(1);
    const readOk = check(readRes, {
        'read status is 200': (r) => r.status === 200,
        'read returns verses': (r) => {
            try { return JSON.parse(r.body).count > 0; } catch (e) { return false; }
        }
    });
    errorRate.add(!readOk);

    sleep(0.05);

    // ── 6. Bible Keyword Search ──────────────────────────────────────────
    const searchQueries = ['love', 'faith', 'peace', 'light', 'grace'];
    const query = searchQueries[iterId % searchQueries.length];
    const searchRes = http.get(`${BASE_URL}/api/bible/search?q=${query}&limit=5`, { headers, timeout: '10s' });
    bibleLookupLatency.add(searchRes.timings.duration);
    requestCounter.add(1);
    const searchOk = check(searchRes, {
        'search status is 200': (r) => r.status === 200,
        'search returns results': (r) => {
            try { return JSON.parse(r.body).success === true; } catch (e) { return false; }
        }
    });
    errorRate.add(!searchOk);

    sleep(0.1);
}

/**
 * Focused Production Billing & Package Verification Tests
 * Validates:
 * 1. Canonical package name matches Android applicationId ('com.biblevault.app') even if env is misconfigured.
 * 2. Missing GOOGLE_PLAY_SERVICE_ACCOUNT_KEY returns HTTP 503 BILLING_VERIFICATION_UNAVAILABLE (never grants Pro).
 * 3. Package mismatch returns HTTP 403 PACKAGE_MISMATCH.
 * 4. GooglePlayBillingService constructs AndroidPublisher v3 URLs exclusively for com.biblevault.app
 *    and keeps CANCELED subscriptions entitled only until expiryTimeMillis.
 */

const assert = require('assert');
const http = require('http');

process.env.GOOGLE_PLAY_PACKAGE_NAME = 'com.biblenova.ai';
process.env.SILENT_LOGS = 'true';

const { config } = require('./config');
// Ensure test runs auth middleware deterministically regardless of local .env settings
config.requireAuth = false;
config.requireAppCheck = false;
process.env.REQUIRE_AUTH = 'false';

const googlePlayBillingService = require('./services/googlePlayBillingService');
const { app } = require('./server');

function postJson(port, urlPath, body) {
    return new Promise((resolve, reject) => {
        const payload = JSON.stringify(body);
        const req = http.request(
            {
                hostname: '127.0.0.1',
                port,
                path: urlPath,
                method: 'POST',
                headers: {
                    'Content-Type': 'application/json',
                    'Content-Length': Buffer.byteLength(payload)
                }
            },
            (res) => {
                let raw = '';
                res.on('data', (chunk) => { raw += chunk; });
                res.on('end', () => {
                    try {
                        resolve({ status: res.statusCode, body: JSON.parse(raw) });
                    } catch (err) {
                        reject(new Error(`Invalid JSON from ${urlPath} (${res.statusCode}): ${raw}`));
                    }
                });
            }
        );
        req.on('error', reject);
        req.write(payload);
        req.end();
    });
}

async function runTests() {
    let passed = 0;

    // 1. Canonical package enforcement despite stale GOOGLE_PLAY_PACKAGE_NAME='com.biblenova.ai'
    assert.strictEqual(config.googlePlayPackageName, 'com.biblevault.app');
    assert.strictEqual(googlePlayBillingService.expectedPackageName, 'com.biblevault.app');
    passed++;

    // 2. HTTP server endpoint checks for both /api/v1/billing/verify and /api/billing/verify
    const server = http.createServer(app);
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address();

    try {
        for (const endpoint of ['/api/v1/billing/verify', '/api/billing/verify']) {
            // Missing service account credentials MUST fail closed with 503 and isPro=false
            const res = await postJson(port, endpoint, {
                purchaseToken: 'valid-looking-token-123456',
                productId: 'biblenova_pro_monthly',
                packageName: 'com.biblevault.app'
            });
            assert.strictEqual(res.status, 503, `${endpoint} must return 503 when service account is missing`);
            assert.strictEqual(res.body.success, false);
            assert.strictEqual(res.body.verified, false);
            assert.strictEqual(res.body.isPro, false);
            assert.strictEqual(res.body.entitlement, 'none');
            assert.strictEqual(res.body.packageName, 'com.biblevault.app');
            assert.strictEqual(res.body.errorCode, 'BILLING_VERIFICATION_UNAVAILABLE');
            passed++;

            // Wrong package name MUST be rejected with 403
            const mismatch = await postJson(port, endpoint, {
                purchaseToken: 'valid-looking-token-123456',
                productId: 'biblenova_pro_monthly',
                packageName: 'com.biblenova.ai'
            });
            assert.strictEqual(mismatch.status, 403, `${endpoint} must reject mismatched packageName`);
            assert.strictEqual(mismatch.body.isPro, false);
            assert.strictEqual(mismatch.body.errorCode, 'PACKAGE_MISMATCH');
            passed++;
        }

        // 2b. /api/ai/chat must NOT grant priority AI or bypass Free SSV gate when service account credentials are missing
        const origEnqueue = require('./server').aiQueue.enqueue;
        const origSsvConfigured = require('./server').admobSsvService.isConfigured.bind(require('./server').admobSsvService);
        const origReserve = require('./server').dailyQuotaService.reserveQuota.bind(require('./server').dailyQuotaService);
        const origCommit = require('./server').dailyQuotaService.commitQuota.bind(require('./server').dailyQuotaService);
        let capturedPriority = null;
        let capturedTier = null;
        require('./server').aiQueue.enqueue = async (opts) => {
            capturedPriority = opts.priority;
            return {
                status: 200,
                body: { id: 'm1', reply: 'Test reply', references: [], provider: 'test', cacheHit: false }
            };
        };
        try {
            // Without SSV configured, fake Pro token MUST fail closed with 503 REWARD_VERIFICATION_UNAVAILABLE
            const unverifiedRes = await postJson(port, '/api/ai/chat', {
                conversationId: 'c1',
                message: 'Explain John 3:16',
                isPro: true,
                tier: 'PRO',
                proPurchaseToken: 'fake-pro-token-123456',
                proProductId: 'biblenova_pro_monthly'
            });
            assert.strictEqual(unverifiedRes.status, 503, 'Fake Pro must NOT bypass Free SSV gate when Play & SSV credentials are missing');
            assert.strictEqual(unverifiedRes.body.errorCode, 'REWARD_VERIFICATION_UNAVAILABLE');
            passed++;

            // Even with a stubbed reward reservation, fake Pro flags & token MUST resolve strictly to FREE tier
            require('./server').dailyQuotaService.reserveQuota = async (args) => {
                capturedTier = args.tier;
                return {
                    alreadyCompleted: false,
                    reservationId: 'stub-res-1',
                    tier: args.tier,
                    quota: { tier: args.tier, limit: 3, used: 0, reserved: 1, remaining: 2 }
                };
            };
            require('./server').dailyQuotaService.commitQuota = async () => ({
                tier: 'FREE', limit: 3, used: 1, reserved: 0, remaining: 2
            });
            const chatRes = await postJson(port, '/api/ai/chat', {
                conversationId: 'c1',
                message: 'Explain John 3:16',
                isPro: true,
                tier: 'PRO',
                proPurchaseToken: 'fake-pro-token-123456',
                proProductId: 'biblenova_pro_monthly'
            });
            assert.strictEqual(chatRes.status, 200);
            assert.strictEqual(capturedTier, 'FREE', 'Client-supplied Pro flags must never override verified tier');
            assert.strictEqual(capturedPriority, false, 'Priority AI must fail closed when Google Play credentials are missing');
            assert.strictEqual(chatRes.body.priorityProcessed, false);
            assert.strictEqual(chatRes.body.quota.limit, 3);
            passed++;
        } finally {
            require('./server').aiQueue.enqueue = origEnqueue;
            require('./server').admobSsvService.isConfigured = origSsvConfigured;
            require('./server').dailyQuotaService.reserveQuota = origReserve;
            require('./server').dailyQuotaService.commitQuota = origCommit;
        }

        // 3. Mocked AndroidPublisher URL check to verify package name passed to Google Play API
        const originalConfigured = googlePlayBillingService.isConfigured;
        const originalGetAccessToken = googlePlayBillingService.getAccessToken.bind(googlePlayBillingService);
        const originalFetch = global.fetch;
        const capturedUrls = [];

        try {
            googlePlayBillingService.isConfigured = true;
            googlePlayBillingService.getAccessToken = async () => 'mock-access-token';
            global.fetch = async (url) => {
                capturedUrls.push(String(url));
                return {
                    ok: true,
                    json: async () => ({
                        subscriptionState: 'SUBSCRIPTION_STATE_CANCELED',
                        acknowledgementState: 'ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED',
                        lineItems: [
                            {
                                productId: 'biblenova_pro_yearly',
                                expiryTime: new Date(Date.now() + 86400000).toISOString(),
                                autoRenewingPlan: { autoRenewEnabled: false }
                            }
                        ]
                    })
                };
            };

            const mismatchDirect = await googlePlayBillingService.verifySubscriptionV2('com.biblenova.ai', 'tok-123');
            assert.strictEqual(mismatchDirect.verified, false);
            assert.strictEqual(mismatchDirect.isPro, false);
            assert.strictEqual(mismatchDirect.errorCode, 'PACKAGE_MISMATCH');
            assert.strictEqual(capturedUrls.length, 0);
            passed++;

            const validRes = await postJson(port, '/api/v1/billing/verify', {
                purchaseToken: 'tok-live-check-123456',
                productId: 'biblenova_pro_yearly',
                packageName: 'com.biblevault.app'
            });
            assert.strictEqual(validRes.status, 200);
            assert.strictEqual(validRes.body.verified, true);
            assert.strictEqual(validRes.body.isPro, true);
            assert.strictEqual(validRes.body.isCanceled, true);
            assert.strictEqual(validRes.body.autoRenewing, false);
            assert.strictEqual(validRes.body.packageName, 'com.biblevault.app');
            assert.strictEqual(capturedUrls.length, 1);
            assert.ok(
                capturedUrls[0].includes('/applications/com.biblevault.app/purchases/subscriptionsv2/tokens/'),
                `Expected com.biblevault.app in Google Play API URL, got: ${capturedUrls[0]}`
            );
            passed++;
        } finally {
            googlePlayBillingService.isConfigured = originalConfigured;
            googlePlayBillingService.getAccessToken = originalGetAccessToken;
            global.fetch = originalFetch;
        }
    } finally {
        await new Promise((resolve) => server.close(resolve));
    }

    console.log(`ALL_BACKEND_BILLING_SECURITY_TESTS_PASSED (${passed} assertions)`);
}

runTests()
    .then(() => process.exit(0))
    .catch((err) => {
        console.error('TEST_FAILED:', err);
        process.exit(1);
    });

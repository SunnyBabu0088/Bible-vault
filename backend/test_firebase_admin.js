/**
 * Regression tests for Firebase Admin SDK v14 modular initialization,
 * Secret File (`FIREBASE_SERVICE_ACCOUNT_PATH`) & inline JSON loading,
 * Firebase Auth token verification, Firestore initialization, and
 * strict fail-closed handling when QUOTA_STORE=firestore is unavailable.
 *
 * Uses ONLY ephemeral synthetic RSA test keys generated in-memory — zero real credentials.
 */

const assert = require('assert');
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');

process.env.SILENT_LOGS = 'true';

const { getApps, deleteApp } = require('firebase-admin/app');
const { getAuth } = require('firebase-admin/auth');
const { getFirestore } = require('firebase-admin/firestore');
const { DailyQuotaService, QuotaError } = require('./services/dailyQuotaService');

function makeSyntheticServiceAccount(projectId = 'biblenova-ai') {
    const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
    const privatePem = privateKey.export({ type: 'pkcs8', format: 'pem' });
    return {
        type: 'service_account',
        project_id: projectId,
        private_key_id: 'synthetic-test-key-id',
        private_key: privatePem,
        client_email: `firebase-adminsdk-test@${projectId}.iam.gserviceaccount.com`,
        client_id: '123456789012345678901',
        auth_uri: 'https://accounts.google.com/o/oauth2/auth',
        token_uri: 'https://oauth2.googleapis.com/token'
    };
}

async function clearApps() {
    for (const app of getApps()) {
        await deleteApp(app);
    }
}

async function runTests() {
    let passed = 0;

    // 1. Initialize via FIREBASE_SERVICE_ACCOUNT_PATH (Render Secret File simulation)
    {
        const tmpFile = path.join(os.tmpdir(), `bn-synthetic-sa-${Date.now()}.json`);
        const prevPath = process.env.FIREBASE_SERVICE_ACCOUNT_PATH;
        const prevJson = process.env.FIREBASE_SERVICE_ACCOUNT_JSON;
        const prevKey = process.env.FIREBASE_SERVICE_ACCOUNT_KEY;
        const prevProject = process.env.FIREBASE_PROJECT_ID;
        try {
            await clearApps();
            fs.writeFileSync(tmpFile, JSON.stringify(makeSyntheticServiceAccount('biblenova-ai')), 'utf8');
            delete process.env.FIREBASE_SERVICE_ACCOUNT_JSON;
            delete process.env.FIREBASE_SERVICE_ACCOUNT_KEY;
            process.env.FIREBASE_SERVICE_ACCOUNT_PATH = tmpFile;
            process.env.FIREBASE_PROJECT_ID = 'biblenova-ai';

            delete require.cache[require.resolve('./middleware/auth')];
            const authMod = require('./middleware/auth');
            assert.strictEqual(authMod.isFirebaseInitialized(), true, 'Must initialize from FIREBASE_SERVICE_ACCOUNT_PATH using firebase-admin v14 modular cert()');
            const app = authMod.getFirebaseApp();
            assert.ok(app, 'Firebase app instance must be returned');
            assert.strictEqual(app.options.projectId, 'biblenova-ai');

            // Verify Auth & Firestore modular instances construct cleanly
            const authInstance = getAuth(app);
            assert.strictEqual(typeof authInstance.verifyIdToken, 'function');
            const db = getFirestore(app);
            assert.strictEqual(typeof db.collection, 'function');
            assert.strictEqual(typeof db.runTransaction, 'function');

            // Malformed bearer token must fail with 401 AI_AUTH_ERROR (never crash or accept)
            let statusSent = null;
            let bodySent = null;
            const req = { headers: { authorization: 'Bearer not-a-valid-jwt' }, requestId: 'test-jwt' };
            const res = {
                status(code) { statusSent = code; return this; },
                json(payload) { bodySent = payload; return this; }
            };
            await authMod.authenticateFirebaseToken(req, res, () => {
                throw new Error('next() must NOT be called for invalid JWT');
            });
            assert.strictEqual(statusSent, 401);
            assert.strictEqual(bodySent.errorCode, 'AI_AUTH_ERROR');
            passed++;
        } finally {
            if (fs.existsSync(tmpFile)) fs.unlinkSync(tmpFile);
            if (prevPath === undefined) delete process.env.FIREBASE_SERVICE_ACCOUNT_PATH; else process.env.FIREBASE_SERVICE_ACCOUNT_PATH = prevPath;
            if (prevJson === undefined) delete process.env.FIREBASE_SERVICE_ACCOUNT_JSON; else process.env.FIREBASE_SERVICE_ACCOUNT_JSON = prevJson;
            if (prevKey === undefined) delete process.env.FIREBASE_SERVICE_ACCOUNT_KEY; else process.env.FIREBASE_SERVICE_ACCOUNT_KEY = prevKey;
            if (prevProject === undefined) delete process.env.FIREBASE_PROJECT_ID; else process.env.FIREBASE_PROJECT_ID = prevProject;
            await clearApps();
        }
    }

    // 2. Initialize via inline FIREBASE_SERVICE_ACCOUNT_JSON
    {
        const prevPath = process.env.FIREBASE_SERVICE_ACCOUNT_PATH;
        const prevJson = process.env.FIREBASE_SERVICE_ACCOUNT_JSON;
        const prevProject = process.env.FIREBASE_PROJECT_ID;
        try {
            await clearApps();
            delete process.env.FIREBASE_SERVICE_ACCOUNT_PATH;
            process.env.FIREBASE_SERVICE_ACCOUNT_JSON = JSON.stringify(makeSyntheticServiceAccount('biblenova-ai'));
            process.env.FIREBASE_PROJECT_ID = 'biblenova-ai';

            delete require.cache[require.resolve('./middleware/auth')];
            const authMod = require('./middleware/auth');
            assert.strictEqual(authMod.isFirebaseInitialized(), true);
            assert.strictEqual(authMod.getFirebaseApp().options.projectId, 'biblenova-ai');
            passed++;
        } finally {
            if (prevPath === undefined) delete process.env.FIREBASE_SERVICE_ACCOUNT_PATH; else process.env.FIREBASE_SERVICE_ACCOUNT_PATH = prevPath;
            if (prevJson === undefined) delete process.env.FIREBASE_SERVICE_ACCOUNT_JSON; else process.env.FIREBASE_SERVICE_ACCOUNT_JSON = prevJson;
            if (prevProject === undefined) delete process.env.FIREBASE_PROJECT_ID; else process.env.FIREBASE_PROJECT_ID = prevProject;
            await clearApps();
        }
    }

    // 3. Missing secret file must NOT crash process, must stay uninitialized with safe error message
    {
        const prevPath = process.env.FIREBASE_SERVICE_ACCOUNT_PATH;
        try {
            await clearApps();
            process.env.FIREBASE_SERVICE_ACCOUNT_PATH = '/nonexistent/path/service-account.json';
            delete require.cache[require.resolve('./middleware/auth')];
            const authMod = require('./middleware/auth');
            assert.strictEqual(authMod.isFirebaseInitialized(), false);
            assert.ok(authMod.getFirebaseInitError().includes('not found'));
            passed++;
        } finally {
            if (prevPath === undefined) delete process.env.FIREBASE_SERVICE_ACCOUNT_PATH; else process.env.FIREBASE_SERVICE_ACCOUNT_PATH = prevPath;
            await clearApps();
        }
    }

    // 4. Explicit QUOTA_STORE=firestore unavailable mode MUST fail closed (503 QUOTA_STORE_UNAVAILABLE) — never fall back to local JSON
    {
        const svc = new DailyQuotaService({ mode: 'unavailable' });
        await assert.rejects(
            () => svc.getQuotaStatus({ userId: 'u1', tier: 'FREE' }),
            (e) => e instanceof QuotaError && e.statusCode === 503 && e.errorCode === 'QUOTA_STORE_UNAVAILABLE'
        );
        await assert.rejects(
            () => svc.reserveQuota({ userId: 'u1', tier: 'PRO', requestId: 'r1', message: 'Hi' }),
            (e) => e instanceof QuotaError && e.statusCode === 503 && e.errorCode === 'QUOTA_STORE_UNAVAILABLE'
        );
        passed++;
    }

    console.log(`ALL_FIREBASE_ADMIN_TESTS_PASSED (${passed} test groups)`);
}

runTests()
    .then(() => process.exit(0))
    .catch((err) => {
        console.error('FIREBASE_ADMIN_TEST_FAILED:', err);
        process.exit(1);
    });

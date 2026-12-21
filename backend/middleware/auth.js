/**
 * Firebase Authentication & Firebase App Check (Play Integrity) Middleware
 * 
 * Complies with:
 * - Play Integrity & Firebase App Check for production Android apps
 * - Server-side Firebase ID token verification
 * - Never trusts client-supplied user IDs without verification
 * - Graceful fallback in development/test environments
 */

const admin = require('firebase-admin');
const { config } = require('../config');

let firebaseInitialized = false;

function initFirebase() {
    if (firebaseInitialized) return;

    try {
        const apps = Array.isArray(admin.apps) ? admin.apps : [];
        if (apps.length === 0) {
            const serviceAccountPath = process.env.FIREBASE_SERVICE_ACCOUNT_PATH;
            const serviceAccountJson = process.env.FIREBASE_SERVICE_ACCOUNT_JSON || process.env.FIREBASE_SERVICE_ACCOUNT_KEY;
            const projectId = process.env.FIREBASE_PROJECT_ID;

            if (serviceAccountJson && serviceAccountJson.trim().startsWith('{')) {
                const serviceAccount = JSON.parse(serviceAccountJson);
                admin.initializeApp({
                    credential: admin.credential.cert(serviceAccount),
                    projectId: serviceAccount.project_id || projectId
                });
                firebaseInitialized = true;
                console.log('[Firebase] Initialized with inline Service Account credentials');
            } else if (serviceAccountPath) {
                const serviceAccount = require(serviceAccountPath);
                admin.initializeApp({
                    credential: admin.credential.cert(serviceAccount),
                    projectId: serviceAccount.project_id || projectId
                });
                firebaseInitialized = true;
                console.log('[Firebase] Initialized with Service Account');
            } else if (projectId) {
                admin.initializeApp({
                    projectId: projectId
                });
                firebaseInitialized = true;
                console.log(`[Firebase] Initialized with Project ID: ${projectId}`);
            } else {
                console.log('[Firebase] No Service Account or Project ID configured. Running in DEV mode (Auth & AppCheck relaxed).');
            }
        } else {
            firebaseInitialized = true;
        }
    } catch (e) {
        console.warn('[Firebase] Initialization warning:', e.message);
    }
}

initFirebase();

/**
 * Firebase ID Token Authentication Middleware
 */
async function authenticateFirebaseToken(req, res, next) {
    const authHeader = req.headers.authorization;
    const requireAuth = process.env.REQUIRE_AUTH === 'true';

    if (!authHeader || !authHeader.startsWith('Bearer ')) {
        if (requireAuth) {
            return res.status(401).json({
                success: false,
                errorCode: 'AI_AUTH_ERROR',
                message: 'Please sign in again.'
            });
        }
        // Dev fallback: generate or use anonymous/dev identity
        req.user = {
            uid: req.headers['x-mock-user-id'] || 'dev-user-local',
            isAnonymous: true
        };
        req.userId = req.user.uid;
        return next();
    }

    const token = authHeader.split('Bearer ')[1].trim();

    if (!firebaseInitialized) {
        if (requireAuth) {
            return res.status(503).json({
                success: false,
                errorCode: 'AI_CONFIGURATION_ERROR',
                message: 'Authentication service is not configured on backend.'
            });
        }
        // Dev mode without Firebase Admin credentials
        req.user = { uid: 'dev-authenticated-user', isDev: true };
        req.userId = req.user.uid;
        return next();
    }

    try {
        const decodedToken = await admin.auth().verifyIdToken(token);
        req.user = decodedToken;
        req.userId = decodedToken.uid;
        next();
    } catch (err) {
        console.warn(`[Auth] [${req.requestId}] Token verification failed: ${err.message}`);
        return res.status(401).json({
            success: false,
            errorCode: 'AI_AUTH_ERROR',
            message: 'Please sign in again.'
        });
    }
}

/**
 * Firebase App Check (Play Integrity) Verification Middleware
 */
async function verifyAppCheck(req, res, next) {
    const appCheckToken = req.header('X-Firebase-AppCheck');
    const requireAppCheck = process.env.REQUIRE_APP_CHECK === 'true';

    if (!requireAppCheck) {
        // App check not strictly enforced (e.g. local dev / testing)
        return next();
    }

    if (!appCheckToken) {
        return res.status(401).json({
            success: false,
            errorCode: 'APP_CHECK_REQUIRED',
            message: 'App integrity verification required.'
        });
    }

    if (!firebaseInitialized) {
        console.warn(`[AppCheck] [${req.requestId}] App Check required but Firebase Admin not initialized.`);
        return res.status(503).json({
            success: false,
            errorCode: 'APP_CHECK_UNAVAILABLE',
            message: 'App verification service temporarily unavailable.'
        });
    }

    try {
        const appCheckClaims = await admin.appCheck().verifyToken(appCheckToken);
        req.appCheck = appCheckClaims;
        next();
    } catch (err) {
        console.warn(`[AppCheck] [${req.requestId}] App Check verification failed: ${err.message}`);
        return res.status(403).json({
            success: false,
            errorCode: 'APP_CHECK_INVALID',
            message: 'App integrity verification failed.'
        });
    }
}

/**
 * Delete Firebase User by UID (Google Play Account Deletion compliance)
 */
async function deleteFirebaseUser(uid) {
    if (!firebaseInitialized || !uid) return false;
    try {
        await admin.auth().deleteUser(uid);
        console.log(`[Auth] Successfully deleted Firebase user: ${uid}`);
        return true;
    } catch (e) {
        console.warn(`[Auth] Failed to delete user ${uid}:`, e.message);
        throw e;
    }
}

module.exports = {
    authenticateFirebaseToken,
    verifyAppCheck,
    initFirebase,
    deleteFirebaseUser,
    isFirebaseInitialized: () => firebaseInitialized
};

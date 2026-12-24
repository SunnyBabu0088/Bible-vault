/**
 * Firebase Authentication & Firebase App Check (Play Integrity) Middleware
 * 
 * Complies with:
 * - Play Integrity & Firebase App Check for production Android apps
 * - Server-side Firebase ID token verification
 * - Never trusts client-supplied user IDs without verification
 * - Graceful fallback in development/test environments
 */

const fs = require('fs');
const path = require('path');
const { initializeApp, getApps, getApp, cert } = require('firebase-admin/app');
const { getAuth } = require('firebase-admin/auth');
const { getAppCheck } = require('firebase-admin/app-check');
const { config } = require('../config');

let firebaseInitialized = false;
let firebaseApp = null;
let lastInitError = null;

function validateServiceAccount(serviceAccount) {
    if (!serviceAccount || typeof serviceAccount !== 'object') {
        throw new Error('Service account JSON must be an object.');
    }
    if (!serviceAccount.client_email || !serviceAccount.private_key) {
        throw new Error('Service account JSON is missing client_email or private_key.');
    }
    return serviceAccount;
}

function initFirebase() {
    if (firebaseInitialized && firebaseApp) return true;

    try {
        const existingApps = getApps();
        if (existingApps.length === 0) {
            const serviceAccountPath = (process.env.FIREBASE_SERVICE_ACCOUNT_PATH || '').trim();
            const serviceAccountJson = (process.env.FIREBASE_SERVICE_ACCOUNT_JSON || process.env.FIREBASE_SERVICE_ACCOUNT_KEY || '').trim();
            const projectId = (process.env.FIREBASE_PROJECT_ID || '').trim();

            if (serviceAccountJson && serviceAccountJson.startsWith('{')) {
                const serviceAccount = validateServiceAccount(JSON.parse(serviceAccountJson));
                const resolvedProjectId = projectId || serviceAccount.project_id;
                if (projectId && serviceAccount.project_id && projectId !== serviceAccount.project_id) {
                    console.warn(`[Firebase] Warning: FIREBASE_PROJECT_ID (${projectId}) differs from service account project_id (${serviceAccount.project_id}).`);
                }
                firebaseApp = initializeApp({
                    credential: cert(serviceAccount),
                    projectId: resolvedProjectId
                });
                firebaseInitialized = true;
                lastInitError = null;
                console.log(`[Firebase] Initialized with inline Service Account credentials (project=${resolvedProjectId || 'unknown'})`);
            } else if (serviceAccountPath) {
                const resolvedPath = path.isAbsolute(serviceAccountPath)
                    ? serviceAccountPath
                    : path.resolve(__dirname, '..', serviceAccountPath);
                if (!fs.existsSync(resolvedPath)) {
                    throw new Error(`Service account file not found at configured path: ${resolvedPath}`);
                }
                const raw = fs.readFileSync(resolvedPath, 'utf8');
                const serviceAccount = validateServiceAccount(JSON.parse(raw));
                const resolvedProjectId = projectId || serviceAccount.project_id;
                if (projectId && serviceAccount.project_id && projectId !== serviceAccount.project_id) {
                    console.warn(`[Firebase] Warning: FIREBASE_PROJECT_ID (${projectId}) differs from service account project_id (${serviceAccount.project_id}).`);
                }
                firebaseApp = initializeApp({
                    credential: cert(serviceAccount),
                    projectId: resolvedProjectId
                });
                firebaseInitialized = true;
                lastInitError = null;
                console.log(`[Firebase] Initialized with Service Account file (project=${resolvedProjectId || 'unknown'})`);
            } else if (projectId) {
                firebaseApp = initializeApp({ projectId });
                firebaseInitialized = true;
                lastInitError = null;
                console.log(`[Firebase] Initialized with Project ID only (ADC): ${projectId}`);
            } else {
                lastInitError = null;
                console.log('[Firebase] No Service Account or Project ID configured. Running in DEV mode (Auth & AppCheck relaxed).');
            }
        } else {
            firebaseApp = getApp();
            firebaseInitialized = true;
            lastInitError = null;
        }
    } catch (e) {
        firebaseInitialized = false;
        firebaseApp = null;
        lastInitError = e.message;
        console.warn('[Firebase] Initialization warning:', e.message);
    }

    return firebaseInitialized;
}

initFirebase();

function getFirebaseApp() {
    if (!firebaseInitialized || !firebaseApp) return null;
    return firebaseApp;
}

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

    if (!firebaseInitialized || !firebaseApp) {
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
        const decodedToken = await getAuth(firebaseApp).verifyIdToken(token);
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

    if (!firebaseInitialized || !firebaseApp) {
        console.warn(`[AppCheck] [${req.requestId}] App Check required but Firebase Admin not initialized.`);
        return res.status(503).json({
            success: false,
            errorCode: 'APP_CHECK_UNAVAILABLE',
            message: 'App verification service temporarily unavailable.'
        });
    }

    try {
        const appCheckClaims = await getAppCheck(firebaseApp).verifyToken(appCheckToken);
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
    if (!firebaseInitialized || !firebaseApp || !uid) return false;
    try {
        await getAuth(firebaseApp).deleteUser(uid);
        console.log(`[Auth] Successfully deleted Firebase user: ${uid}`);
        return true;
    } catch (e) {
        // Retry safety: if user was already deleted in a prior attempt, treat as success
        if (e && e.code === 'auth/user-not-found') {
            console.log(`[Auth] Firebase user already absent during retry: ${uid}`);
            return true;
        }
        console.warn(`[Auth] Failed to delete user ${uid}:`, e.message);
        throw e;
    }
}

function isVerifiedAuthenticatedUser(req) {
    return Boolean(
        req &&
        req.user &&
        typeof req.user.uid === 'string' &&
        req.user.uid.trim().length > 0 &&
        !req.user.isDev &&
        !req.user.isAnonymous
    );
}

/**
 * Strict Firebase ID Token Verification Middleware.
 * Always requires a valid, verified Firebase ID token even when global REQUIRE_AUTH=false.
 * Used for sensitive UID-bound records such as age policy and correction requests.
 */
async function requireVerifiedFirebaseUser(req, res, next) {
    const authHeader = req.headers.authorization;
    if (!authHeader || !authHeader.startsWith('Bearer ')) {
        return res.status(401).json({
            success: false,
            errorCode: 'AI_AUTH_ERROR',
            message: 'Please sign in to manage account age settings.'
        });
    }

    const token = authHeader.split('Bearer ')[1].trim();
    if (!token) {
        return res.status(401).json({
            success: false,
            errorCode: 'AI_AUTH_ERROR',
            message: 'Please sign in to manage account age settings.'
        });
    }

    if (!firebaseInitialized || !firebaseApp) {
        return res.status(503).json({
            success: false,
            errorCode: 'AI_CONFIGURATION_ERROR',
            message: 'Authentication service is not configured on backend.'
        });
    }

    try {
        const decodedToken = await getAuth(firebaseApp).verifyIdToken(token);
        if (!decodedToken || !decodedToken.uid) {
            return res.status(401).json({
                success: false,
                errorCode: 'AI_AUTH_ERROR',
                message: 'Please sign in again.'
            });
        }
        req.user = decodedToken;
        req.userId = decodedToken.uid;
        return next();
    } catch (err) {
        console.warn(`[Auth] [${req.requestId}] Strict token verification failed: ${err.message}`);
        return res.status(401).json({
            success: false,
            errorCode: 'AI_AUTH_ERROR',
            message: 'Please sign in again.'
        });
    }
}

module.exports = {
    authenticateFirebaseToken,
    requireVerifiedFirebaseUser,
    isVerifiedAuthenticatedUser,
    verifyAppCheck,
    initFirebase,
    getFirebaseApp,
    deleteFirebaseUser,
    isFirebaseInitialized: () => firebaseInitialized,
    getFirebaseInitError: () => lastInitError
};

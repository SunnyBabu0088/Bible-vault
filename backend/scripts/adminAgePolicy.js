#!/usr/bin/env node
/**
 * Server-Only Administrative Tool: Closed-Testing Verified Adult Eligibility
 *
 * Security rules:
 * - NEVER exposed as an HTTP endpoint.
 * - NEVER approves accounts by email, reviewer status, or self-declared age alone.
 * - Requires non-PII independent verification evidence reference (`--evidence-ref`),
 *   verifier handle (`--by`), and explicit `--confirm-write` before mutating Firestore.
 * - Rejects exact dates of birth (YYYY-MM-DD / DD/MM/YYYY) and raw 12-digit ID numbers.
 * - Atomically keeps `age_policy_requests` and `user_age_policies` synchronized.
 * - Strictly separates AI eligibility from advertising/analytics consent.
 *   (`PLAY_AGE_SIGNALS` never enables ads, analytics, or personalization.)
 * - Keep Firebase Admin service-account credentials OUTSIDE the repository directory.
 *
 * Examples:
 *   node backend/scripts/adminAgePolicy.js pending [--limit 50]
 *   node backend/scripts/adminAgePolicy.js status --uid <FIREBASE_UID>
 *   node backend/scripts/adminAgePolicy.js approve --uid <FIREBASE_UID> --band ADULT_18_PLUS --source ADMIN_MANUAL_REVIEW --evidence-ref closed-test-review-001 --by admin-handle --confirm-write
 *   node backend/scripts/adminAgePolicy.js approve --uid <FIREBASE_UID> --band ADULT_18_PLUS --source ADMIN_MANUAL_REVIEW --evidence-ref closed-test-review-001 --by admin-handle --allow-ads --allow-analytics --confirm-write
 *   node backend/scripts/adminAgePolicy.js reject --uid <FIREBASE_UID> --by admin-handle --reason "Independent age check incomplete" --confirm-write
 *   node backend/scripts/adminAgePolicy.js revoke --uid <FIREBASE_UID> --by admin-handle --reason "Closed testing ended" --confirm-write
 */

const path = require('path');
const { getFirestore } = require('firebase-admin/firestore');
const { initFirebase, getFirebaseApp, isFirebaseInitialized } = require('../middleware/auth');
const { AgePolicyService } = require('../services/agePolicyService');

const REPO_ROOT = path.resolve(__dirname, '..', '..');

function parseArgs(argv) {
    const command = (argv[2] || '').trim().toLowerCase();
    const flags = {};
    for (let i = 3; i < argv.length; i++) {
        const token = argv[i];
        if (!token.startsWith('--')) continue;
        const eqIdx = token.indexOf('=');
        if (eqIdx !== -1) {
            flags[token.slice(2, eqIdx)] = token.slice(eqIdx + 1);
        } else {
            const key = token.slice(2);
            const next = argv[i + 1];
            if (next && !next.startsWith('--')) {
                flags[key] = next;
                i++;
            } else {
                flags[key] = true;
            }
        }
    }
    return { command, flags };
}

function assertExternalCredentialPath() {
    const saPath = (process.env.FIREBASE_SERVICE_ACCOUNT_PATH || process.env.GOOGLE_APPLICATION_CREDENTIALS || '').trim();
    if (!saPath) return;
    const resolved = path.resolve(saPath);
    const repoNormalized = REPO_ROOT.toLowerCase() + path.sep;
    if (resolved.toLowerCase().startsWith(repoNormalized)) {
        console.warn('[adminAgePolicy] WARNING: Credential path is inside the repository directory. Store service-account JSON strictly outside the repo (e.g., %USERPROFILE%\\.biblenova-secrets\\).');
    }
}

async function runCli(argv = process.argv, injectedService = null) {
    const { command, flags } = parseArgs(argv);

    if (!['pending', 'status', 'approve', 'reject', 'revoke'].includes(command)) {
        throw new Error('Usage: adminAgePolicy.js <pending|status|approve|reject|revoke> [--uid <FIREBASE_UID>] [options]');
    }

    const uid = typeof flags.uid === 'string' ? flags.uid.trim() : '';
    if (command !== 'pending') {
        if (!uid) {
            throw new Error('Missing required flag: --uid <FIREBASE_UID> (must be a verified Firebase UID, never an email).');
        }
        if (uid.includes('@')) {
            throw new Error('Refusing email address. Supply the exact verified Firebase Auth UID.');
        }
    }

    let service = injectedService;
    if (!service) {
        if ((command === 'approve' || command === 'reject' || command === 'revoke') && flags['confirm-write'] !== true) {
            throw new Error('Dry-run protection: pass --confirm-write to commit changes to Firestore.');
        }
        assertExternalCredentialPath();
        // Allow GOOGLE_APPLICATION_CREDENTIALS fallback without mutating the repo
        if (!process.env.FIREBASE_SERVICE_ACCOUNT_PATH && process.env.GOOGLE_APPLICATION_CREDENTIALS) {
            process.env.FIREBASE_SERVICE_ACCOUNT_PATH = process.env.GOOGLE_APPLICATION_CREDENTIALS;
        }
        initFirebase();
        if (!isFirebaseInitialized() || !getFirebaseApp()) {
            throw new Error(
                'Firebase Admin SDK is not configured. Set FIREBASE_SERVICE_ACCOUNT_PATH (outside the repo) and FIREBASE_PROJECT_ID=biblenova-ai.'
            );
        }
        service = new AgePolicyService({
            mode: 'firestore',
            firestoreDb: getFirestore(getFirebaseApp())
        });
    }

    if (command === 'pending') {
        const limit = typeof flags.limit === 'string' ? parseInt(flags.limit, 10) : 50;
        const items = await service.listPendingRequests({ limit });
        return { count: items.length, pending: items };
    }

    if (command === 'status') {
        return service.getPolicy(uid);
    }

    if (command === 'approve') {
        const band = typeof flags.band === 'string' ? flags.band.trim().toUpperCase() : '';
        const source = typeof flags.source === 'string' ? flags.source.trim().toUpperCase() : '';
        const evidenceRef = typeof flags['evidence-ref'] === 'string' ? flags['evidence-ref'].trim() : '';
        const verifiedBy = typeof flags.by === 'string' ? flags.by.trim() : '';
        const note = typeof flags.note === 'string' ? flags.note.trim() : '';

        return service.setVerifiedEligibility({
            userId: uid,
            verifiedAgeBand: band,
            verificationSource: source,
            evidenceRef,
            verifiedBy,
            note,
            adConsentEligible: flags['allow-ads'] === true,
            analyticsConsentEligible: flags['allow-analytics'] === true,
            allowPersonalization: flags['allow-personalization'] === true
        });
    }

    if (command === 'reject') {
        const band = typeof flags.band === 'string' ? flags.band.trim().toUpperCase() : 'ADULT_18_PLUS';
        const rejectedBy = typeof flags.by === 'string' ? flags.by.trim() : '';
        const reason = typeof flags.reason === 'string' ? flags.reason.trim() : '';
        return service.rejectCorrectionRequest({
            userId: uid,
            requestedAgeBand: band,
            rejectedBy,
            reason
        });
    }

    // revoke
    const revokedBy = typeof flags.by === 'string' ? flags.by.trim() : '';
    const reason = typeof flags.reason === 'string' ? flags.reason.trim() : '';
    return service.revokeVerifiedEligibility({
        userId: uid,
        revokedBy,
        reason
    });
}

if (require.main === module) {
    require('dotenv').config({ path: path.join(__dirname, '..', '.env'), override: false });
    runCli(process.argv)
        .then((result) => {
            console.log(JSON.stringify(result, null, 2));
        })
        .catch((err) => {
            console.error(`[adminAgePolicy] ERROR: ${err.message}`);
            process.exit(1);
        });
}

module.exports = { runCli, parseArgs };

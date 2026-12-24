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
 * - Strictly separates AI eligibility from advertising/analytics consent.
 *   (`PLAY_AGE_SIGNALS` never enables ads, analytics, or personalization.)
 *
 * Examples:
 *   node backend/scripts/adminAgePolicy.js status --uid <FIREBASE_UID>
 *   node backend/scripts/adminAgePolicy.js approve --uid <FIREBASE_UID> --band ADULT_18_PLUS --source ADMIN_MANUAL_REVIEW --evidence-ref closed-test-review-001 --by admin-handle --confirm-write
 *   node backend/scripts/adminAgePolicy.js approve --uid <FIREBASE_UID> --band ADULT_18_PLUS --source ADMIN_MANUAL_REVIEW --evidence-ref closed-test-review-001 --by admin-handle --allow-ads --allow-analytics --confirm-write
 *   node backend/scripts/adminAgePolicy.js revoke --uid <FIREBASE_UID> --by admin-handle --reason "Closed testing ended" --confirm-write
 */

const path = require('path');
const { getFirestore } = require('firebase-admin/firestore');
const { initFirebase, getFirebaseApp, isFirebaseInitialized } = require('../middleware/auth');
const { AgePolicyService } = require('../services/agePolicyService');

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

async function runCli(argv = process.argv, injectedService = null) {
    const { command, flags } = parseArgs(argv);

    if (!['status', 'approve', 'revoke'].includes(command)) {
        throw new Error('Usage: adminAgePolicy.js <status|approve|revoke> --uid <FIREBASE_UID> [options]');
    }

    const uid = typeof flags.uid === 'string' ? flags.uid.trim() : '';
    if (!uid) {
        throw new Error('Missing required flag: --uid <FIREBASE_UID> (must be a verified Firebase UID, never an email).');
    }
    if (uid.includes('@')) {
        throw new Error('Refusing email address. Supply the exact verified Firebase Auth UID.');
    }

    let service = injectedService;
    if (!service) {
        // Guard against accidental live Firestore writes without explicit confirmation
        if ((command === 'approve' || command === 'revoke') && flags['confirm-write'] !== true) {
            throw new Error('Dry-run protection: pass --confirm-write to commit changes to Firestore.');
        }
        initFirebase();
        if (!isFirebaseInitialized() || !getFirebaseApp()) {
            throw new Error('Firebase Admin SDK is not configured. Set FIREBASE_SERVICE_ACCOUNT_PATH or FIREBASE_PROJECT_ID.');
        }
        service = new AgePolicyService({
            mode: 'firestore',
            firestoreDb: getFirestore(getFirebaseApp())
        });
    }

    if (command === 'status') {
        const policy = await service.getPolicy(uid);
        return policy;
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
    require('dotenv').config({ path: path.join(__dirname, '..', '.env') });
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

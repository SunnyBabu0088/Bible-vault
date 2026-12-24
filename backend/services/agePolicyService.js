/**
 * Server-Side Age Policy & Eligibility Service (Firestore-backed)
 *
 * Security invariants:
 * - Bound strictly to verified Firebase UID (derived from verified Firebase ID tokens only).
 * - Stores ONLY minimal coarse age-band state (never government ID images or exact DOB).
 * - Strictly separates self-declared age (`declaredAgeBand`) from independently verified
 *   eligibility (`verifiedAgeBand` + `verificationStatus === 'verified'`).
 * - NEVER approves users from email, reviewer status, or self-declared age alone.
 * - Requires non-empty verification evidence reference (`evidenceRef`) and `verifiedBy`
 *   for independent approval; rejects DOB/raw-ID patterns.
 * - Strictly separates AI age eligibility from advertising/analytics consent:
 *   `PLAY_AGE_SIGNALS` data is NEVER permitted for advertising, analytics, or personalization.
 * - Supports approval, revocation, and bounded sanitized audit timestamps.
 * - Fails closed to restricted (`UNKNOWN`) access if missing, unverified, revoked, or unavailable.
 */

const crypto = require('crypto');

const DECLARED_BANDS = new Set(['UNDER_13', 'AGE_13_15', 'AGE_16_17', 'ADULT_18_PLUS']);
const ALL_BANDS = new Set(['UNKNOWN', ...DECLARED_BANDS]);
const VERIFICATION_SOURCES = new Set([
    'NONE',
    'PLAY_AGE_SIGNALS',
    'ADMIN_MANUAL_REVIEW',
    'PARENTAL_CONSENT_VERIFIED'
]);

// Lower rank = more restrictive policy
const BAND_RANK = {
    UNDER_13: 1,
    AGE_13_15: 2,
    AGE_16_17: 3,
    ADULT_18_PLUS: 4
};

const MAX_REASON_LEN = 300;
const MAX_EVIDENCE_REF_LEN = 120;
const MAX_ACTOR_LEN = 80;
const MAX_AUDIT_ENTRIES = 20;

// Reject accidental storage of exact DOBs or raw government ID digit strings
const DOB_PATTERN = /\b(19|20)\d{2}[-/]\d{2}[-/]\d{2}\b|\b\d{2}[-/]\d{2}[-/](19|20)\d{2}\b/;
const RAW_GOV_ID_PATTERN = /\b\d{12}\b|\b\d{3}-\d{2}-\d{4}\b/;

class AgePolicyError extends Error {
    constructor(message, { statusCode = 400, errorCode = 'AGE_POLICY_ERROR' } = {}) {
        super(message);
        this.name = 'AgePolicyError';
        this.statusCode = statusCode;
        this.errorCode = errorCode;
    }
}

function normalizeDeclaredBand(raw) {
    const val = String(raw || '').trim().toUpperCase();
    return DECLARED_BANDS.has(val) ? val : null;
}

function sanitizeText(value, maxLen) {
    if (value === undefined || value === null) return '';
    return String(value).replace(/\0/g, '').trim().slice(0, maxLen);
}

function assertNoSensitiveIdOrDob(text, fieldName) {
    if (!text) return;
    if (DOB_PATTERN.test(text)) {
        throw new AgePolicyError(
            `${fieldName} must not contain an exact date of birth. Store only a non-PII verification reference.`,
            { statusCode: 400, errorCode: 'AGE_PII_NOT_ALLOWED' }
        );
    }
    if (RAW_GOV_ID_PATTERN.test(text)) {
        throw new AgePolicyError(
            `${fieldName} must not contain a raw government ID number. Store only a non-PII verification reference.`,
            { statusCode: 400, errorCode: 'AGE_PII_NOT_ALLOWED' }
        );
    }
}

/**
 * Pure policy resolution invariant:
 * - Self-declared `ADULT_18_PLUS` without independent verification ALWAYS resolves to `UNKNOWN`.
 * - Revoked records ALWAYS drop verified privileges immediately (`effectiveEligibilityBand: 'UNKNOWN'` or minor band).
 * - Verified records still honour a more restrictive self-declaration immediately.
 */
function computeEffectiveEligibilityBand(record) {
    if (!record || typeof record !== 'object') return 'UNKNOWN';

    const declared = ALL_BANDS.has(record.declaredAgeBand) ? record.declaredAgeBand : 'UNKNOWN';
    const verified = DECLARED_BANDS.has(record.verifiedAgeBand) ? record.verifiedAgeBand : null;
    const isVerified = record.verificationStatus === 'verified' && verified !== null;

    if (isVerified) {
        if (DECLARED_BANDS.has(declared) && BAND_RANK[declared] < BAND_RANK[verified]) {
            return declared;
        }
        return verified;
    }

    if (declared === 'UNDER_13' || declared === 'AGE_13_15' || declared === 'AGE_16_17') {
        return declared;
    }
    return 'UNKNOWN';
}

/**
 * Strictly separates AI age eligibility from advertising, analytics, and personalization.
 * Google Play Age Signals data is NEVER used for advertising, analytics, or personalization.
 */
function computeEligibilityFlags(record) {
    const effectiveEligibilityBand = computeEffectiveEligibilityBand(record);
    const source = VERIFICATION_SOURCES.has(record?.verificationSource) ? record.verificationSource : 'NONE';
    const isVerifiedAdult =
        record?.verificationStatus === 'verified' &&
        record?.verifiedAgeBand === 'ADULT_18_PLUS' &&
        effectiveEligibilityBand === 'ADULT_18_PLUS';

    const aiAgeEligible = isVerifiedAdult;

    // Never use PLAY_AGE_SIGNALS for ads, analytics, or personalization
    const fromPlayAgeSignals = source === 'PLAY_AGE_SIGNALS';
    const adAgeEligible = Boolean(isVerifiedAdult && !fromPlayAgeSignals && record?.adConsentEligible === true);
    const analyticsAgeEligible = Boolean(isVerifiedAdult && !fromPlayAgeSignals && record?.analyticsConsentEligible === true);
    const personalizationAllowed = Boolean(adAgeEligible && record?.allowPersonalization === true);

    return {
        effectiveEligibilityBand,
        aiAgeEligible,
        adAgeEligible,
        analyticsAgeEligible,
        personalizationAllowed,
        ageSignalDataUsedForAds: false
    };
}

function appendAuditEntry(existingHistory, entry) {
    const list = Array.isArray(existingHistory) ? existingHistory.slice() : [];
    list.push(entry);
    if (list.length > MAX_AUDIT_ENTRIES) {
        return list.slice(list.length - MAX_AUDIT_ENTRIES);
    }
    return list;
}

function buildDefaultPolicy(userId = null) {
    return {
        uid: userId || null,
        declaredAgeBand: 'UNKNOWN',
        verifiedAgeBand: null,
        verificationStatus: 'unverified',
        verificationSource: 'NONE',
        effectiveEligibilityBand: 'UNKNOWN',
        aiAgeEligible: false,
        adAgeEligible: false,
        analyticsAgeEligible: false,
        personalizationAllowed: false,
        ageSignalDataUsedForAds: false,
        isAgeVerified: false,
        requiresAgeVerification: true,
        correctionCount: 0,
        evidenceRef: null,
        verifiedBy: null,
        revokedBy: null,
        revocationReason: null,
        declaredAtMillis: null,
        verifiedAtMillis: null,
        verifiedAtIso: null,
        revokedAtMillis: null,
        revokedAtIso: null,
        lastUpdatedMillis: null,
        lastUpdatedIso: null,
        auditHistory: [],
        exists: false
    };
}

function sanitizePolicyResponse(record, exists = true) {
    if (!record) return buildDefaultPolicy(null);
    const flags = computeEligibilityFlags(record);
    const isAgeVerified = record.verificationStatus === 'verified' && DECLARED_BANDS.has(record.verifiedAgeBand);
    return {
        uid: record.uid,
        declaredAgeBand: ALL_BANDS.has(record.declaredAgeBand) ? record.declaredAgeBand : 'UNKNOWN',
        verifiedAgeBand: isAgeVerified ? record.verifiedAgeBand : null,
        verificationStatus: record.verificationStatus || 'unverified',
        verificationSource: VERIFICATION_SOURCES.has(record.verificationSource) ? record.verificationSource : 'NONE',
        effectiveEligibilityBand: flags.effectiveEligibilityBand,
        aiAgeEligible: flags.aiAgeEligible,
        adAgeEligible: flags.adAgeEligible,
        analyticsAgeEligible: flags.analyticsAgeEligible,
        personalizationAllowed: flags.personalizationAllowed,
        ageSignalDataUsedForAds: false,
        isAgeVerified,
        requiresAgeVerification: !isAgeVerified,
        correctionCount: Number.isInteger(record.correctionCount) ? record.correctionCount : 0,
        evidenceRef: record.evidenceRef || null,
        verifiedBy: record.verifiedBy || null,
        revokedBy: record.revokedBy || null,
        revocationReason: record.revocationReason || null,
        declaredAtMillis: record.declaredAtMillis || null,
        verifiedAtMillis: isAgeVerified ? (record.verifiedAtMillis || null) : null,
        verifiedAtIso: isAgeVerified ? (record.verifiedAtIso || null) : null,
        revokedAtMillis: record.revokedAtMillis || null,
        revokedAtIso: record.revokedAtIso || null,
        lastUpdatedMillis: record.lastUpdatedMillis || null,
        lastUpdatedIso: record.lastUpdatedIso || null,
        auditHistory: Array.isArray(record.auditHistory) ? record.auditHistory : [],
        exists
    };
}

class AgePolicyService {
    constructor(options = {}) {
        this.mode = options.mode || (options.firestoreDb ? 'firestore' : 'unavailable');
        this.firestoreDb = options.firestoreDb || null;
        this.clock = options.clock || (() => Date.now());
        this.memoryPolicies = new Map();
        this.memoryRequests = new Map();
    }

    assertStoreAvailable() {
        if (this.mode === 'firestore' && this.firestoreDb) return;
        if (this.mode === 'memory') return;
        throw new AgePolicyError(
            'Age policy service is temporarily unavailable. Restricted access remains active.',
            { statusCode: 503, errorCode: 'AGE_POLICY_STORE_UNAVAILABLE' }
        );
    }

    assertAuthenticatedUid(userId) {
        if (!userId || typeof userId !== 'string' || !userId.trim()) {
            throw new AgePolicyError('Authentication is required to access age policy.', {
                statusCode: 401,
                errorCode: 'AI_AUTH_ERROR'
            });
        }
        return userId.trim();
    }

    async getPolicy(userId) {
        const uid = this.assertAuthenticatedUid(userId);
        this.assertStoreAvailable();

        if (this.mode === 'firestore') {
            const snap = await this.firestoreDb.collection('user_age_policies').doc(uid).get();
            if (!snap || !snap.exists) {
                return buildDefaultPolicy(uid);
            }
            return sanitizePolicyResponse(snap.data(), true);
        }

        const record = this.memoryPolicies.get(uid);
        if (!record) return buildDefaultPolicy(uid);
        return sanitizePolicyResponse(record, true);
    }

    async resolveEffectivePolicySafe(userId) {
        if (!userId || typeof userId !== 'string' || !userId.trim()) {
            return { ...buildDefaultPolicy(null), storeUnavailable: false };
        }
        if (this.mode === 'unavailable' || (this.mode === 'firestore' && !this.firestoreDb)) {
            return { ...buildDefaultPolicy(userId.trim()), storeUnavailable: true };
        }
        try {
            const policy = await this.getPolicy(userId.trim());
            return { ...policy, storeUnavailable: false };
        } catch (err) {
            return { ...buildDefaultPolicy(userId.trim()), storeUnavailable: true };
        }
    }

    async setDeclaredAgeBand({ userId, declaredAgeBand }) {
        const uid = this.assertAuthenticatedUid(userId);
        const requested = normalizeDeclaredBand(declaredAgeBand);
        if (!requested) {
            throw new AgePolicyError('Please select a valid age group.', {
                statusCode: 400,
                errorCode: 'AGE_BAND_INVALID'
            });
        }
        this.assertStoreAvailable();

        const nowMs = this.clock();
        const nowIso = new Date(nowMs).toISOString();

        const applyTransition = (existing) => {
            if (!existing || !DECLARED_BANDS.has(existing.declaredAgeBand)) {
                const record = {
                    uid,
                    declaredAgeBand: requested,
                    verifiedAgeBand: existing?.verificationStatus === 'verified' ? existing.verifiedAgeBand : null,
                    verificationStatus: existing?.verificationStatus === 'verified' ? 'verified' : (existing?.verificationStatus || 'unverified'),
                    verificationSource: existing?.verificationStatus === 'verified' ? existing.verificationSource : 'NONE',
                    adConsentEligible: existing?.adConsentEligible === true,
                    analyticsConsentEligible: existing?.analyticsConsentEligible === true,
                    allowPersonalization: existing?.allowPersonalization === true,
                    correctionCount: 0,
                    declaredAtMillis: nowMs,
                    verifiedAtMillis: existing?.verifiedAtMillis || null,
                    verifiedAtIso: existing?.verifiedAtIso || null,
                    lastUpdatedMillis: nowMs,
                    lastUpdatedIso: nowIso,
                    auditHistory: appendAuditEntry(existing?.auditHistory, {
                        action: 'self_declare',
                        band: requested,
                        atIso: nowIso
                    })
                };
                record.effectiveEligibilityBand = computeEffectiveEligibilityBand(record);
                return record;
            }

            if (existing.declaredAgeBand === requested) {
                return existing;
            }

            const currentRank = BAND_RANK[existing.declaredAgeBand];
            const requestedRank = BAND_RANK[requested];
            if (requestedRank > currentRank) {
                throw new AgePolicyError(
                    'Age group cannot be upgraded directly. Submit an age correction request for review.',
                    { statusCode: 403, errorCode: 'AGE_UPGRADE_NOT_ALLOWED' }
                );
            }

            const updated = {
                ...existing,
                uid,
                declaredAgeBand: requested,
                adConsentEligible: requested === 'ADULT_18_PLUS' ? Boolean(existing.adConsentEligible) : false,
                analyticsConsentEligible: requested === 'ADULT_18_PLUS' ? Boolean(existing.analyticsConsentEligible) : false,
                allowPersonalization: requested === 'ADULT_18_PLUS' ? Boolean(existing.allowPersonalization) : false,
                correctionCount: (Number.isInteger(existing.correctionCount) ? existing.correctionCount : 0) + 1,
                lastUpdatedMillis: nowMs,
                lastUpdatedIso: nowIso,
                auditHistory: appendAuditEntry(existing.auditHistory, {
                    action: 'restrictive_correction',
                    band: requested,
                    atIso: nowIso
                })
            };
            updated.effectiveEligibilityBand = computeEffectiveEligibilityBand(updated);
            return updated;
        };

        if (this.mode === 'firestore') {
            const ref = this.firestoreDb.collection('user_age_policies').doc(uid);
            const finalRecord = await this.firestoreDb.runTransaction(async (tx) => {
                const snap = await tx.get(ref);
                const next = applyTransition(snap && snap.exists ? snap.data() : null);
                tx.set(ref, next);
                return next;
            });
            return sanitizePolicyResponse(finalRecord, true);
        }

        const next = applyTransition(this.memoryPolicies.get(uid) || null);
        this.memoryPolicies.set(uid, next);
        return sanitizePolicyResponse(next, true);
    }

    async submitCorrectionRequest({ userId, requestedAgeBand, reason }) {
        const uid = this.assertAuthenticatedUid(userId);
        const requested = normalizeDeclaredBand(requestedAgeBand);
        if (!requested) {
            throw new AgePolicyError('Please select a valid requested age group.', {
                statusCode: 400,
                errorCode: 'AGE_BAND_INVALID'
            });
        }
        this.assertStoreAvailable();

        const cleanReason = sanitizeText(reason, MAX_REASON_LEN);
        assertNoSensitiveIdOrDob(cleanReason, 'reason');

        const requestId = crypto
            .createHash('sha256')
            .update(`${uid}:${requested}`)
            .digest('hex')
            .slice(0, 32);
        const nowMs = this.clock();
        const record = {
            requestId,
            uid,
            requestedAgeBand: requested,
            reason: cleanReason,
            status: 'pending_review',
            createdAtMillis: nowMs,
            createdAtIso: new Date(nowMs).toISOString()
        };

        if (this.mode === 'firestore') {
            const ref = this.firestoreDb.collection('age_policy_requests').doc(requestId);
            await this.firestoreDb.runTransaction(async (tx) => {
                const existing = await tx.get(ref);
                if (existing && existing.exists && existing.data()?.status === 'pending_review') {
                    throw new AgePolicyError('A correction request for this age group is already pending review.', {
                        statusCode: 409,
                        errorCode: 'AGE_CORRECTION_ALREADY_PENDING'
                    });
                }
                tx.set(ref, record);
            });
            return { requestId, status: record.status, createdAtIso: record.createdAtIso };
        }

        const existing = this.memoryRequests.get(requestId);
        if (existing && existing.status === 'pending_review') {
            throw new AgePolicyError('A correction request for this age group is already pending review.', {
                statusCode: 409,
                errorCode: 'AGE_CORRECTION_ALREADY_PENDING'
            });
        }
        this.memoryRequests.set(requestId, record);
        return { requestId, status: record.status, createdAtIso: record.createdAtIso };
    }

    /**
     * TRUSTED SERVER-ONLY method for recording independently verified eligibility.
     * NEVER expose to mobile/web clients. NEVER auto-approve by email or reviewer status.
     * `PLAY_AGE_SIGNALS` data strictly disables ads, analytics, and personalization.
     */
    async setVerifiedEligibility({
        userId,
        verifiedAgeBand,
        verificationSource,
        evidenceRef = '',
        verifiedBy = '',
        note = '',
        adConsentEligible = false,
        analyticsConsentEligible = false,
        allowPersonalization = false
    }) {
        const uid = this.assertAuthenticatedUid(userId);
        const verified = normalizeDeclaredBand(verifiedAgeBand);
        if (!verified) {
            throw new AgePolicyError('Invalid verified age band.', {
                statusCode: 400,
                errorCode: 'AGE_BAND_INVALID'
            });
        }
        if (!VERIFICATION_SOURCES.has(verificationSource) || verificationSource === 'NONE') {
            throw new AgePolicyError('A trusted verification source is required.', {
                statusCode: 400,
                errorCode: 'AGE_VERIFICATION_SOURCE_INVALID'
            });
        }
        const cleanEvidence = sanitizeText(evidenceRef, MAX_EVIDENCE_REF_LEN);
        const cleanActor = sanitizeText(verifiedBy, MAX_ACTOR_LEN);
        const cleanNote = sanitizeText(note, MAX_REASON_LEN);
        if (!cleanEvidence) {
            throw new AgePolicyError(
                'Independent verification evidence reference (evidenceRef) is required before approval.',
                { statusCode: 400, errorCode: 'AGE_EVIDENCE_REQUIRED' }
            );
        }
        if (!cleanActor) {
            throw new AgePolicyError('Verifier identifier (verifiedBy) is required for auditability.', {
                statusCode: 400,
                errorCode: 'AGE_VERIFIER_REQUIRED'
            });
        }
        assertNoSensitiveIdOrDob(cleanEvidence, 'evidenceRef');
        assertNoSensitiveIdOrDob(cleanNote, 'note');

        this.assertStoreAvailable();

        const isPlaySignals = verificationSource === 'PLAY_AGE_SIGNALS';
        const nowMs = this.clock();
        const nowIso = new Date(nowMs).toISOString();

        const applyVerified = (existing) => {
            const base = existing || {
                uid,
                declaredAgeBand: 'UNKNOWN',
                correctionCount: 0,
                declaredAtMillis: null
            };
            const updated = {
                ...base,
                uid,
                verifiedAgeBand: verified,
                verificationStatus: 'verified',
                verificationSource,
                evidenceRef: cleanEvidence,
                verifiedBy: cleanActor,
                revokedBy: null,
                revocationReason: null,
                revokedAtMillis: null,
                revokedAtIso: null,
                // Strict separation: PLAY_AGE_SIGNALS can NEVER authorize ads, analytics, or personalization
                adConsentEligible: !isPlaySignals && verified === 'ADULT_18_PLUS' && Boolean(adConsentEligible),
                analyticsConsentEligible: !isPlaySignals && verified === 'ADULT_18_PLUS' && Boolean(analyticsConsentEligible),
                allowPersonalization: !isPlaySignals && verified === 'ADULT_18_PLUS' && Boolean(adConsentEligible) && Boolean(allowPersonalization),
                verifiedAtMillis: nowMs,
                verifiedAtIso: nowIso,
                lastUpdatedMillis: nowMs,
                lastUpdatedIso: nowIso,
                auditHistory: appendAuditEntry(base.auditHistory, {
                    action: 'verified_approve',
                    band: verified,
                    source: verificationSource,
                    evidenceRef: cleanEvidence,
                    actor: cleanActor,
                    ...(cleanNote ? { note: cleanNote } : {}),
                    atIso: nowIso
                })
            };
            updated.effectiveEligibilityBand = computeEffectiveEligibilityBand(updated);
            return updated;
        };

        if (this.mode === 'firestore') {
            const ref = this.firestoreDb.collection('user_age_policies').doc(uid);
            const finalRecord = await this.firestoreDb.runTransaction(async (tx) => {
                const snap = await tx.get(ref);
                const next = applyVerified(snap && snap.exists ? snap.data() : null);
                tx.set(ref, next);
                return next;
            });
            return sanitizePolicyResponse(finalRecord, true);
        }

        const next = applyVerified(this.memoryPolicies.get(uid) || null);
        this.memoryPolicies.set(uid, next);
        return sanitizePolicyResponse(next, true);
    }

    /**
     * TRUSTED SERVER-ONLY revocation method.
     * Immediately removes verified adult AI, ad, analytics, and personalization eligibility
     * while preserving sanitized audit trail.
     */
    async revokeVerifiedEligibility({ userId, revokedBy = '', reason = '' }) {
        const uid = this.assertAuthenticatedUid(userId);
        const cleanActor = sanitizeText(revokedBy, MAX_ACTOR_LEN);
        const cleanReason = sanitizeText(reason, MAX_REASON_LEN);
        if (!cleanActor) {
            throw new AgePolicyError('Actor identifier (revokedBy) is required to revoke verification.', {
                statusCode: 400,
                errorCode: 'AGE_VERIFIER_REQUIRED'
            });
        }
        if (!cleanReason) {
            throw new AgePolicyError('A revocation reason is required for auditability.', {
                statusCode: 400,
                errorCode: 'AGE_REVOCATION_REASON_REQUIRED'
            });
        }
        assertNoSensitiveIdOrDob(cleanReason, 'reason');

        this.assertStoreAvailable();

        const nowMs = this.clock();
        const nowIso = new Date(nowMs).toISOString();

        const applyRevoke = (existing) => {
            const base = existing || {
                uid,
                declaredAgeBand: 'UNKNOWN',
                correctionCount: 0,
                declaredAtMillis: null
            };
            const updated = {
                ...base,
                uid,
                verifiedAgeBand: null,
                verificationStatus: 'revoked',
                verificationSource: 'NONE',
                adConsentEligible: false,
                analyticsConsentEligible: false,
                allowPersonalization: false,
                revokedBy: cleanActor,
                revocationReason: cleanReason,
                revokedAtMillis: nowMs,
                revokedAtIso: nowIso,
                lastUpdatedMillis: nowMs,
                lastUpdatedIso: nowIso,
                auditHistory: appendAuditEntry(base.auditHistory, {
                    action: 'verified_revoke',
                    actor: cleanActor,
                    reason: cleanReason,
                    atIso: nowIso
                })
            };
            updated.effectiveEligibilityBand = computeEffectiveEligibilityBand(updated);
            return updated;
        };

        if (this.mode === 'firestore') {
            const ref = this.firestoreDb.collection('user_age_policies').doc(uid);
            const finalRecord = await this.firestoreDb.runTransaction(async (tx) => {
                const snap = await tx.get(ref);
                const next = applyRevoke(snap && snap.exists ? snap.data() : null);
                tx.set(ref, next);
                return next;
            });
            return sanitizePolicyResponse(finalRecord, true);
        }

        const next = applyRevoke(this.memoryPolicies.get(uid) || null);
        this.memoryPolicies.set(uid, next);
        return sanitizePolicyResponse(next, true);
    }

    async deleteUserData(userId) {
        const uid = this.assertAuthenticatedUid(userId);
        if (this.mode === 'unavailable') {
            return { deletedAgePolicy: false, deletedCorrectionRequests: 0 };
        }

        if (this.mode === 'firestore' && this.firestoreDb) {
            const policyRef = this.firestoreDb.collection('user_age_policies').doc(uid);
            const snap = await policyRef.get();
            let deletedAgePolicy = false;
            if (snap && snap.exists) {
                await policyRef.delete();
                deletedAgePolicy = true;
            }
            const reqQuery = await this.firestoreDb
                .collection('age_policy_requests')
                .where('uid', '==', uid)
                .get();
            let deletedCorrectionRequests = 0;
            if (reqQuery && reqQuery.docs && reqQuery.docs.length > 0) {
                const batch = this.firestoreDb.batch();
                for (const doc of reqQuery.docs) {
                    batch.delete(doc.ref);
                    deletedCorrectionRequests++;
                }
                await batch.commit();
            }
            return { deletedAgePolicy, deletedCorrectionRequests };
        }

        const deletedAgePolicy = this.memoryPolicies.delete(uid);
        let deletedCorrectionRequests = 0;
        for (const [id, rec] of this.memoryRequests.entries()) {
            if (rec.uid === uid) {
                this.memoryRequests.delete(id);
                deletedCorrectionRequests++;
            }
        }
        return { deletedAgePolicy, deletedCorrectionRequests };
    }
}

module.exports = {
    AgePolicyService,
    AgePolicyError,
    computeEffectiveEligibilityBand,
    computeEligibilityFlags,
    buildDefaultPolicy,
    normalizeDeclaredBand,
    DECLARED_BANDS,
    ALL_BANDS,
    BAND_RANK,
    VERIFICATION_SOURCES
};

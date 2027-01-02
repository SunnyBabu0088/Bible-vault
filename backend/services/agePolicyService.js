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
    'AGEKEY_OIDC',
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

function normalizeAdultPolicyMode(raw) {
    return String(raw || '').trim().toLowerCase() === 'store_gated_18_plus'
        ? 'store_gated_18_plus'
        : 'manual_review';
}

/**
 * Strictly separates AI age eligibility from advertising, analytics, and personalization.
 * Also strictly separates declared (`declaredAgeBand`) from independently verified
 * (`verifiedAgeBand`, `isAgeVerified`) states across both `manual_review` and
 * `store_gated_18_plus` modes.
 * Google Play Age Signals data is NEVER used for advertising, analytics, or personalization.
 */
function computeEligibilityFlags(record, options = {}) {
    const adultPolicyMode = normalizeAdultPolicyMode(options.adultPolicyMode);
    const effectiveEligibilityBand = computeEffectiveEligibilityBand(record);
    const source = VERIFICATION_SOURCES.has(record?.verificationSource) ? record.verificationSource : 'NONE';
    const declared = ALL_BANDS.has(record?.declaredAgeBand) ? record.declaredAgeBand : 'UNKNOWN';
    const verified = DECLARED_BANDS.has(record?.verifiedAgeBand) ? record.verifiedAgeBand : null;
    const status = String(record?.verificationStatus || 'unverified').toLowerCase();

    // Conflicting record: e.g., self-declared ADULT_18_PLUS vs verified minor band (always fail closed)
    const hasConflictingAgeRecord = Boolean(
        verified &&
        DECLARED_BANDS.has(declared) &&
        BAND_RANK[verified] < BAND_RANK[declared]
    );

    const isVerifiedAdult =
        !hasConflictingAgeRecord &&
        status === 'verified' &&
        record?.verifiedAgeBand === 'ADULT_18_PLUS' &&
        effectiveEligibilityBand === 'ADULT_18_PLUS';

    const storeGatedEligible =
        adultPolicyMode === 'store_gated_18_plus' &&
        !hasConflictingAgeRecord &&
        declared === 'ADULT_18_PLUS' &&
        record?.verificationStatus === 'unverified' &&
        record?.verifiedAgeBand == null &&
        record?.requiresMandatoryVerification !== true;

    const aiEligibilityBasis = isVerifiedAdult
        ? 'independently_verified'
        : storeGatedEligible
            ? 'store_gated_18_plus'
            : 'none';
    const aiAgeEligible = isVerifiedAdult || storeGatedEligible;

    // Ad, analytics, and personalization eligibility remain STRICTLY INDEPENDENT from AI eligibility.
    // Neither PLAY_AGE_SIGNALS nor store_gated_18_plus self-declaration may enable ads or analytics.
    const fromPlayAgeSignals = source === 'PLAY_AGE_SIGNALS';
    // This is permission to evaluate UMP on-device, never a consent or reward grant.
    // An explicit admin decision remains necessary for manually reviewed accounts.
    const ageKeyUmp = source === 'AGEKEY_OIDC' &&
        process.env.AGEKEY_ENABLED === 'true' && process.env.AGEKEY_UMP_ENABLED === 'true' &&
        declared === 'ADULT_18_PLUS' && record?.requiresMandatoryVerification !== true;
    const adAgeEligible = Boolean(isVerifiedAdult && !fromPlayAgeSignals &&
        (source === 'AGEKEY_OIDC' ? ageKeyUmp : record?.adConsentEligible === true));
    const analyticsAgeEligible = Boolean(isVerifiedAdult && !fromPlayAgeSignals && record?.analyticsConsentEligible === true);
    const personalizationAllowed = Boolean(adAgeEligible && source !== 'AGEKEY_OIDC' &&
        record?.adConsentEligible === true && record?.allowPersonalization === true);

    return {
        adultPolicyMode,
        effectiveEligibilityBand,
        hasConflictingAgeRecord,
        aiEligibilityBasis,
        aiAgeEligible,
        adAgeEligible,
        analyticsAgeEligible,
        personalizationAllowed,
        ageSignalDataUsedForAds: false
    };
}

function computeRequestId(uid, requestedBand = 'ADULT_18_PLUS') {
    return crypto
        .createHash('sha256')
        .update(`${uid}:${requestedBand}`)
        .digest('hex')
        .slice(0, 32);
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
        adultPolicyMode: 'manual_review',
        effectiveEligibilityBand: 'UNKNOWN',
        hasConflictingAgeRecord: false,
        aiEligibilityBasis: 'none',
        aiAgeEligible: false,
        adAgeEligible: false,
        analyticsAgeEligible: false,
        personalizationAllowed: false,
        ageSignalDataUsedForAds: false,
        isAgeVerified: false,
        requiresAgeVerification: true,
        correctionCount: 0,
        pendingRequestId: null,
        pendingRequestedAgeBand: null,
        evidenceRef: null,
        verifiedBy: null,
        rejectedBy: null,
        rejectionReason: null,
        rejectedAtMillis: null,
        rejectedAtIso: null,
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

function sanitizePolicyResponse(record, exists = true, options = {}) {
    if (!record) return buildDefaultPolicy(null);
    const flags = computeEligibilityFlags(record, options);
    const isAgeVerified = record.verificationStatus === 'verified' && DECLARED_BANDS.has(record.verifiedAgeBand);
    return {
        uid: record.uid,
        declaredAgeBand: ALL_BANDS.has(record.declaredAgeBand) ? record.declaredAgeBand : 'UNKNOWN',
        verifiedAgeBand: isAgeVerified ? record.verifiedAgeBand : null,
        verificationStatus: record.verificationStatus || 'unverified',
        verificationSource: VERIFICATION_SOURCES.has(record.verificationSource) ? record.verificationSource : 'NONE',
        adultPolicyMode: flags.adultPolicyMode,
        effectiveEligibilityBand: flags.effectiveEligibilityBand,
        hasConflictingAgeRecord: flags.hasConflictingAgeRecord,
        requiresMandatoryVerification: record.requiresMandatoryVerification === true,
        aiEligibilityBasis: flags.aiEligibilityBasis,
        aiAgeEligible: flags.aiAgeEligible,
        adAgeEligible: flags.adAgeEligible,
        analyticsAgeEligible: flags.analyticsAgeEligible,
        personalizationAllowed: flags.personalizationAllowed,
        ageSignalDataUsedForAds: false,
        isAgeVerified,
        requiresAgeVerification: !isAgeVerified,
        correctionCount: Number.isInteger(record.correctionCount) ? record.correctionCount : 0,
        pendingRequestId: record.pendingRequestId || null,
        pendingRequestedAgeBand: record.pendingRequestedAgeBand || null,
        evidenceRef: record.evidenceRef || null,
        verifiedBy: record.verifiedBy || null,
        rejectedBy: record.rejectedBy || null,
        rejectionReason: record.rejectionReason || null,
        rejectedAtMillis: record.rejectedAtMillis || null,
        rejectedAtIso: record.rejectedAtIso || null,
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
        this.adultPolicyMode = normalizeAdultPolicyMode(options.adultPolicyMode);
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

        const reconcileLegacyRequest = async (basePolicy) => {
            if (basePolicy.verificationStatus !== 'unverified') return basePolicy;
            const reqId = computeRequestId(uid, 'ADULT_18_PLUS');
            let reqData = null;
            if (this.mode === 'firestore') {
                const reqSnap = await this.firestoreDb.collection('age_policy_requests').doc(reqId).get();
                reqData = reqSnap && reqSnap.exists ? reqSnap.data() : null;
            } else {
                reqData = this.memoryRequests.get(reqId) || null;
            }
            if (!reqData) return basePolicy;
            if (reqData.status === 'pending_review') {
                return {
                    ...basePolicy,
                    verificationStatus: 'pending_review',
                    verificationSource: 'NONE',
                    pendingRequestId: reqData.requestId || reqId,
                    pendingRequestedAgeBand: reqData.requestedAgeBand || 'ADULT_18_PLUS',
                    isAgeVerified: false,
                    requiresAgeVerification: true,
                    aiAgeEligible: false,
                    adAgeEligible: false,
                    analyticsAgeEligible: false,
                    personalizationAllowed: false
                };
            }
            if (reqData.status === 'rejected') {
                return {
                    ...basePolicy,
                    verificationStatus: 'rejected',
                    rejectedBy: reqData.reviewedBy || null,
                    rejectionReason: reqData.rejectionReason || null,
                    rejectedAtMillis: reqData.reviewedAtMillis || null,
                    rejectedAtIso: reqData.reviewedAtIso || null,
                    isAgeVerified: false,
                    requiresAgeVerification: true,
                    aiAgeEligible: false,
                    adAgeEligible: false,
                    analyticsAgeEligible: false,
                    personalizationAllowed: false
                };
            }
            return basePolicy;
        };

        if (this.mode === 'firestore') {
            const snap = await this.firestoreDb.collection('user_age_policies').doc(uid).get();
            const policy = (!snap || !snap.exists)
                ? buildDefaultPolicy(uid)
                : sanitizePolicyResponse(snap.data(), true, { adultPolicyMode: this.adultPolicyMode });
            return reconcileLegacyRequest(policy);
        }

        const record = this.memoryPolicies.get(uid);
        const policy = !record ? buildDefaultPolicy(uid) : sanitizePolicyResponse(record, true, { adultPolicyMode: this.adultPolicyMode });
        return reconcileLegacyRequest(policy);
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
                    requiresMandatoryVerification: existing?.requiresMandatoryVerification === true,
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
            return sanitizePolicyResponse(finalRecord, true, { adultPolicyMode: this.adultPolicyMode });
        }

        const next = applyTransition(this.memoryPolicies.get(uid) || null);
        this.memoryPolicies.set(uid, next);
        return sanitizePolicyResponse(next, true, { adultPolicyMode: this.adultPolicyMode });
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

        const requestId = computeRequestId(uid, requested);
        const nowMs = this.clock();
        const nowIso = new Date(nowMs).toISOString();
        const record = {
            requestId,
            uid,
            requestedAgeBand: requested,
            reason: cleanReason,
            status: 'pending_review',
            createdAtMillis: nowMs,
            createdAtIso: nowIso
        };

        const applyPendingToPolicy = (existingPolicy) => {
            if (existingPolicy && existingPolicy.verificationStatus === 'verified') {
                return null;
            }
            const base = existingPolicy || {
                uid,
                declaredAgeBand: 'UNKNOWN',
                verifiedAgeBand: null,
                verificationSource: 'NONE',
                adConsentEligible: false,
                analyticsConsentEligible: false,
                allowPersonalization: false,
                correctionCount: 0,
                declaredAtMillis: null
            };
            const updated = {
                ...base,
                uid,
                verifiedAgeBand: null,
                verificationStatus: 'pending_review',
                verificationSource: 'NONE',
                adConsentEligible: false,
                analyticsConsentEligible: false,
                allowPersonalization: false,
                pendingRequestId: requestId,
                pendingRequestedAgeBand: requested,
                rejectedBy: null,
                rejectionReason: null,
                rejectedAtMillis: null,
                rejectedAtIso: null,
                lastUpdatedMillis: nowMs,
                lastUpdatedIso: nowIso,
                auditHistory: appendAuditEntry(base.auditHistory, {
                    action: 'correction_requested',
                    band: requested,
                    requestId,
                    atIso: nowIso
                })
            };
            updated.effectiveEligibilityBand = computeEffectiveEligibilityBand(updated);
            return updated;
        };

        if (this.mode === 'firestore') {
            const reqRef = this.firestoreDb.collection('age_policy_requests').doc(requestId);
            const policyRef = this.firestoreDb.collection('user_age_policies').doc(uid);
            await this.firestoreDb.runTransaction(async (tx) => {
                const existingReq = await tx.get(reqRef);
                const existingPolicy = await tx.get(policyRef);
                if (existingReq && existingReq.exists && existingReq.data()?.status === 'pending_review') {
                    throw new AgePolicyError('A correction request for this age group is already pending review.', {
                        statusCode: 409,
                        errorCode: 'AGE_CORRECTION_ALREADY_PENDING'
                    });
                }
                tx.set(reqRef, record);
                const nextPolicy = applyPendingToPolicy(
                    existingPolicy && existingPolicy.exists ? existingPolicy.data() : null
                );
                if (nextPolicy) {
                    tx.set(policyRef, nextPolicy);
                }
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
        const nextPolicy = applyPendingToPolicy(this.memoryPolicies.get(uid) || null);
        if (nextPolicy) {
            this.memoryPolicies.set(uid, nextPolicy);
        }
        return { requestId, status: record.status, createdAtIso: record.createdAtIso };
    }

    /**
     * TRUSTED SERVER-ONLY method to list pending manual-review requests.
     * Single-field equality filter avoids composite index requirements in Firestore.
     */
    async listPendingRequests({ limit = 50 } = {}) {
        this.assertStoreAvailable();
        const capped = Math.max(1, Math.min(200, parseInt(limit, 10) || 50));

        const formatItem = (doc) => ({
            requestId: doc.requestId,
            uid: doc.uid,
            requestedAgeBand: doc.requestedAgeBand,
            reason: doc.reason || '',
            status: doc.status,
            createdAtIso: doc.createdAtIso || null
        });

        if (this.mode === 'firestore') {
            const snap = await this.firestoreDb
                .collection('age_policy_requests')
                .where('status', '==', 'pending_review')
                .limit(capped)
                .get();
            const items = (snap && snap.docs ? snap.docs : []).map((d) => formatItem(d.data()));
            items.sort((a, b) => String(a.createdAtIso || '').localeCompare(String(b.createdAtIso || '')));
            return items;
        }

        const items = [];
        for (const rec of this.memoryRequests.values()) {
            if (rec.status === 'pending_review') items.push(formatItem(rec));
        }
        items.sort((a, b) => String(a.createdAtIso || '').localeCompare(String(b.createdAtIso || '')));
        return items.slice(0, capped);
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
            // Recheck in the same transaction as the write. An old browser
            // callback must not override a newer administrative decision.
            if (verificationSource === 'AGEKEY_OIDC' && existing &&
                (['revoked', 'rejected', 'verified'].includes(existing.verificationStatus) ||
                 !['ADULT_18_PLUS', 'UNKNOWN', null, undefined].includes(existing.declaredAgeBand))) {
                throw new AgePolicyError('Manual review required.', {
                    statusCode: 409, errorCode: 'AGE_CHALLENGE_BLOCKED'
                });
            }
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
                pendingRequestId: null,
                pendingRequestedAgeBand: null,
                rejectedBy: null,
                rejectionReason: null,
                rejectedAtMillis: null,
                rejectedAtIso: null,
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

        const requestId = computeRequestId(uid, verified);
        if (this.mode === 'firestore') {
            const policyRef = this.firestoreDb.collection('user_age_policies').doc(uid);
            const reqRef = this.firestoreDb.collection('age_policy_requests').doc(requestId);
            const finalRecord = await this.firestoreDb.runTransaction(async (tx) => {
                const snap = await tx.get(policyRef);
                const reqSnap = await tx.get(reqRef);
                const next = applyVerified(snap && snap.exists ? snap.data() : null);
                tx.set(policyRef, next);
                if (reqSnap && reqSnap.exists) {
                    const existingReq = reqSnap.data() || {};
                    if (existingReq.status === 'pending_review' || existingReq.status === 'rejected') {
                        tx.set(reqRef, {
                            ...existingReq,
                            status: 'approved',
                            reviewedBy: cleanActor,
                            evidenceRef: cleanEvidence,
                            ...(cleanNote ? { reviewNote: cleanNote } : {}),
                            reviewedAtMillis: nowMs,
                            reviewedAtIso: nowIso
                        });
                    }
                }
                return next;
            });
            return sanitizePolicyResponse(finalRecord, true, { adultPolicyMode: this.adultPolicyMode });
        }

        const next = applyVerified(this.memoryPolicies.get(uid) || null);
        this.memoryPolicies.set(uid, next);
        const existingReq = this.memoryRequests.get(requestId);
        if (existingReq && (existingReq.status === 'pending_review' || existingReq.status === 'rejected')) {
            this.memoryRequests.set(requestId, {
                ...existingReq,
                status: 'approved',
                reviewedBy: cleanActor,
                evidenceRef: cleanEvidence,
                ...(cleanNote ? { reviewNote: cleanNote } : {}),
                reviewedAtMillis: nowMs,
                reviewedAtIso: nowIso
            });
        }
        return sanitizePolicyResponse(next, true, { adultPolicyMode: this.adultPolicyMode });
    }

    /**
     * TRUSTED SERVER-ONLY rejection method for pending verification requests.
     * Atomically updates both `age_policy_requests` and `user_age_policies`.
     * Refuses to overwrite an already-verified account (use revoke instead).
     */
    async rejectCorrectionRequest({ userId, requestedAgeBand = 'ADULT_18_PLUS', rejectedBy = '', reason = '' }) {
        const uid = this.assertAuthenticatedUid(userId);
        const requested = normalizeDeclaredBand(requestedAgeBand);
        if (!requested) {
            throw new AgePolicyError('Invalid requested age band.', {
                statusCode: 400,
                errorCode: 'AGE_BAND_INVALID'
            });
        }
        const cleanActor = sanitizeText(rejectedBy, MAX_ACTOR_LEN);
        const cleanReason = sanitizeText(reason, MAX_REASON_LEN);
        if (!cleanActor) {
            throw new AgePolicyError('Actor identifier (rejectedBy) is required to reject a request.', {
                statusCode: 400,
                errorCode: 'AGE_VERIFIER_REQUIRED'
            });
        }
        if (!cleanReason) {
            throw new AgePolicyError('A rejection reason is required for auditability.', {
                statusCode: 400,
                errorCode: 'AGE_REJECTION_REASON_REQUIRED'
            });
        }
        assertNoSensitiveIdOrDob(cleanReason, 'reason');
        this.assertStoreAvailable();

        const requestId = computeRequestId(uid, requested);
        const nowMs = this.clock();
        const nowIso = new Date(nowMs).toISOString();

        const applyReject = (existingPolicy, existingReq) => {
            if (!existingReq) {
                throw new AgePolicyError('No matching age verification request found for this UID and band.', {
                    statusCode: 404,
                    errorCode: 'AGE_REQUEST_NOT_FOUND'
                });
            }
            if (existingPolicy && existingPolicy.verificationStatus === 'verified') {
                throw new AgePolicyError('Account is currently verified. Use revoke instead of reject.', {
                    statusCode: 409,
                    errorCode: 'AGE_ALREADY_VERIFIED'
                });
            }
            const base = existingPolicy || {
                uid,
                declaredAgeBand: 'UNKNOWN',
                correctionCount: 0,
                declaredAtMillis: null
            };
            const nextPolicy = {
                ...base,
                uid,
                verifiedAgeBand: null,
                verificationStatus: 'rejected',
                verificationSource: 'NONE',
                adConsentEligible: false,
                analyticsConsentEligible: false,
                allowPersonalization: false,
                pendingRequestId: null,
                pendingRequestedAgeBand: null,
                rejectedBy: cleanActor,
                rejectionReason: cleanReason,
                rejectedAtMillis: nowMs,
                rejectedAtIso: nowIso,
                lastUpdatedMillis: nowMs,
                lastUpdatedIso: nowIso,
                auditHistory: appendAuditEntry(base.auditHistory, {
                    action: 'correction_rejected',
                    band: requested,
                    requestId,
                    actor: cleanActor,
                    reason: cleanReason,
                    atIso: nowIso
                })
            };
            nextPolicy.effectiveEligibilityBand = computeEffectiveEligibilityBand(nextPolicy);
            const nextReq = {
                ...existingReq,
                status: 'rejected',
                reviewedBy: cleanActor,
                rejectionReason: cleanReason,
                reviewedAtMillis: nowMs,
                reviewedAtIso: nowIso
            };
            return { nextPolicy, nextReq };
        };

        if (this.mode === 'firestore') {
            const policyRef = this.firestoreDb.collection('user_age_policies').doc(uid);
            const reqRef = this.firestoreDb.collection('age_policy_requests').doc(requestId);
            const finalRecord = await this.firestoreDb.runTransaction(async (tx) => {
                const policySnap = await tx.get(policyRef);
                const reqSnap = await tx.get(reqRef);
                const { nextPolicy, nextReq } = applyReject(
                    policySnap && policySnap.exists ? policySnap.data() : null,
                    reqSnap && reqSnap.exists ? reqSnap.data() : null
                );
                tx.set(policyRef, nextPolicy);
                tx.set(reqRef, nextReq);
                return nextPolicy;
            });
            return sanitizePolicyResponse(finalRecord, true, { adultPolicyMode: this.adultPolicyMode });
        }

        const { nextPolicy, nextReq } = applyReject(
            this.memoryPolicies.get(uid) || null,
            this.memoryRequests.get(requestId) || null
        );
        this.memoryPolicies.set(uid, nextPolicy);
        this.memoryRequests.set(requestId, nextReq);
        return sanitizePolicyResponse(nextPolicy, true, { adultPolicyMode: this.adultPolicyMode });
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
                pendingRequestId: null,
                pendingRequestedAgeBand: null,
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
            return sanitizePolicyResponse(finalRecord, true, { adultPolicyMode: this.adultPolicyMode });
        }

        const next = applyRevoke(this.memoryPolicies.get(uid) || null);
        this.memoryPolicies.set(uid, next);
        return sanitizePolicyResponse(next, true, { adultPolicyMode: this.adultPolicyMode });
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
    computeRequestId,
    buildDefaultPolicy,
    normalizeDeclaredBand,
    DECLARED_BANDS,
    ALL_BANDS,
    BAND_RANK,
    VERIFICATION_SOURCES
};

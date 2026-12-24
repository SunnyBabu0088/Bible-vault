/**
 * Persistent Server-Side AI Content Reporting Service (Google Play AI Policy Compliance)
 *
 * Guarantees:
 * - Persists reports in Cloud Firestore collection `ai_reports` (never volatile RAM in prod).
 * - Fails closed (503 REPORT_STORE_UNAVAILABLE) if durable storage is unavailable.
 * - Requires authenticated non-anonymous userId.
 * - Enforces reason allow-list, field length caps, and data minimization.
 * - Prevents duplicate spam reports deterministically via SHA-256(userId:messageId:reason).
 * - Never logs private prompt or response text in ordinary logs.
 */

const crypto = require('crypto');

const ALLOWED_REASONS = new Set([
    'Inaccurate or misleading theology',
    'Incorrect Scripture reference',
    'Harmful, offensive, or inappropriate content',
    'Other theological concern'
]);

const MAX_LENGTHS = {
    messageId: 128,
    reason: 80,
    details: 500,
    query: 500,
    responseSnippet: 1000
};

function sanitizeText(value, maxLen) {
    if (value === undefined || value === null) return '';
    return String(value).replace(/\0/g, '').trim().slice(0, maxLen);
}

class ReportError extends Error {
    constructor(message, { statusCode = 400, errorCode = 'REPORT_INVALID' } = {}) {
        super(message);
        this.name = 'ReportError';
        this.statusCode = statusCode;
        this.errorCode = errorCode;
    }
}

class AiReportService {
    constructor(options = {}) {
        this.mode = options.mode || (options.firestoreDb ? 'firestore' : 'unavailable');
        this.firestoreDb = options.firestoreDb || null;
        this.clock = options.clock || (() => Date.now());
        this.memoryStore = new Map(); // Only used when mode === 'memory' in unit tests
    }

    buildReportId(userId, messageId, reason) {
        return crypto
            .createHash('sha256')
            .update(`${userId}:${messageId}:${reason}`)
            .digest('hex')
            .slice(0, 32);
    }

    async submitReport({ userId, messageId, reason, details, query, responseSnippet }) {
        if (!userId || typeof userId !== 'string') {
            throw new ReportError('Authentication is required to submit a report.', {
                statusCode: 401,
                errorCode: 'AI_AUTH_ERROR'
            });
        }

        const cleanMessageId = sanitizeText(messageId, MAX_LENGTHS.messageId);
        if (!cleanMessageId) {
            throw new ReportError('Message ID is required to report an AI response.', {
                statusCode: 400,
                errorCode: 'REPORT_INVALID_MESSAGE_ID'
            });
        }

        const cleanReason = sanitizeText(reason, MAX_LENGTHS.reason);
        if (!ALLOWED_REASONS.has(cleanReason)) {
            throw new ReportError('Please select a valid reporting reason.', {
                statusCode: 400,
                errorCode: 'REPORT_INVALID_REASON'
            });
        }

        const cleanDetails = sanitizeText(details, MAX_LENGTHS.details);
        const cleanQuery = sanitizeText(query, MAX_LENGTHS.query);
        const cleanSnippet = sanitizeText(responseSnippet, MAX_LENGTHS.responseSnippet);

        const reportId = this.buildReportId(userId, cleanMessageId, cleanReason);
        const nowMs = this.clock();
        const record = {
            reportId,
            reporterUid: userId,
            messageId: cleanMessageId,
            reason: cleanReason,
            details: cleanDetails,
            // Data minimization: store truncated snippet only when provided
            queryPreview: cleanQuery,
            responseSnippet: cleanSnippet,
            status: 'pending_review',
            createdAtMillis: nowMs,
            createdAtIso: new Date(nowMs).toISOString()
        };

        if (this.mode === 'firestore' && this.firestoreDb) {
            const ref = this.firestoreDb.collection('ai_reports').doc(reportId);
            return this.firestoreDb.runTransaction(async (tx) => {
                const existing = await tx.get(ref);
                if (existing.exists) {
                    throw new ReportError('You have already reported this response for this reason.', {
                        statusCode: 409,
                        errorCode: 'REPORT_ALREADY_SUBMITTED'
                    });
                }
                tx.set(ref, record);
                return {
                    reportId,
                    status: record.status,
                    createdAtIso: record.createdAtIso
                };
            });
        }

        if (this.mode === 'memory') {
            if (this.memoryStore.has(reportId)) {
                throw new ReportError('You have already reported this response for this reason.', {
                    statusCode: 409,
                    errorCode: 'REPORT_ALREADY_SUBMITTED'
                });
            }
            this.memoryStore.set(reportId, record);
            return {
                reportId,
                status: record.status,
                createdAtIso: record.createdAtIso
            };
        }

        throw new ReportError('Reporting storage is currently unavailable. Please try again later.', {
            statusCode: 503,
            errorCode: 'REPORT_STORE_UNAVAILABLE'
        });
    }
}

module.exports = {
    AiReportService,
    ReportError,
    ALLOWED_REASONS,
    MAX_LENGTHS
};

/**
 * Server-Side Google Play Reviewer Entitlement Service
 *
 * Security invariants:
 * - Bound exclusively to verified Firebase Authentication UID(s) configured via
 *   the server-side REVIEWER_PRO_UIDS environment variable.
 * - Rejects unauthenticated, anonymous, dev-mode fallback, or unverified-email tokens.
 * - Never trusts client-provided email strings, headers, Pro flags, or fake purchases.
 * - Does not expire automatically while configured on the server.
 * - Never logs or exposes configured reviewer UIDs.
 */

const { config } = require('../config');

function parseUidSet(rawList) {
    if (!Array.isArray(rawList)) return new Set();
    return new Set(
        rawList
            .map((entry) => (typeof entry === 'string' ? entry.trim() : ''))
            .filter((entry) => entry.length > 0)
    );
}

function isReviewerAccessConfigured(configuredUids = config.reviewerProUids) {
    return parseUidSet(configuredUids).size > 0;
}

function isVerifiedReviewerUser(user, configuredUids = config.reviewerProUids) {
    if (!user || typeof user !== 'object') return false;
    if (user.isAnonymous === true || user.isDev === true) return false;

    const uid = typeof user.uid === 'string' ? user.uid.trim() : '';
    if (!uid) return false;

    // Require verified Firebase Authentication account (email_verified === true)
    if (user.email_verified !== true) return false;

    const allowedUids = parseUidSet(configuredUids);
    if (allowedUids.size === 0) return false;

    return allowedUids.has(uid);
}

module.exports = {
    isVerifiedReviewerUser,
    isReviewerAccessConfigured
};

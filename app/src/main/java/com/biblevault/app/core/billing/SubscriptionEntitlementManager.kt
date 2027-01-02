package com.biblevault.app.core.billing

import com.biblevault.app.core.ads.AdManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

enum class SubscriptionStatus {
    FREE,
    ACTIVE,
    CANCELLED_ACTIVE,
    GRACE_PERIOD,
    ON_HOLD,
    PENDING,
    EXPIRED,
    REVOKED
}

enum class VerificationSource {
    NONE,
    PLAY_BACKEND,
    PLAY_LIVE_API,
    PLAY_OFFLINE_FALLBACK,
    REVIEWER_SERVER
}

data class EntitlementState(
    val isPro: Boolean = false,
    val status: SubscriptionStatus = SubscriptionStatus.FREE,
    val productId: String? = null,
    val purchaseToken: String? = null,
    val verifiedTokenHash: String? = null,
    val expiryTimeMillis: Long? = null,
    val autoRenewing: Boolean = false,
    val isAcknowledged: Boolean = false,
    val isPending: Boolean = false,
    val verificationSource: VerificationSource = VerificationSource.NONE,
    val isReviewerAccess: Boolean = false,
    val lastVerifiedAtMillis: Long = 0L
)

/**
 * Central single source of truth for BibleNova AI Pro subscription entitlements.
 *
 * Security & Policy Guarantees:
 * 1. Never trusts a standalone local `isPremium=true` boolean as proof of entitlement.
 * 2. Requires Google Play Billing purchase verification (server-verified whenever reachable).
 * 3. Preserves Pro access after user cancellation until [expiryTimeMillis] passes.
 * 4. Revokes entitlement immediately when expired, refunded/revoked, or on account hold.
 * 5. Synchronizes ad suppression directly to [AdManager.isProUser].
 */
@Singleton
class SubscriptionEntitlementManager @Inject constructor() {

    private val _entitlementState = MutableStateFlow(EntitlementState())
    val entitlementState: StateFlow<EntitlementState> = _entitlementState.asStateFlow()

    private val _isProActive = MutableStateFlow(false)
    val isProActive: StateFlow<Boolean> = _isProActive.asStateFlow()

    /**
     * Hydrates previously persisted verification metadata on cold start so known
     * REVOKED / EXPIRED / ON_HOLD states survive process death when relaunching offline.
     * Security invariant: NEVER grants `isPro = true` from disk alone.
     */
    fun hydrateFromPersistedSnapshot(
        statusName: String?,
        productId: String?,
        expiryTimeMillis: Long?,
        tokenHash: String?,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (_entitlementState.value.lastVerifiedAtMillis > 0L) return

        val parsedStatus = try {
            statusName?.let { SubscriptionStatus.valueOf(it) } ?: SubscriptionStatus.FREE
        } catch (_: Exception) {
            SubscriptionStatus.FREE
        }

        val normalizedStatus = if (
            parsedStatus in setOf(SubscriptionStatus.ACTIVE, SubscriptionStatus.CANCELLED_ACTIVE, SubscriptionStatus.GRACE_PERIOD) &&
            (expiryTimeMillis == null || expiryTimeMillis <= nowMillis)
        ) {
            SubscriptionStatus.EXPIRED
        } else {
            parsedStatus
        }

        publish(
            EntitlementState(
                isPro = false,
                status = normalizedStatus,
                productId = productId,
                purchaseToken = null,
                verifiedTokenHash = tokenHash,
                expiryTimeMillis = expiryTimeMillis,
                autoRenewing = false,
                isAcknowledged = false,
                isPending = false,
                verificationSource = VerificationSource.NONE,
                lastVerifiedAtMillis = 0L
            )
        )
    }

    /**
     * Updates entitlement from verified Google Play + backend response.
     */
    fun applyVerifiedEntitlement(
        productId: String,
        purchaseToken: String,
        isVerified: Boolean,
        backendIsPro: Boolean,
        subscriptionState: String?,
        expiryTimeMillis: Long?,
        autoRenewing: Boolean,
        isGracePeriod: Boolean,
        isAccountHold: Boolean,
        isCanceled: Boolean,
        isExpired: Boolean,
        isAcknowledged: Boolean,
        infrastructureStatus: String?,
        nowMillis: Long = System.currentTimeMillis()
    ): EntitlementState {
        val tokenHash = hashPurchaseToken(purchaseToken)
        val source = if (infrastructureStatus == "LIVE_PLAY_API") {
            VerificationSource.PLAY_LIVE_API
        } else {
            VerificationSource.PLAY_BACKEND
        }

        val stateIndicatesCanceled = isCanceled ||
            subscriptionState == "SUBSCRIPTION_STATE_CANCELED"
        val stateIndicatesExpired = isExpired ||
            subscriptionState == "SUBSCRIPTION_STATE_EXPIRED" ||
            (expiryTimeMillis != null && expiryTimeMillis <= nowMillis)
        val hasUnexpiredTerm = expiryTimeMillis != null && expiryTimeMillis > nowMillis

        val newState = when {
            isAccountHold || subscriptionState == "SUBSCRIPTION_STATE_ON_HOLD" -> EntitlementState(
                isPro = false,
                status = SubscriptionStatus.ON_HOLD,
                productId = productId,
                purchaseToken = null,
                verifiedTokenHash = tokenHash,
                expiryTimeMillis = expiryTimeMillis,
                autoRenewing = autoRenewing,
                isAcknowledged = isAcknowledged,
                isPending = false,
                verificationSource = source,
                lastVerifiedAtMillis = nowMillis
            )
            stateIndicatesExpired -> EntitlementState(
                isPro = false,
                status = SubscriptionStatus.EXPIRED,
                productId = null,
                purchaseToken = null,
                verifiedTokenHash = tokenHash,
                expiryTimeMillis = expiryTimeMillis,
                autoRenewing = false,
                isAcknowledged = isAcknowledged,
                isPending = false,
                verificationSource = source,
                lastVerifiedAtMillis = nowMillis
            )
            !isVerified -> EntitlementState(
                isPro = false,
                status = SubscriptionStatus.REVOKED,
                productId = null,
                purchaseToken = null,
                verifiedTokenHash = tokenHash,
                expiryTimeMillis = expiryTimeMillis,
                autoRenewing = false,
                isAcknowledged = false,
                isPending = false,
                verificationSource = source,
                lastVerifiedAtMillis = nowMillis
            )
            stateIndicatesCanceled && backendIsPro && hasUnexpiredTerm -> EntitlementState(
                isPro = true,
                status = SubscriptionStatus.CANCELLED_ACTIVE,
                productId = productId,
                purchaseToken = purchaseToken,
                verifiedTokenHash = tokenHash,
                expiryTimeMillis = expiryTimeMillis,
                autoRenewing = false,
                isAcknowledged = isAcknowledged,
                isPending = false,
                verificationSource = source,
                lastVerifiedAtMillis = nowMillis
            )
            isGracePeriod && backendIsPro && hasUnexpiredTerm -> EntitlementState(
                isPro = true,
                status = SubscriptionStatus.GRACE_PERIOD,
                productId = productId,
                purchaseToken = purchaseToken,
                verifiedTokenHash = tokenHash,
                expiryTimeMillis = expiryTimeMillis,
                autoRenewing = autoRenewing,
                isAcknowledged = isAcknowledged,
                isPending = false,
                verificationSource = source,
                lastVerifiedAtMillis = nowMillis
            )
            backendIsPro && hasUnexpiredTerm -> EntitlementState(
                isPro = true,
                status = SubscriptionStatus.ACTIVE,
                productId = productId,
                purchaseToken = purchaseToken,
                verifiedTokenHash = tokenHash,
                expiryTimeMillis = expiryTimeMillis,
                autoRenewing = autoRenewing,
                isAcknowledged = isAcknowledged,
                isPending = false,
                verificationSource = source,
                lastVerifiedAtMillis = nowMillis
            )
            else -> EntitlementState(
                isPro = false,
                status = SubscriptionStatus.EXPIRED,
                productId = null,
                purchaseToken = null,
                verifiedTokenHash = tokenHash,
                expiryTimeMillis = expiryTimeMillis,
                autoRenewing = false,
                isAcknowledged = isAcknowledged,
                isPending = false,
                verificationSource = source,
                lastVerifiedAtMillis = nowMillis
            )
        }

        publish(newState)
        return newState
    }

    /**
     * Used ONLY when Google Play Billing Client confirms an active PURCHASED subscription token
     * locally AND the verification request fails due to transient offline/network connectivity.
     * Security invariants:
     * - Stale local Play purchase data NEVER overrides a previously known REVOKED, EXPIRED, or ON_HOLD subscription.
     * - Never grants Pro offline unless this exact purchase token was previously server-verified with an unexpired expiryTimeMillis.
     */
    fun applyOfflinePlayPurchaseFallback(
        productId: String,
        purchaseToken: String,
        autoRenewing: Boolean,
        isAcknowledged: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): EntitlementState {
        val current = _entitlementState.value
        val incomingHash = hashPurchaseToken(purchaseToken)

        if (current.status == SubscriptionStatus.ON_HOLD ||
            current.status == SubscriptionStatus.REVOKED ||
            current.status == SubscriptionStatus.EXPIRED
        ) {
            return revokeOrReset(current.status, nowMillis, preservedTokenHash = incomingHash)
        }

        val knownExpiry = current.expiryTimeMillis
        val hasMatchingVerifiedToken = current.verifiedTokenHash != null && current.verifiedTokenHash == incomingHash
        if (!hasMatchingVerifiedToken) {
            return revokeOrReset(SubscriptionStatus.FREE, nowMillis, preservedTokenHash = current.verifiedTokenHash)
        }

        if (knownExpiry == null || knownExpiry <= nowMillis) {
            return revokeOrReset(SubscriptionStatus.EXPIRED, nowMillis, preservedTokenHash = incomingHash)
        }

        // Never infer cancellation from autoRenewing == false alone (e.g., active prepaid plans).
        // Preserve only previously server-verified entitled states; fail closed otherwise.
        val status = when (current.status) {
            SubscriptionStatus.GRACE_PERIOD -> SubscriptionStatus.GRACE_PERIOD
            SubscriptionStatus.CANCELLED_ACTIVE -> SubscriptionStatus.CANCELLED_ACTIVE
            SubscriptionStatus.ACTIVE -> SubscriptionStatus.ACTIVE
            else -> return revokeOrReset(current.status, nowMillis, preservedTokenHash = current.verifiedTokenHash)
        }
        val newState = EntitlementState(
            isPro = true,
            status = status,
            productId = productId,
            purchaseToken = purchaseToken,
            verifiedTokenHash = incomingHash,
            expiryTimeMillis = knownExpiry,
            autoRenewing = autoRenewing,
            isAcknowledged = isAcknowledged,
            isPending = false,
            verificationSource = VerificationSource.PLAY_OFFLINE_FALLBACK,
            lastVerifiedAtMillis = nowMillis
        )
        publish(newState)
        return newState
    }

    fun markPendingPurchase(productId: String, nowMillis: Long = System.currentTimeMillis()): EntitlementState {
        val current = _entitlementState.value
        val newState = if (current.isPro) {
            current.copy(isPending = true)
        } else {
            EntitlementState(
                isPro = false,
                status = SubscriptionStatus.PENDING,
                productId = productId,
                purchaseToken = null,
                expiryTimeMillis = null,
                autoRenewing = false,
                isAcknowledged = false,
                isPending = true,
                verificationSource = VerificationSource.NONE,
                lastVerifiedAtMillis = nowMillis
            )
        }
        publish(newState)
        return newState
    }

    /**
     * Applies a persistent, non-expiring Google Play reviewer Pro entitlement verified
     * exclusively by the backend from a verified Firebase Authentication UID.
     * Security invariants:
     * - Memory-only: never persisted to disk as a fake Google Play subscription.
     * - Re-verified from server on every login, sign-out/sign-in, and app restart.
     * - Never fabricates a purchaseToken or productId.
     * - Suppresses all ads via [AdManager.isProUser] and unlocks all Pro features.
     */
    fun applyServerVerifiedReviewerEntitlement(
        nowMillis: Long = System.currentTimeMillis()
    ): EntitlementState {
        val newState = EntitlementState(
            isPro = true,
            status = SubscriptionStatus.ACTIVE,
            productId = null,
            purchaseToken = null,
            verifiedTokenHash = null,
            expiryTimeMillis = null,
            autoRenewing = false,
            isAcknowledged = false,
            isPending = false,
            verificationSource = VerificationSource.REVIEWER_SERVER,
            isReviewerAccess = true,
            lastVerifiedAtMillis = nowMillis
        )
        publish(newState)
        return newState
    }

    /**
     * Clears reviewer Pro access when the server no longer confirms reviewer status or
     * when switching accounts, without affecting legitimate Google Play subscriptions.
     */
    fun clearReviewerAccessIfActive(
        nowMillis: Long = System.currentTimeMillis()
    ): EntitlementState {
        val current = _entitlementState.value
        if (!current.isReviewerAccess && current.verificationSource != VerificationSource.REVIEWER_SERVER) {
            return current
        }
        val cleared = EntitlementState(
            isPro = false,
            status = SubscriptionStatus.FREE,
            productId = null,
            purchaseToken = null,
            verifiedTokenHash = current.verifiedTokenHash,
            expiryTimeMillis = null,
            autoRenewing = false,
            isAcknowledged = false,
            isPending = false,
            verificationSource = VerificationSource.NONE,
            isReviewerAccess = false,
            lastVerifiedAtMillis = nowMillis
        )
        publish(cleared)
        return cleared
    }

    fun clearForSignedOutSession(nowMillis: Long = System.currentTimeMillis()): EntitlementState {
        // Clears runtime Pro access on sign-out without branding any persisted subscription as REVOKED.
        val current = _entitlementState.value
        val cleared = EntitlementState(
            isPro = false,
            status = SubscriptionStatus.FREE,
            productId = null,
            purchaseToken = null,
            verifiedTokenHash = current.verifiedTokenHash,
            expiryTimeMillis = current.expiryTimeMillis,
            autoRenewing = false,
            isAcknowledged = false,
            isPending = false,
            verificationSource = VerificationSource.NONE,
            lastVerifiedAtMillis = nowMillis
        )
        publish(cleared)
        return cleared
    }

    /**
     * Handles non-2xx backend verification HTTP failures without falsely revoking valid subscriptions
     * when authentication is missing or expired (HTTP 401).
     * Security invariant: NEVER grants `isPro = true` on any failure.
     */
    fun handleVerificationHttpFailure(
        httpCode: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): EntitlementState {
        val current = _entitlementState.value
        return when (httpCode) {
            401 -> {
                // Missing/expired auth: withhold unauthorized Pro access, NEVER mark valid subscription REVOKED
                val preservedStatus = if (current.status == SubscriptionStatus.REVOKED) {
                    SubscriptionStatus.REVOKED
                } else {
                    current.status
                }
                val withheld = current.copy(
                    isPro = false,
                    status = preservedStatus,
                    purchaseToken = null,
                    verificationSource = VerificationSource.NONE,
                    lastVerifiedAtMillis = nowMillis
                )
                publish(withheld)
                withheld
            }
            503 -> {
                val targetStatus = if (current.status in setOf(SubscriptionStatus.REVOKED, SubscriptionStatus.EXPIRED, SubscriptionStatus.ON_HOLD)) {
                    current.status
                } else {
                    SubscriptionStatus.FREE
                }
                revokeOrReset(targetStatus, nowMillis)
            }
            else -> revokeOrReset(SubscriptionStatus.REVOKED, nowMillis)
        }
    }

    fun revokeOrReset(
        status: SubscriptionStatus = SubscriptionStatus.FREE,
        nowMillis: Long = System.currentTimeMillis(),
        preservedTokenHash: String? = _entitlementState.value.verifiedTokenHash
    ): EntitlementState {
        val newState = EntitlementState(
            isPro = false,
            status = status,
            productId = null,
            purchaseToken = null,
            verifiedTokenHash = preservedTokenHash,
            expiryTimeMillis = _entitlementState.value.expiryTimeMillis,
            autoRenewing = false,
            isAcknowledged = false,
            isPending = false,
            verificationSource = VerificationSource.NONE,
            lastVerifiedAtMillis = nowMillis
        )
        publish(newState)
        return newState
    }

    private fun hashPurchaseToken(purchaseToken: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(purchaseToken.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun hasActiveProAccess(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val state = _entitlementState.value
        if (!state.isPro) return false
        if (state.isReviewerAccess && state.verificationSource == VerificationSource.REVIEWER_SERVER) {
            return true
        }
        val expiry = state.expiryTimeMillis
        if (expiry != null && expiry <= nowMillis) {
            revokeOrReset(SubscriptionStatus.EXPIRED, nowMillis)
            return false
        }
        return true
    }

    fun isAdFree(nowMillis: Long = System.currentTimeMillis()): Boolean = hasActiveProAccess(nowMillis)

    fun canUseManualBackup(nowMillis: Long = System.currentTimeMillis()): Boolean = hasActiveProAccess(nowMillis)

    fun canBypassAiRewardedAd(nowMillis: Long = System.currentTimeMillis()): Boolean = hasActiveProAccess(nowMillis)

    fun getActivePriorityCredentials(nowMillis: Long = System.currentTimeMillis()): Pair<String, String>? {
        if (!hasActiveProAccess(nowMillis)) return null
        val state = _entitlementState.value
        val token = state.purchaseToken?.takeIf { it.isNotBlank() } ?: return null
        val productId = state.productId?.takeIf { it.isNotBlank() } ?: return null
        return token to productId
    }

    private fun publish(state: EntitlementState) {
        _entitlementState.value = state
        _isProActive.value = state.isPro
        AdManager.isProUser = state.isPro
    }
}

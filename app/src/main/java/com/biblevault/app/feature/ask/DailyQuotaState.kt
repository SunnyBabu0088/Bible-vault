package com.biblevault.app.feature.ask

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Immutable snapshot of server-enforced daily AI usage limits for the authenticated user.
 * Daily windows reset strictly at 00:00:00 UTC on the server.
 */
data class DailyQuotaStatus(
    val tier: String = "FREE",
    val limit: Int = FREE_DAILY_LIMIT,
    val used: Int = 0,
    val reserved: Int = 0,
    val remaining: Int = FREE_DAILY_LIMIT,
    val dateKey: String = "",
    val resetAtMillis: Long = computeNextUtcMidnightMillis(System.currentTimeMillis()),
    val resetAtIso: String = "",
    val requiresRewardedAd: Boolean = true,
    val ssvConfigured: Boolean = false,
    val providerAvailable: Boolean = true,
    val entitlementSource: String = "NONE",
    val isReviewerAccess: Boolean = false,
    val aiEligible: Boolean = false,
    val declaredAgeBand: String = "UNKNOWN",
    val effectiveEligibilityBand: String = "UNKNOWN",
    val ageVerificationStatus: String = "unverified",
    val isAgeVerified: Boolean = false,
    val adAgeEligible: Boolean = false,
    val aiAccessReason: String? = null,
    val ageEligibilityReason: String? = null,
    val agePolicyStoreUnavailable: Boolean = false,
    val liveAiEnabled: Boolean? = null,
    val localAnswersLimit: Int = FREE_DAILY_LOCAL_ANSWERS_LIMIT,
    val localAnswersUsed: Int = 0,
    val localAnswersRemaining: Int = FREE_DAILY_LOCAL_ANSWERS_LIMIT,
    val storiesLimit: Int = FREE_DAILY_STORIES_LIMIT,
    val storiesRemaining: Int = FREE_DAILY_STORIES_LIMIT
) {
    val isProTier: Boolean
        get() = tier.equals("PRO", ignoreCase = true)

    fun effectiveRemaining(nowMillis: Long = System.currentTimeMillis()): Int {
        return if (nowMillis >= resetAtMillis) limit else remaining.coerceAtLeast(0)
    }

    fun isLimitReached(nowMillis: Long = System.currentTimeMillis()): Boolean {
        return effectiveRemaining(nowMillis) <= 0
    }

    fun formattedLocalResetTime(
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String {
        val formatter = DateTimeFormatter.ofPattern("h:mm a", locale)
        return Instant.ofEpochMilli(resetAtMillis)
            .atZone(zoneId)
            .toLocalTime()
            .format(formatter)
    }

    fun formattedTimeUntilReset(nowMillis: Long = System.currentTimeMillis()): String {
        val remainingMs = (resetAtMillis - nowMillis).coerceAtLeast(0L)
        if (remainingMs <= 0L) return "now"
        val totalMinutes = remainingMs / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            minutes > 0 -> "${minutes}m"
            else -> "< 1m"
        }
    }

    companion object {
        const val FREE_DAILY_LIMIT = 3
        const val FREE_DAILY_LOCAL_ANSWERS_LIMIT = 5
        const val FREE_DAILY_STORIES_LIMIT = 3
        const val PRO_DAILY_LIMIT = 30

        fun computeNextUtcMidnightMillis(nowMillis: Long = System.currentTimeMillis()): Long {
            val utcDate = Instant.ofEpochMilli(nowMillis)
                .atZone(ZoneId.of("UTC"))
                .toLocalDate()
            return utcDate.plusDays(1)
                .atStartOfDay(ZoneId.of("UTC"))
                .toInstant()
                .toEpochMilli()
        }

        fun defaultForTier(isPro: Boolean, nowMillis: Long = System.currentTimeMillis()): DailyQuotaStatus {
            val limit = if (isPro) PRO_DAILY_LIMIT else FREE_DAILY_LIMIT
            return DailyQuotaStatus(
                tier = if (isPro) "PRO" else "FREE",
                limit = limit,
                used = 0,
                reserved = 0,
                remaining = limit,
                resetAtMillis = computeNextUtcMidnightMillis(nowMillis),
                requiresRewardedAd = !isPro,
                ssvConfigured = false,
                providerAvailable = true,
                localAnswersLimit = if (isPro) 0 else FREE_DAILY_LOCAL_ANSWERS_LIMIT,
                localAnswersUsed = 0,
                localAnswersRemaining = if (isPro) 0 else FREE_DAILY_LOCAL_ANSWERS_LIMIT,
                storiesLimit = if (isPro) 0 else FREE_DAILY_STORIES_LIMIT,
                storiesRemaining = if (isPro) 0 else FREE_DAILY_STORIES_LIMIT
            )
        }
    }
}

package com.biblevault.app.data.remote

import com.google.gson.annotations.SerializedName

data class AiChatRequestDto(
    @SerializedName("conversationId")
    val conversationId: String,
    @SerializedName("message")
    val message: String,
    @SerializedName("clientMessageId")
    val clientMessageId: String? = null,
    @SerializedName("bibleContext")
    val bibleContext: BibleContextDto? = null,
    @SerializedName("history")
    val history: List<AiHistoryItemDto> = emptyList(),
    @SerializedName("language")
    val language: String? = null,
    @SerializedName("proPurchaseToken")
    val proPurchaseToken: String? = null,
    @SerializedName("proProductId")
    val proProductId: String? = null,
    @SerializedName("rewardNonce")
    val rewardNonce: String? = null,
    @SerializedName("ageBand")
    val ageBand: String? = null
)

data class BibleContextDto(
    @SerializedName("bookId")
    val bookId: String? = null,
    @SerializedName("chapterNumber")
    val chapterNumber: Int? = null,
    @SerializedName("verseNumber")
    val verseNumber: Int? = null,
    @SerializedName("translation")
    val translation: String? = null,
    @SerializedName("verseText")
    val verseText: String? = null,
    @SerializedName("language")
    val language: String? = null,
    @SerializedName("bookDisplayName")
    val bookDisplayName: String? = null
)

data class AiHistoryItemDto(
    @SerializedName("role")
    val role: String,
    @SerializedName("content")
    val content: String
)

data class AiChatResponseDto(
    @SerializedName("id")
    val id: String? = null,
    @SerializedName("reply")
    val reply: String? = null,
    @SerializedName("message")
    val message: String? = null,
    @SerializedName("provider")
    val provider: String? = null,
    @SerializedName("success")
    val success: Boolean? = true,
    @SerializedName("references")
    val references: List<BibleReferenceDto>? = null,
    @SerializedName("quota")
    val quota: AiQuotaDto? = null
) {
    /**
     * Resolves the canonical AI response text across backend contract revisions
     */
    val resolvedText: String
        get() = (reply ?: message ?: "").trim()
}

data class BibleReferenceDto(
    @SerializedName("bookId")
    val bookId: String,
    @SerializedName("chapter")
    val chapter: Int,
    @SerializedName("verseStart")
    val verseStart: Int,
    @SerializedName("verseEnd")
    val verseEnd: Int? = null
)

data class BillingVerificationRequestDto(
    @SerializedName("purchaseToken")
    val purchaseToken: String,
    @SerializedName("productId")
    val productId: String,
    @SerializedName("packageName")
    val packageName: String
)

data class BillingVerificationResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("verified")
    val verified: Boolean = false,
    @SerializedName("isPro")
    val isPro: Boolean = false,
    @SerializedName("productId")
    val productId: String? = null,
    @SerializedName("planName")
    val planName: String? = null,
    @SerializedName("entitlement")
    val entitlement: String? = null,
    @SerializedName("expiryTimeMillis")
    val expiryTimeMillis: Long? = null,
    @SerializedName("purchaseState")
    val purchaseState: String? = null,
    @SerializedName("subscriptionState")
    val subscriptionState: String? = null,
    @SerializedName("autoRenewing")
    val autoRenewing: Boolean? = null,
    @SerializedName("isCanceled")
    val isCanceled: Boolean = false,
    @SerializedName("isExpired")
    val isExpired: Boolean = false,
    @SerializedName("isGracePeriod")
    val isGracePeriod: Boolean = false,
    @SerializedName("isAccountHold")
    val isAccountHold: Boolean = false,
    @SerializedName("infrastructureStatus")
    val infrastructureStatus: String? = null,
    @SerializedName("errorCode")
    val errorCode: String? = null,
    @SerializedName("message")
    val message: String? = null
)

data class AiQuotaRequestDto(
    @SerializedName("proPurchaseToken")
    val proPurchaseToken: String? = null,
    @SerializedName("proProductId")
    val proProductId: String? = null,
    @SerializedName("ageBand")
    val ageBand: String? = null
)

data class AiQuotaDto(
    @SerializedName("tier")
    val tier: String = "FREE",
    @SerializedName("limit")
    val limit: Int = 3,
    @SerializedName("used")
    val used: Int = 0,
    @SerializedName("reserved")
    val reserved: Int = 0,
    @SerializedName("remaining")
    val remaining: Int = 3,
    @SerializedName("dateKey")
    val dateKey: String = "",
    @SerializedName("resetAtIso")
    val resetAtIso: String = "",
    @SerializedName("resetAtMillis")
    val resetAtMillis: Long = 0L,
    @SerializedName("requiresRewardedAd")
    val requiresRewardedAd: Boolean = true,
    @SerializedName("ssvConfigured")
    val ssvConfigured: Boolean = false,
    @SerializedName("providerAvailable")
    val providerAvailable: Boolean = true,
    @SerializedName("entitlementSource")
    val entitlementSource: String? = null,
    @SerializedName("isReviewerAccess")
    val isReviewerAccess: Boolean = false,
    @SerializedName("aiEligibilityBasis")
    val aiEligibilityBasis: String? = null,
    @SerializedName("aiEligible")
    val aiEligible: Boolean = false,
    @SerializedName("declaredAgeBand")
    val declaredAgeBand: String? = null,
    @SerializedName("effectiveEligibilityBand")
    val effectiveEligibilityBand: String? = null,
    @SerializedName("ageVerificationStatus")
    val ageVerificationStatus: String? = null,
    @SerializedName("verificationSource")
    val verificationSource: String? = null,
    @SerializedName("isAgeVerified")
    val isAgeVerified: Boolean = false,
    @SerializedName("adAgeEligible")
    val adAgeEligible: Boolean = false,
    @SerializedName("analyticsAgeEligible")
    val analyticsAgeEligible: Boolean = false,
    @SerializedName("personalizationAllowed")
    val personalizationAllowed: Boolean = false,
    @SerializedName("aiAccessReason")
    val aiAccessReason: String? = null,
    @SerializedName("ageEligibilityReason")
    val ageEligibilityReason: String? = null,
    @SerializedName("agePolicyStoreUnavailable")
    val agePolicyStoreUnavailable: Boolean = false,
    @SerializedName("liveAiEnabled")
    val liveAiEnabled: Boolean? = null,
    @SerializedName("localAnswers")
    val localAnswers: LocalAnswerQuotaDto? = null,
    @SerializedName("stories")
    val stories: StoryQuotaDto? = null
)

data class AiQuotaResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("quota")
    val quota: AiQuotaDto? = null
)

data class RewardIntentRequestDto(
    @SerializedName("clientMessageId")
    val clientMessageId: String,
    @SerializedName("message")
    val message: String,
    @SerializedName("ageBand")
    val ageBand: String? = null
)

data class RewardIntentResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("rewardNonce")
    val rewardNonce: String? = null,
    @SerializedName("userId")
    val userId: String? = null,
    @SerializedName("clientMessageId")
    val clientMessageId: String? = null,
    @SerializedName("status")
    val status: String? = null,
    @SerializedName("expiresAtMillis")
    val expiresAtMillis: Long? = null,
    @SerializedName("errorCode")
    val errorCode: String? = null,
    @SerializedName("message")
    val message: String? = null,
    @SerializedName("quota")
    val quota: AiQuotaDto? = null
)

data class RewardStatusResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("found")
    val found: Boolean = false,
    @SerializedName("rewardNonce")
    val rewardNonce: String? = null,
    @SerializedName("status")
    val status: String? = null,
    @SerializedName("verified")
    val verified: Boolean = false,
    @SerializedName("expiresAtMillis")
    val expiresAtMillis: Long? = null
)

// --- Bible Stories Monetization DTOs (separate from AI quota/rewards) ---
data class StoryQuotaDto(
    @SerializedName("isPro") val isPro: Boolean = false,
    @SerializedName("unlimited") val unlimited: Boolean = false,
    @SerializedName("dailyLimit") val dailyLimit: Int? = 3,
    @SerializedName("used") val used: Int = 0,
    @SerializedName("reserved") val reserved: Int = 0,
    @SerializedName("remaining") val remaining: Int? = 3,
    @SerializedName("resetAtMillis") val resetAtMillis: Long? = null,
    @SerializedName("unlockedStoryCount") val unlockedStoryCount: Int = 0
)

data class StoryQuotaResponseDto(
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("quota") val quota: StoryQuotaDto? = null
)

data class StoryEntitlementsResponseDto(
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("unlockedStoryIds") val unlockedStoryIds: List<String> = emptyList(),
    @SerializedName("quota") val quota: StoryQuotaDto? = null
)

data class StoryRewardIntentRequestDto(
    @SerializedName("storyId") val storyId: String
)

data class StoryRewardIntentResponseDto(
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("adRequired") val adRequired: Boolean = true,
    @SerializedName("alreadyUnlocked") val alreadyUnlocked: Boolean = false,
    @SerializedName("rewardNonce") val rewardNonce: String? = null,
    @SerializedName("userId") val userId: String? = null,
    @SerializedName("storyId") val storyId: String? = null,
    @SerializedName("expiresAtMillis") val expiresAtMillis: Long? = null,
    @SerializedName("errorCode") val errorCode: String? = null,
    @SerializedName("message") val message: String? = null,
    @SerializedName("quota") val quota: StoryQuotaDto? = null
)

data class StoryReleaseIntentRequestDto(
    @SerializedName("rewardNonce") val rewardNonce: String
)

data class StoryRewardStatusResponseDto(
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("found") val found: Boolean = false,
    @SerializedName("status") val status: String? = null,
    @SerializedName("verified") val verified: Boolean = false,
    @SerializedName("storyId") val storyId: String? = null
)

data class AccountDeletionSummaryDto(
    @SerializedName("firebaseAuthDeleted")
    val firebaseAuthDeleted: Boolean = false,
    @SerializedName("userQuotaDeleted")
    val userQuotaDeleted: Boolean = false,
    @SerializedName("rewardIntentsDeleted")
    val rewardIntentsDeleted: Int? = null,
    @SerializedName("transactionsDeleted")
    val transactionsDeleted: Int? = null,
    @SerializedName("antiReplayHashesRetained")
    val antiReplayHashesRetained: Int? = null,
    @SerializedName("agePolicyDeleted")
    val agePolicyDeleted: Boolean? = null,
    @SerializedName("ageCorrectionRequestsDeleted")
    val ageCorrectionRequestsDeleted: Int? = null
)

data class AccountDeletionResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("errorCode")
    val errorCode: String? = null,
    @SerializedName("retrySafe")
    val retrySafe: Boolean = false,
    @SerializedName("message")
    val message: String? = null,
    @SerializedName("deleted")
    val deleted: AccountDeletionSummaryDto? = null
)

data class AiReportRequestDto(
    @SerializedName("messageId")
    val messageId: String,
    @SerializedName("reason")
    val reason: String,
    @SerializedName("details")
    val details: String = "",
    @SerializedName("query")
    val query: String = "",
    @SerializedName("responseSnippet")
    val responseSnippet: String = ""
)

data class AiReportResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("flagId")
    val flagId: String? = null,
    @SerializedName("status")
    val status: String? = null,
    @SerializedName("errorCode")
    val errorCode: String? = null,
    @SerializedName("message")
    val message: String? = null
)

data class AgePolicyDto(
    @SerializedName("uid")
    val uid: String? = null,
    @SerializedName("declaredAgeBand")
    val declaredAgeBand: String? = null,
    @SerializedName("verifiedAgeBand")
    val verifiedAgeBand: String? = null,
    @SerializedName("verificationStatus")
    val verificationStatus: String? = null,
    @SerializedName("verificationSource")
    val verificationSource: String? = null,
    @SerializedName("effectiveEligibilityBand")
    val effectiveEligibilityBand: String? = null,
    @SerializedName("isAgeVerified")
    val isAgeVerified: Boolean = false,
    @SerializedName("requiresAgeVerification")
    val requiresAgeVerification: Boolean = true,
    @SerializedName("aiEligibilityBasis")
    val aiEligibilityBasis: String? = null,
    @SerializedName("aiAgeEligible")
    val aiAgeEligible: Boolean = false,
    @SerializedName("adAgeEligible")
    val adAgeEligible: Boolean = false,
    @SerializedName("analyticsAgeEligible")
    val analyticsAgeEligible: Boolean = false,
    @SerializedName("personalizationAllowed")
    val personalizationAllowed: Boolean = false
)

data class AgePolicyResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("agePolicy")
    val agePolicy: AgePolicyDto? = null,
    @SerializedName("errorCode")
    val errorCode: String? = null,
    @SerializedName("message")
    val message: String? = null
)

data class AgePolicyDeclareRequestDto(
    @SerializedName("declaredAgeBand")
    val declaredAgeBand: String
)

data class AgeCorrectionRequestDto(
    @SerializedName("requestedAgeBand")
    val requestedAgeBand: String,
    @SerializedName("reason")
    val reason: String = ""
)

data class AgeCorrectionResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("requestId")
    val requestId: String? = null,
    @SerializedName("status")
    val status: String? = null,
    @SerializedName("errorCode")
    val errorCode: String? = null,
    @SerializedName("message")
    val message: String? = null
)

data class AgeVerificationProviderDto(
    @SerializedName("id")
    val id: String = "",
    @SerializedName("enabled")
    val enabled: Boolean = false,
    @SerializedName("configured")
    val configured: Boolean = false,
    @SerializedName("isFallback")
    val isFallback: Boolean = false
)

data class AgePolicyProvidersResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("verificationStatus")
    val verificationStatus: String? = null,
    @SerializedName("isAgeVerified")
    val isAgeVerified: Boolean = false,
    @SerializedName("providers")
    val providers: List<AgeVerificationProviderDto> = emptyList()
)

data class AgeKeyChallengeResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("provider")
    val provider: String? = null,
    @SerializedName("nonce")
    val nonce: String? = null,
    @SerializedName("state")
    val state: String? = null,
    @SerializedName("authorizationUrl")
    val authorizationUrl: String? = null,
    @SerializedName("expiresAtMillis")
    val expiresAtMillis: Long? = null,
    @SerializedName("errorCode")
    val errorCode: String? = null
)

data class AgeKeyVerifyResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("verificationState")
    val verificationState: String? = null,
    @SerializedName("reason")
    val reason: String? = null,
    @SerializedName("fallbackRequired")
    val fallbackRequired: Boolean = false,
    @SerializedName("provider")
    val provider: String? = null,
    @SerializedName("message")
    val message: String? = null,
    @SerializedName("agePolicy")
    val agePolicy: AgePolicyDto? = null,
    @SerializedName("errorCode")
    val errorCode: String? = null
)

// --- Prepared Bible Answers (independent 5/day Free, unlimited Pro, zero external AI) ---
data class LocalAnswerQuotaDto(
    @SerializedName("tier")
    val tier: String = "free",
    @SerializedName("isPro")
    val isPro: Boolean = false,
    @SerializedName("unlimited")
    val unlimited: Boolean = false,
    @SerializedName("dailyLimit")
    val dailyLimit: Int? = 5,
    @SerializedName("used")
    val used: Int = 0,
    @SerializedName("reserved")
    val reserved: Int = 0,
    @SerializedName("remaining")
    val remaining: Int? = 5,
    @SerializedName("resetAtMillis")
    val resetAtMillis: Long? = null,
    @SerializedName("unlockedAnswerCount")
    val unlockedAnswerCount: Int = 0
)

data class LocalAnswerEntitlementsResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("unlockedAnswerIds")
    val unlockedAnswerIds: List<String> = emptyList(),
    @SerializedName("quota")
    val quota: LocalAnswerQuotaDto? = null
)

data class LocalAnswerRewardIntentRequestDto(
    @SerializedName("answerId")
    val answerId: String
)

data class LocalAnswerRewardIntentResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("adRequired")
    val adRequired: Boolean = false,
    @SerializedName("alreadyUnlocked")
    val alreadyUnlocked: Boolean = false,
    @SerializedName("rewardNonce")
    val rewardNonce: String? = null,
    @SerializedName("userId")
    val userId: String? = null,
    @SerializedName("quota")
    val quota: LocalAnswerQuotaDto? = null,
    @SerializedName("errorCode")
    val errorCode: String? = null,
    @SerializedName("message")
    val message: String? = null
)

data class LocalAnswerReleaseIntentRequestDto(
    @SerializedName("rewardNonce")
    val rewardNonce: String
)

data class LocalAnswerRewardStatusResponseDto(
    @SerializedName("success")
    val success: Boolean = false,
    @SerializedName("found")
    val found: Boolean = false,
    @SerializedName("verified")
    val verified: Boolean = false,
    @SerializedName("status")
    val status: String? = null,
    @SerializedName("answerId")
    val answerId: String? = null
)

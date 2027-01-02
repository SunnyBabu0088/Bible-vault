package com.biblevault.app.data.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

interface AiApiService {
    @GET("api/health")
    suspend fun checkHealth(): Response<Map<String, Any>>

    @POST("api/ai/chat")
    suspend fun sendMessage(
        @Body request: AiChatRequestDto
    ): Response<AiChatResponseDto>

    @POST("api/v1/ai/quota")
    suspend fun fetchDailyQuota(
        @Body request: AiQuotaRequestDto
    ): Response<AiQuotaResponseDto>

    @POST("api/v1/ads/reward-intent")
    suspend fun createRewardIntent(
        @Body request: RewardIntentRequestDto
    ): Response<RewardIntentResponseDto>

    @GET("api/v1/ads/reward-status")
    suspend fun getRewardStatus(
        @Query("nonce") nonce: String
    ): Response<RewardStatusResponseDto>

    @POST("api/v1/billing/verify")
    suspend fun verifySubscription(
        @Body request: BillingVerificationRequestDto
    ): Response<BillingVerificationResponseDto>

    @POST("api/v1/user/delete")
    suspend fun deleteAccount(): Response<AccountDeletionResponseDto>

    @POST("api/v1/report-ai")
    suspend fun submitAiReport(
        @Body request: AiReportRequestDto
    ): Response<AiReportResponseDto>

    @GET("api/v1/age-policy")
    suspend fun fetchAgePolicy(): Response<AgePolicyResponseDto>

    @POST("api/v1/age-policy")
    suspend fun declareAgeBand(
        @Body request: AgePolicyDeclareRequestDto
    ): Response<AgePolicyResponseDto>

    @POST("api/v1/age-policy/correction-request")
    suspend fun submitAgeCorrectionRequest(
        @Body request: AgeCorrectionRequestDto
    ): Response<AgeCorrectionResponseDto>

    @GET("api/v1/age-policy/providers")
    suspend fun fetchAgeVerificationProviders(): Response<AgePolicyProvidersResponseDto>

    @POST("api/v1/age-policy/challenge")
    suspend fun createAgeKeyChallenge(
        @Body request: Map<String, String> = emptyMap()
    ): Response<AgeKeyChallengeResponseDto>

    @POST("api/v1/age-policy/verify")
    suspend fun verifyAgeKeyAssertion(
        @Body request: Map<String, String>
    ): Response<AgeKeyVerifyResponseDto>

    // --- Bible Stories (zero external AI usage, separate quota & SSV ledger) ---
    @GET("api/v1/stories/quota")
    suspend fun fetchStoryQuota(): Response<StoryQuotaResponseDto>

    @GET("api/v1/stories/entitlements")
    suspend fun fetchStoryEntitlements(): Response<StoryEntitlementsResponseDto>

    @POST("api/v1/stories/reward-intent")
    suspend fun createStoryRewardIntent(
        @Body request: StoryRewardIntentRequestDto
    ): Response<StoryRewardIntentResponseDto>

    @POST("api/v1/stories/release-intent")
    suspend fun releaseStoryRewardIntent(
        @Body request: StoryReleaseIntentRequestDto
    ): Response<Map<String, Any>>

    @GET("api/v1/stories/reward-status")
    suspend fun getStoryRewardStatus(
        @Query("nonce") nonce: String
    ): Response<StoryRewardStatusResponseDto>

    // --- Prepared Bible Answers (zero external AI usage, independent 5/day Free ledger) ---
    @GET("api/v1/local-answers/entitlements")
    suspend fun fetchLocalAnswerEntitlements(): Response<LocalAnswerEntitlementsResponseDto>

    @POST("api/v1/local-answers/reward-intent")
    suspend fun createLocalAnswerRewardIntent(
        @Body request: LocalAnswerRewardIntentRequestDto
    ): Response<LocalAnswerRewardIntentResponseDto>

    @POST("api/v1/local-answers/release-intent")
    suspend fun releaseLocalAnswerRewardIntent(
        @Body request: LocalAnswerReleaseIntentRequestDto
    ): Response<Map<String, Any>>

    @GET("api/v1/local-answers/reward-status")
    suspend fun getLocalAnswerRewardStatus(
        @Query("nonce") nonce: String
    ): Response<LocalAnswerRewardStatusResponseDto>
}

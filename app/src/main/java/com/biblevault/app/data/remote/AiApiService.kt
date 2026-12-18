package com.biblevault.app.data.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

interface AiApiService {
    @GET("api/health")
    suspend fun checkHealth(): Response<Map<String, Any>>

    @POST("api/ai/chat")
    suspend fun sendMessage(
        @Body request: AiChatRequestDto
    ): Response<AiChatResponseDto>

    @POST("api/v1/billing/verify")
    suspend fun verifySubscription(
        @Body request: BillingVerificationRequestDto
    ): Response<BillingVerificationResponseDto>
}

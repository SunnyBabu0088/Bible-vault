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
    val language: String? = null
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
    val references: List<BibleReferenceDto>? = null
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

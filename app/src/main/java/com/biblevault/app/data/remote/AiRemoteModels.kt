package com.biblevault.app.data.remote

import com.google.gson.annotations.SerializedName

data class AiChatRequestDto(
    @SerializedName("conversationId")
    val conversationId: String,
    @SerializedName("message")
    val message: String,
    @SerializedName("bibleContext")
    val bibleContext: BibleContextDto? = null,
    @SerializedName("history")
    val history: List<AiHistoryItemDto> = emptyList()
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
    val verseText: String? = null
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
    val reply: String,
    @SerializedName("references")
    val references: List<BibleReferenceDto>? = null
)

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

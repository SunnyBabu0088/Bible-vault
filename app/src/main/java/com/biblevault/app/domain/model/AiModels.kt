package com.biblevault.app.domain.model

data class AiConversation(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val ownerUid: String = ""
)

data class AiMessage(
    val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val references: List<BibleReference>,
    val createdAt: Long,
    val source: String = "AI_GENERATED"
)

data class BibleReference(
    val bookId: String,
    val chapter: Int,
    val verseStart: Int,
    val verseEnd: Int? = null
)

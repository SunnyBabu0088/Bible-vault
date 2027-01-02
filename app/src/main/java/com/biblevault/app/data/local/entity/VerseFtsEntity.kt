package com.biblevault.app.data.local.entity

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions

@Fts4(contentEntity = VerseEntity::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "verses_fts")
data class VerseFtsEntity(
    val text: String,
    val bookId: String,
    val translationId: String
)

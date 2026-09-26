package com.biblevault.app.domain.repository

import com.biblevault.app.domain.model.Highlight
import kotlinx.coroutines.flow.Flow

interface HighlightRepository {
    fun getAllHighlights(): Flow<List<Highlight>>
    suspend fun getHighlight(bookId: String, chapter: Int, verse: Int): Highlight?
    suspend fun addHighlight(highlight: Highlight)
    suspend fun removeHighlight(bookId: String, chapter: Int, verse: Int)
    suspend fun removeHighlightById(id: Long)
}

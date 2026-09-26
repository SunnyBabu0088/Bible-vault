package com.biblevault.app.data.repository

import com.biblevault.app.data.local.dao.HighlightDao
import com.biblevault.app.data.local.entity.HighlightEntity
import com.biblevault.app.domain.model.Highlight
import com.biblevault.app.domain.repository.HighlightRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class HighlightRepositoryImpl @Inject constructor(
    private val highlightDao: HighlightDao
) : HighlightRepository {

    override fun getAllHighlights(): Flow<List<Highlight>> {
        return highlightDao.getAllHighlights().map { entities ->
            entities.map { it.toDomainModel() }
        }
    }

    override suspend fun getHighlight(bookId: String, chapter: Int, verse: Int): Highlight? {
        return highlightDao.getHighlight(bookId, chapter, verse)?.toDomainModel()
    }

    override suspend fun addHighlight(highlight: Highlight) {
        highlightDao.insertHighlight(highlight.toEntity())
    }

    override suspend fun removeHighlight(bookId: String, chapter: Int, verse: Int) {
        highlightDao.deleteHighlight(bookId, chapter, verse)
    }

    override suspend fun removeHighlightById(id: Long) {
        highlightDao.deleteHighlightById(id)
    }

    private fun HighlightEntity.toDomainModel(): Highlight {
        return Highlight(
            id = id,
            bookId = bookId,
            chapterNumber = chapterNumber,
            verseNumber = verseNumber,
            timestamp = timestamp
        )
    }

    private fun Highlight.toEntity(): HighlightEntity {
        return HighlightEntity(
            id = id,
            bookId = bookId,
            chapterNumber = chapterNumber,
            verseNumber = verseNumber,
            timestamp = timestamp
        )
    }
}

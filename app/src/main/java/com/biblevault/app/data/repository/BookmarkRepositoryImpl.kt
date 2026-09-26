package com.biblevault.app.data.repository

import com.biblevault.app.data.local.dao.BookmarkDao
import com.biblevault.app.data.local.entity.BookmarkEntity
import com.biblevault.app.domain.model.Bookmark
import com.biblevault.app.domain.repository.BookmarkRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class BookmarkRepositoryImpl @Inject constructor(
    private val bookmarkDao: BookmarkDao
) : BookmarkRepository {

    private fun BookmarkEntity.toDomain() = Bookmark(
        id = id,
        bookId = bookId,
        chapterNumber = chapterNumber,
        verseNumber = verseNumber,
        translationId = translationId,
        createdAt = createdAt
    )

    private fun Bookmark.toEntity() = BookmarkEntity(
        id = id,
        bookId = bookId,
        chapterNumber = chapterNumber,
        verseNumber = verseNumber,
        translationId = translationId,
        createdAt = createdAt
    )

    override suspend fun addBookmark(bookmark: Bookmark) {
        bookmarkDao.insertBookmark(bookmark.toEntity())
    }

    override suspend fun removeBookmark(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String) {
        bookmarkDao.deleteBookmark(bookId, chapterNumber, verseNumber, translationId)
    }

    override suspend fun removeBookmarkById(id: Long) {
        bookmarkDao.deleteBookmarkById(id)
    }

    override fun getAllBookmarks(): Flow<List<Bookmark>> {
        return bookmarkDao.getAllBookmarks().map { list -> list.map { it.toDomain() } }
    }

    override suspend fun getBookmark(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String): Bookmark? {
        return bookmarkDao.getBookmark(bookId, chapterNumber, verseNumber, translationId)?.toDomain()
    }

    override fun getBookmarksForTranslation(translationId: String): Flow<List<Bookmark>> {
        return bookmarkDao.getBookmarksForTranslation(translationId).map { list -> list.map { it.toDomain() } }
    }
}

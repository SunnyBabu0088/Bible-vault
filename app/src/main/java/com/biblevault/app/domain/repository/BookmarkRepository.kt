package com.biblevault.app.domain.repository

import com.biblevault.app.domain.model.Bookmark
import kotlinx.coroutines.flow.Flow

interface BookmarkRepository {
    suspend fun addBookmark(bookmark: Bookmark)
    suspend fun removeBookmark(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String)
    suspend fun removeBookmarkById(id: Long)
    fun getAllBookmarks(): Flow<List<Bookmark>>
    suspend fun getBookmark(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String): Bookmark?
    fun getBookmarksForTranslation(translationId: String): Flow<List<Bookmark>>
}

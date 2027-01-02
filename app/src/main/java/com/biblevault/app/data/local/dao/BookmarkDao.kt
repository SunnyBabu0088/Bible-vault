package com.biblevault.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.biblevault.app.data.local.entity.BookmarkEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmarks(bookmarks: List<BookmarkEntity>)

    @Query("SELECT * FROM bookmarks")
    suspend fun getAllBookmarksList(): List<BookmarkEntity>

    @Query("DELETE FROM bookmarks WHERE bookId = :bookId AND chapterNumber = :chapterNumber AND verseNumber = :verseNumber AND translationId = :translationId")
    suspend fun deleteBookmark(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteBookmarkById(id: Long)

    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun getAllBookmarks(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId AND chapterNumber = :chapterNumber AND verseNumber = :verseNumber AND translationId = :translationId LIMIT 1")
    suspend fun getBookmark(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String): BookmarkEntity?

    @Query("SELECT * FROM bookmarks WHERE translationId = :translationId")
    fun getBookmarksForTranslation(translationId: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE translationId = :translationId")
    suspend fun getBookmarksListForTranslation(translationId: String): List<BookmarkEntity>

    @Query("UPDATE bookmarks SET chapterNumber = :chapterNumber, verseNumber = :verseNumber WHERE id = :id")
    suspend fun updateBookmarkReference(id: Long, chapterNumber: Int, verseNumber: Int)

    @Query("DELETE FROM bookmarks")
    suspend fun deleteAllBookmarks()
}

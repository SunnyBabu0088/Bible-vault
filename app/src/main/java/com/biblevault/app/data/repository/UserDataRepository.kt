package com.biblevault.app.data.repository

import com.biblevault.app.data.local.dao.AiDao
import com.biblevault.app.data.local.dao.BookmarkDao
import com.biblevault.app.data.local.dao.HighlightDao
import com.biblevault.app.data.local.dao.NoteDao
import com.biblevault.app.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserDataRepository @Inject constructor(
    private val bookmarkDao: BookmarkDao,
    private val noteDao: NoteDao,
    private val highlightDao: HighlightDao,
    private val aiDao: AiDao,
    private val preferencesRepository: UserPreferencesRepository
) {
    suspend fun clearAllLocalUserData(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            bookmarkDao.deleteAllBookmarks()
            noteDao.deleteAllNotes()
            highlightDao.deleteAllHighlights()
            aiDao.deleteAllMessages()
            aiDao.deleteAllConversations()
            preferencesRepository.clearUserPreferences()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun clearAiHistory(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            aiDao.deleteAllMessages()
            aiDao.deleteAllConversations()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun clearNotesAndBookmarks(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            bookmarkDao.deleteAllBookmarks()
            noteDao.deleteAllNotes()
            highlightDao.deleteAllHighlights()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

package com.biblevault.app.data.repository

import android.content.ContentResolver
import android.net.Uri
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.data.local.dao.AiDao
import com.biblevault.app.data.local.dao.BookmarkDao
import com.biblevault.app.data.local.dao.HighlightDao
import com.biblevault.app.data.local.dao.NoteDao
import com.biblevault.app.data.local.entity.BookmarkEntity
import com.biblevault.app.data.local.entity.HighlightEntity
import com.biblevault.app.data.local.entity.NoteEntity
import com.biblevault.app.data.preferences.UserPreferencesRepository
import com.biblevault.app.domain.model.*
import com.google.gson.Gson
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
    private val preferencesRepository: UserPreferencesRepository,
    private val authRepository: AuthRepository
) {
    suspend fun exportBackupToUri(contentResolver: ContentResolver, uri: Uri): Result<BackupExportResult> = withContext(Dispatchers.IO) {
        try {
            val bookmarks = bookmarkDao.getAllBookmarksList().map {
                BackupBookmark(it.bookId, it.chapterNumber, it.verseNumber, it.translationId, it.createdAt)
            }
            val highlights = highlightDao.getAllHighlightsList().map {
                BackupHighlight(it.bookId, it.chapterNumber, it.verseNumber, it.timestamp)
            }
            val notes = noteDao.getAllNotesList().map {
                BackupNote(it.bookId, it.chapterNumber, it.verseNumber, it.translationId, it.content, it.createdAt, it.updatedAt)
            }
            val backupData = BibleBackupData(
                version = 1,
                app = "BibleNova AI",
                exportedAt = System.currentTimeMillis(),
                bookmarks = bookmarks,
                highlights = highlights,
                notes = notes
            )
            val jsonString = Gson().toJson(backupData)
            contentResolver.openOutputStream(uri)?.use { outputStream ->
                outputStream.write(jsonString.toByteArray(Charsets.UTF_8))
                outputStream.flush()
            } ?: return@withContext Result.failure(IllegalStateException("Could not open destination for backup export."))

            Result.success(
                BackupExportResult(
                    exportedBookmarks = bookmarks.size,
                    exportedHighlights = highlights.size,
                    exportedNotes = notes.size
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importBackupFromUri(contentResolver: ContentResolver, uri: Uri): Result<BackupRestoreResult> = withContext(Dispatchers.IO) {
        try {
            val jsonString = contentResolver.openInputStream(uri)?.use { inputStream ->
                inputStream.bufferedReader(Charsets.UTF_8).readText()
            } ?: return@withContext Result.failure(IllegalStateException("Could not read backup file."))

            val backupData = try {
                Gson().fromJson(jsonString, BibleBackupData::class.java)
            } catch (e: Exception) {
                return@withContext Result.failure(IllegalArgumentException("Invalid JSON structure in backup: ${e.message}"))
            } ?: return@withContext Result.failure(IllegalArgumentException("Empty or invalid backup data."))

            if (backupData.app != "BibleNova AI" && backupData.app != "BibleVault") {
                return@withContext Result.failure(IllegalArgumentException("Unrecognized backup file. Expected BibleNova AI backup."))
            }

            val bookmarkEntities = backupData.bookmarks.map {
                BookmarkEntity(
                    bookId = it.bookId,
                    chapterNumber = it.chapterNumber,
                    verseNumber = it.verseNumber,
                    translationId = it.translationId,
                    createdAt = it.createdAt
                )
            }
            val highlightEntities = backupData.highlights.map {
                HighlightEntity(
                    bookId = it.bookId,
                    chapterNumber = it.chapterNumber,
                    verseNumber = it.verseNumber,
                    timestamp = it.timestamp
                )
            }
            val noteEntities = backupData.notes.map {
                NoteEntity(
                    bookId = it.bookId,
                    chapterNumber = it.chapterNumber,
                    verseNumber = it.verseNumber,
                    translationId = it.translationId,
                    content = it.content,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt
                )
            }

            if (bookmarkEntities.isNotEmpty()) {
                bookmarkDao.insertBookmarks(bookmarkEntities)
            }
            if (highlightEntities.isNotEmpty()) {
                highlightDao.insertHighlights(highlightEntities)
            }
            if (noteEntities.isNotEmpty()) {
                val existingNotes = noteDao.getAllNotesList()
                val notesToInsert = noteEntities.filter { newNote ->
                    existingNotes.none { existing ->
                        existing.bookId == newNote.bookId &&
                        existing.chapterNumber == newNote.chapterNumber &&
                        existing.verseNumber == newNote.verseNumber &&
                        existing.content == newNote.content
                    }
                }
                if (notesToInsert.isNotEmpty()) {
                    noteDao.insertNotes(notesToInsert)
                }
            }

            Result.success(
                BackupRestoreResult(
                    restoredBookmarks = bookmarkEntities.size,
                    restoredHighlights = highlightEntities.size,
                    restoredNotes = noteEntities.size
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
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
            val uid = authRepository.currentUser?.uid
            if (uid.isNullOrBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Please sign in to clear your AI conversation history.")
                )
            }
            aiDao.deleteMessagesForUser(uid)
            aiDao.deleteConversationsForUser(uid)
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

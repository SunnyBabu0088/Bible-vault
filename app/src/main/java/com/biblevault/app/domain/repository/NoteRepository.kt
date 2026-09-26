package com.biblevault.app.domain.repository

import com.biblevault.app.domain.model.Note
import kotlinx.coroutines.flow.Flow

interface NoteRepository {
    suspend fun addNote(note: Note)
    suspend fun updateNote(note: Note)
    suspend fun removeNoteById(id: Long)
    fun getAllNotes(): Flow<List<Note>>
    fun getNotesForVerse(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String): Flow<List<Note>>
    fun getNotesForVerseAllTranslations(bookId: String, chapterNumber: Int, verseNumber: Int): Flow<List<Note>>
}

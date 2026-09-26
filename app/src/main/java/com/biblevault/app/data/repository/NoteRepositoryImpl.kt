package com.biblevault.app.data.repository

import com.biblevault.app.data.local.dao.NoteDao
import com.biblevault.app.data.local.entity.NoteEntity
import com.biblevault.app.domain.model.Note
import com.biblevault.app.domain.repository.NoteRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class NoteRepositoryImpl @Inject constructor(
    private val noteDao: NoteDao
) : NoteRepository {

    private fun NoteEntity.toDomain() = Note(
        id = id,
        bookId = bookId,
        chapterNumber = chapterNumber,
        verseNumber = verseNumber,
        translationId = translationId,
        content = content,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun Note.toEntity() = NoteEntity(
        id = id,
        bookId = bookId,
        chapterNumber = chapterNumber,
        verseNumber = verseNumber,
        translationId = translationId,
        content = content,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    override suspend fun addNote(note: Note) {
        noteDao.insertNote(note.toEntity())
    }

    override suspend fun updateNote(note: Note) {
        noteDao.updateNote(note.toEntity())
    }

    override suspend fun removeNoteById(id: Long) {
        noteDao.deleteNoteById(id)
    }

    override fun getAllNotes(): Flow<List<Note>> {
        return noteDao.getAllNotes().map { list -> list.map { it.toDomain() } }
    }

    override fun getNotesForVerse(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String): Flow<List<Note>> {
        return noteDao.getNotesForVerse(bookId, chapterNumber, verseNumber, translationId).map { list -> list.map { it.toDomain() } }
    }

    override fun getNotesForVerseAllTranslations(bookId: String, chapterNumber: Int, verseNumber: Int): Flow<List<Note>> {
        return noteDao.getNotesForVerseAllTranslations(bookId, chapterNumber, verseNumber).map { list -> list.map { it.toDomain() } }
    }
}

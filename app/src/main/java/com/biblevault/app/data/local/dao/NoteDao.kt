package com.biblevault.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.biblevault.app.data.local.entity.NoteEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: NoteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotes(notes: List<NoteEntity>)

    @Query("SELECT * FROM notes")
    suspend fun getAllNotesList(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE translationId = :translationId")
    suspend fun getNotesListForTranslation(translationId: String): List<NoteEntity>

    @Query("UPDATE notes SET chapterNumber = :chapterNumber, verseNumber = :verseNumber WHERE id = :id")
    suspend fun updateNoteReference(id: Long, chapterNumber: Int, verseNumber: Int)

    @Update
    suspend fun updateNote(note: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNoteById(id: Long)

    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    fun getAllNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE bookId = :bookId AND chapterNumber = :chapterNumber AND verseNumber = :verseNumber AND translationId = :translationId")
    fun getNotesForVerse(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String): Flow<List<NoteEntity>>
    
    @Query("SELECT * FROM notes WHERE bookId = :bookId AND chapterNumber = :chapterNumber AND verseNumber = :verseNumber")
    fun getNotesForVerseAllTranslations(bookId: String, chapterNumber: Int, verseNumber: Int): Flow<List<NoteEntity>>

    @Query("DELETE FROM notes")
    suspend fun deleteAllNotes()
}

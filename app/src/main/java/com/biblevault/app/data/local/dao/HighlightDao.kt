package com.biblevault.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.biblevault.app.data.local.entity.HighlightEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface HighlightDao {
    @Query("SELECT * FROM highlights ORDER BY timestamp DESC")
    fun getAllHighlights(): Flow<List<HighlightEntity>>

    @Query("SELECT * FROM highlights WHERE bookId = :bookId AND chapterNumber = :chapter AND verseNumber = :verse LIMIT 1")
    suspend fun getHighlight(bookId: String, chapter: Int, verse: Int): HighlightEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHighlight(highlight: HighlightEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHighlights(highlights: List<HighlightEntity>)

    @Query("SELECT * FROM highlights")
    suspend fun getAllHighlightsList(): List<HighlightEntity>

    @Query("DELETE FROM highlights WHERE bookId = :bookId AND chapterNumber = :chapter AND verseNumber = :verse")
    suspend fun deleteHighlight(bookId: String, chapter: Int, verse: Int)

    @Query("DELETE FROM highlights WHERE id = :id")
    suspend fun deleteHighlightById(id: Long)

    @Query("DELETE FROM highlights")
    suspend fun deleteAllHighlights()
}

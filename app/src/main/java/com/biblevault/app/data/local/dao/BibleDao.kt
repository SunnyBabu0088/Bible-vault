package com.biblevault.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import com.biblevault.app.data.local.entity.*
import kotlinx.coroutines.flow.Flow

data class BookDiagnostic(
    val bookId: String,
    val bookName: String,
    val kjvVerses: Int,
    val teluguVerses: Int
)

@Dao
interface BibleDao {
    @Query("SELECT * FROM translations")
    fun getTranslations(): Flow<List<BibleTranslationEntity>>

    @Query("SELECT * FROM books ORDER BY bookOrder ASC")
    fun getBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY number ASC")
    fun getChapters(bookId: String): Flow<List<ChapterEntity>>

    @Query("""
        SELECT b.id AS bookId, b.englishName AS bookName,
               (SELECT COUNT(*) FROM verses WHERE bookId = b.id AND translationId = 'KJV') AS kjvVerses,
               (SELECT COUNT(*) FROM verses WHERE bookId = b.id AND translationId = 'TELUGU') AS teluguVerses
        FROM books b
        ORDER BY b.bookOrder ASC
    """)
    suspend fun getBookDiagnostics(): List<BookDiagnostic>

    @Query("SELECT * FROM verses WHERE chapterId = :chapterId AND translationId = :translationId ORDER BY verseNumber ASC")
    fun getVersesByChapter(chapterId: String, translationId: String): Flow<List<VerseEntity>>

    @Query("""
        SELECT v.* FROM verses v
        INNER JOIN books b ON v.bookId = b.id
        WHERE v.translationId = :translationId AND v.text LIKE '%' || :query || '%'
        ORDER BY b.bookOrder ASC, v.chapterNumber ASC, v.verseNumber ASC
        LIMIT :limit
    """)
    fun searchVersesByTranslation(query: String, translationId: String, limit: Int = 400): Flow<List<VerseEntity>>

    @Query("""
        SELECT v.* FROM verses v
        INNER JOIN books b ON v.bookId = b.id
        WHERE v.text LIKE '%' || :query || '%'
        ORDER BY b.bookOrder ASC, v.chapterNumber ASC, v.verseNumber ASC
        LIMIT :limit
    """)
    fun searchVerses(query: String, limit: Int = 400): Flow<List<VerseEntity>>

    @Query("""
        SELECT * FROM verses
        WHERE bookId = :bookId AND chapterNumber = :chapterNumber AND verseNumber = :verseNumber AND translationId = :translationId
        LIMIT 1
    """)
    suspend fun getVerse(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String): VerseEntity?

    @Query("""
        SELECT * FROM verses
        WHERE bookId = :bookId AND chapterNumber = :chapterNumber AND verseNumber BETWEEN :verseStart AND :verseEnd AND translationId = :translationId
        ORDER BY verseNumber ASC
    """)
    suspend fun getVersesInRange(bookId: String, chapterNumber: Int, verseStart: Int, verseEnd: Int, translationId: String): List<VerseEntity>

    @Query("""
        SELECT * FROM verses
        WHERE bookId = :bookId AND chapterNumber = :chapterNumber AND translationId = :translationId
        ORDER BY verseNumber ASC
    """)
    suspend fun getChapterVersesList(bookId: String, chapterNumber: Int, translationId: String): List<VerseEntity>

    @Query("""
        SELECT v.* FROM verses v
        JOIN verses_fts f ON v.rowid = f.docid
        WHERE verses_fts MATCH :matchQuery AND v.translationId = :translationId
        LIMIT :limit
    """)
    suspend fun searchVersesFts(matchQuery: String, translationId: String, limit: Int = 60): List<VerseEntity>

    @Query("""
        SELECT v.* FROM verses v
        INNER JOIN books b ON v.bookId = b.id
        WHERE v.translationId = :translationId AND v.text LIKE '%' || :query || '%'
        ORDER BY b.bookOrder ASC, v.chapterNumber ASC, v.verseNumber ASC
        LIMIT :limit
    """)
    suspend fun searchVersesLikeList(query: String, translationId: String, limit: Int = 60): List<VerseEntity>

    @Query("SELECT COUNT(*) FROM verses")
    suspend fun getVerseCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTranslations(translations: List<BibleTranslationEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBooks(books: List<BookEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChapters(chapters: List<ChapterEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVerse(verse: VerseEntity)
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVerses(verses: List<VerseEntity>)

    @Query("DELETE FROM verses")
    suspend fun clearVerses()

    @Query("DELETE FROM verses WHERE translationId = :translationId")
    suspend fun clearVersesByTranslation(translationId: String)

    @Query("DELETE FROM chapters")
    suspend fun clearChapters()

    @Query("DELETE FROM books")
    suspend fun clearBooks()

    @Query("DELETE FROM translations")
    suspend fun clearTranslations()

    @Query("SELECT COUNT(*) FROM books")
    suspend fun getBookCount(): Int

    @Query("SELECT COUNT(*) FROM verses WHERE translationId = :translationId")
    suspend fun getVerseCount(translationId: String): Int

    @Query("SELECT COUNT(*) FROM chapters")
    suspend fun getChapterCount(): Int
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCrossReferences(refs: List<CrossReferenceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertThemes(themes: List<BibleThemeEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPeople(people: List<BiblePersonEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaces(places: List<BiblePlaceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvents(events: List<BibleEventEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVerseRelationships(rels: List<VerseRelationshipEntity>)
}

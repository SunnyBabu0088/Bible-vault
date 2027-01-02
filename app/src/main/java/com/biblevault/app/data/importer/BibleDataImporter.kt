package com.biblevault.app.data.importer

import android.content.Context
import androidx.room.withTransaction
import com.biblevault.app.data.local.BibleVaultDatabase
import com.biblevault.app.data.local.entity.*
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class JsonBook(
    val abbrev: String,
    val name: String,
    val chapters: List<List<String>>
)

data class TeluguJsonVerse(
    val verse: String,
    val text: String
)

data class TeluguJsonChapter(
    val chapter: String,
    val verses: List<TeluguJsonVerse>
)

data class TeluguJsonBook(
    val chapters: List<TeluguJsonChapter>
)

class BibleDataImporter @Inject constructor(
    private val database: BibleVaultDatabase,
    private val gson: Gson,
    @ApplicationContext private val context: Context
) {

    private val standardBookIds = listOf(
        "GEN", "EXO", "LEV", "NUM", "DEU", "JOS", "JDG", "RUT", "1SA", "2SA", 
        "1KI", "2KI", "1CH", "2CH", "EZR", "NEH", "EST", "JOB", "PSA", "PRO", 
        "ECC", "SNG", "ISA", "JER", "LAM", "EZK", "DAN", "HOS", "JOE", "AMO", 
        "OBA", "JON", "MIC", "NAH", "HAB", "ZEP", "HAG", "ZEC", "MAL",
        "MAT", "MRK", "LUK", "JHN", "ACT", "ROM", "1CO", "2CO", "GAL", "EPH", 
        "PHP", "COL", "1TH", "2TH", "1TI", "2TI", "TIT", "PHM", "HEB", "JAS", 
        "1PE", "2PE", "1JN", "2JN", "3JN", "JUD", "REV"
    )

    private val teluguBookNames = listOf(
        "ఆదికాండము", "నిర్గమకాండము", "లేవీయకాండము", "సంఖ్యాకాండము", "ద్వితీయోపదేశకాండము", "యెహోషువ", "న్యాయాధిపతులు", "రూతు", "1 సమూయేలు", "2 సమూయేలు",
        "1 రాజులు", "2 రాజులు", "1 దినవృత్తాంతములు", "2 దినవృత్తాంతములు", "ఎజ్రా", "నెహెమ్యా", "ఎస్తేరు", "యోబు", "కీర్తనలు", "సామెతలు",
        "ప్రసంగి", "పరమగీతము", "యెషయా", "యిర్మీయా", "విలాపవాక్యములు", "యెహెజ్కేలు", "దానియేలు", "హోషేయ", "యోవేలు", "ఆమోసు",
        "ఓబద్యా", "యోనా", "మీకా", "నహూము", "హబక్కూకు", "జెఫన్యా", "హగ్గయి", "జెకర్యా", "మలాకీ",
        "మత్తయి", "మార్కు", "లూకా", "యోహాను", "అపొస్తలుల కార్యములు", "రోమీయులకు", "1 కొరింథీయులకు", "2 కొరింథీయులకు", "గలతీయులకు", "ఎఫెసీయులకు",
        "ఫిలిప్పీయులకు", "కొలొస్సయులకు", "1 థెస్సలొనీకయులకు", "2 థెస్సలొనీకయులకు", "1 తిమోతికి", "2 తిమోతికి", "తీతుకు", "ఫిలేమోనుకు", "హెబ్రీయులకు", "యాకోబు",
        "1 పేతురు", "2 పేతురు", "1 యోహాను", "2 యోహాను", "3 యోహాను", "యూదా", "ప్రకటన గ్రంథము"
    )

    private val englishFileNames = listOf(
        "Genesis", "Exodus", "Leviticus", "Numbers", "Deuteronomy", "Joshua", "Judges", "Ruth", "1 Samuel", "2 Samuel", 
        "1 Kings", "2 Kings", "1 Chronicles", "2 Chronicles", "Ezra", "Nehemiah", "Esther", "Job", "Psalms", "Proverbs", 
        "Ecclesiastes", "Song of Songs", "Isaiah", "Jeremiah", "Lamentations", "Ezekiel", "Daniel", "Hosea", "Joel", "Amos", 
        "Obadiah", "Jonah", "Micah", "Nahum", "Habakkuk", "Zephaniah", "Haggai", "Zechariah", "Malachi",
        "Matthew", "Mark", "Luke", "John", "Acts", "Romans", "1 Corinthians", "2 Corinthians", "Galatians", "Ephesians", 
        "Philippians", "Colossians", "1 Thessalonians", "2 Thessalonians", "1 Timothy", "2 Timothy", "Titus", "Philemon", "Hebrews", "James", 
        "1 Peter", "2 Peter", "1 John", "2 John", "3 John", "Jude", "Revelation"
    )

    companion object {
        const val STANDARD_KJV_VERSE_COUNT = KjvVerseReferenceMigrator.STANDARD_KJV_VERSE_COUNT
    }

    suspend fun importKjvDataset() = withContext(Dispatchers.IO) {
        val dao = database.bibleDao()
        val count = dao.getVerseCount("KJV")
        
        if (count == STANDARD_KJV_VERSE_COUNT) return@withContext // Already imported full 66-book standard KJV Bible

        val jsonString = try {
            context.assets.open("seed/kjv_full.json").bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            e.printStackTrace()
            return@withContext
        }

        val type = object : TypeToken<List<JsonBook>>() {}.type
        val books: List<JsonBook> = gson.fromJson(jsonString, type)

        database.withTransaction {
            if (count == KjvVerseReferenceMigrator.LEGACY_KJV_VERSE_COUNT) {
                migrateLegacyKjvBookmarksAndNotes()
            }
            if (count > 0) {
                // Refresh only KJV rows so Telugu, bookmarks, highlights, notes, and AI history stay untouched
                dao.clearVersesByTranslation("KJV")
            }
            // 1. Insert Translation
            dao.insertTranslations(listOf(
                BibleTranslationEntity(
                    id = "KJV",
                    name = "King James Version",
                    language = "en",
                    abbreviation = "KJV",
                    license = "Public Domain"
                ),
                // Ensure Telugu metadata is present but marked empty
                BibleTranslationEntity(
                    id = "TELUGU",
                    name = "Telugu Bible",
                    language = "te",
                    abbreviation = "TEL",
                    license = "Pending/Licensed"
                )
            ))

            val bookEntities = mutableListOf<BookEntity>()
            val chapterEntities = mutableListOf<ChapterEntity>()
            val verseEntities = mutableListOf<VerseEntity>()

            books.forEachIndexed { bookIndex, jsonBook ->
                val bookId = standardBookIds.getOrNull(bookIndex) ?: return@forEachIndexed
                val testament = if (bookIndex < 39) "OT" else "NT"

                // 2. Insert Book
                bookEntities.add(
                    BookEntity(
                        id = bookId,
                        englishName = jsonBook.name,
                        teluguName = teluguBookNames.getOrElse(bookIndex) { jsonBook.name },
                        testament = testament,
                        bookOrder = bookIndex + 1,
                        chapterCount = jsonBook.chapters.size
                    )
                )

                jsonBook.chapters.forEachIndexed { chapterIndex, verses ->
                    val chapterNum = chapterIndex + 1

                    // 3. Insert Chapter
                    chapterEntities.add(
                        ChapterEntity(
                            id = "${bookId}_$chapterNum",
                            bookId = bookId,
                            number = chapterNum
                        )
                    )

                    // 4. Insert Verses
                    verses.forEachIndexed { verseIndex, text ->
                        val verseNum = verseIndex + 1
                        verseEntities.add(
                            VerseEntity(
                                id = "KJV_${bookId}_${chapterNum}_$verseNum",
                                translationId = "KJV",
                                bookId = bookId,
                                chapterId = "${bookId}_$chapterNum",
                                chapterNumber = chapterNum,
                                verseNumber = verseNum,
                                text = text
                            )
                        )
                    }
                }
            }

            // Batch insert everything efficiently
            dao.insertBooks(bookEntities)
            dao.insertChapters(chapterEntities)
            
            // Verses can be huge (31k). Let's chunk them to avoid SQLite binding limits
            verseEntities.chunked(999).forEach { chunk ->
                dao.insertVerses(chunk)
            }
        }
    }

    /**
     * Safely shifts KJV-only bookmarks and notes when upgrading from the legacy 31,100-verse
     * dataset to the standard 31,102-verse KJV dataset. Deduplicates bookmark collisions on
     * the unique (bookId, chapterNumber, verseNumber, translationId) index.
     * Highlights are left untouched because HighlightEntity has no translationId column.
     */
    private suspend fun migrateLegacyKjvBookmarksAndNotes() {
        val bookmarkDao = database.bookmarkDao()
        val kjvBookmarks = bookmarkDao.getBookmarksListForTranslation("KJV")
        val occupiedTargets = kjvBookmarks
            .map { Triple(it.bookId, it.chapterNumber, it.verseNumber) }
            .toMutableSet()

        // Sort descending so shifting +1 never collides with an unshifted neighboring row
        val sortedBookmarks = kjvBookmarks.sortedWith(
            compareByDescending<BookmarkEntity> { it.bookId }
                .thenByDescending { it.chapterNumber }
                .thenByDescending { it.verseNumber }
        )
        for (bm in sortedBookmarks) {
            val mapped = KjvVerseReferenceMigrator.migrateLegacyKjvReference(
                bm.bookId,
                bm.chapterNumber,
                bm.verseNumber
            )
            if (mapped.chapter != bm.chapterNumber || mapped.verse != bm.verseNumber) {
                val oldKey = Triple(bm.bookId, bm.chapterNumber, bm.verseNumber)
                val newKey = Triple(mapped.bookId, mapped.chapter, mapped.verse)
                occupiedTargets.remove(oldKey)
                if (newKey in occupiedTargets) {
                    // Target verse already bookmarked in KJV; remove duplicate without losing the bookmark
                    bookmarkDao.deleteBookmarkById(bm.id)
                } else {
                    bookmarkDao.updateBookmarkReference(bm.id, mapped.chapter, mapped.verse)
                    occupiedTargets.add(newKey)
                }
            }
        }

        val noteDao = database.noteDao()
        for (note in noteDao.getNotesListForTranslation("KJV")) {
            val mapped = KjvVerseReferenceMigrator.migrateLegacyKjvReference(
                note.bookId,
                note.chapterNumber,
                note.verseNumber
            )
            if (mapped.chapter != note.chapterNumber || mapped.verse != note.verseNumber) {
                noteDao.updateNoteReference(note.id, mapped.chapter, mapped.verse)
            }
        }
    }

    suspend fun importTeluguDataset() = withContext(Dispatchers.IO) {
        val dao = database.bibleDao()
        val count = dao.getVerseCount("TELUGU")
        if (count >= 30000) return@withContext // Already imported full 66-book Telugu Bible

        val verseEntities = mutableListOf<VerseEntity>()

        // 1. Ensure Translation Metadata exists
        dao.insertTranslations(listOf(
            BibleTranslationEntity(
                id = "TELUGU",
                name = "Telugu Bible",
                language = "te",
                abbreviation = "TEL",
                license = "MIT License (Arul John)"
            )
        ))

        val type = object : TypeToken<TeluguJsonBook>() {}.type

        englishFileNames.forEachIndexed { index, fileName ->
            val bookId = standardBookIds.getOrNull(index) ?: return@forEachIndexed
            
            val jsonString = try {
                context.assets.open("seed/telugu/$fileName.json").bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                e.printStackTrace()
                return@forEachIndexed // skip if file not found
            }

            val teluguBook: TeluguJsonBook = gson.fromJson(jsonString, type)

            teluguBook.chapters.forEach { chapter ->
                val chapterNum = chapter.chapter.toIntOrNull() ?: return@forEach
                
                chapter.verses.forEach { verse ->
                    val verseNum = verse.verse.toIntOrNull() ?: return@forEach
                    
                    verseEntities.add(
                        VerseEntity(
                            id = "TELUGU_${bookId}_${chapterNum}_$verseNum",
                            translationId = "TELUGU",
                            bookId = bookId,
                            chapterId = "${bookId}_$chapterNum",
                            chapterNumber = chapterNum,
                            verseNumber = verseNum,
                            text = verse.text
                        )
                    )
                }
            }
        }

        database.withTransaction {
            verseEntities.chunked(999).forEach { chunk ->
                dao.insertVerses(chunk)
            }
        }
    }
}

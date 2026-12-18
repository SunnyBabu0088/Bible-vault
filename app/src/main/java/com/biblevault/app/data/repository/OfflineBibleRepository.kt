package com.biblevault.app.data.repository

import com.biblevault.app.data.local.dao.BibleDao
import com.biblevault.app.data.mapper.toDomain
import com.biblevault.app.domain.model.*
import com.biblevault.app.domain.repository.BibleRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class OfflineBibleRepository @Inject constructor(
    private val bibleDao: BibleDao
) : BibleRepository {

    override fun getTranslations(): Flow<List<BibleTranslation>> {
        return bibleDao.getTranslations().map { entities -> entities.map { it.toDomain() } }
    }

    override fun getBooks(): Flow<List<Book>> {
        return bibleDao.getBooks().map { entities -> entities.map { it.toDomain() } }
    }

    override fun getChapters(bookId: String): Flow<List<Chapter>> {
        return bibleDao.getChapters(bookId).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override fun getVersesByChapter(chapterId: String, translationId: String): Flow<List<Verse>> {
        return bibleDao.getVersesByChapter(chapterId, translationId).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override fun searchVerses(query: String, translationId: String): Flow<List<Verse>> {
        return bibleDao.searchVersesByTranslation(query, translationId).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override suspend fun getVerseCount(): Int {
        return bibleDao.getVerseCount()
    }

    override fun getParallelChapter(bookId: String, chapterId: String): Flow<List<ParallelVerse>> {
        return kotlinx.coroutines.flow.combine(
            bibleDao.getVersesByChapter(chapterId, "TELUGU"),
            bibleDao.getVersesByChapter(chapterId, "KJV")
        ) { teluguEntities, kjvEntities ->
            // Use KJV verses as base structure since we know they exist, or Telugu if available
            val allVerseNumbers = (teluguEntities.map { it.verseNumber } + kjvEntities.map { it.verseNumber }).distinct().sorted()
            val teluguMap = teluguEntities.associateBy { it.verseNumber }
            val kjvMap = kjvEntities.associateBy { it.verseNumber }
            
            // Extract chapterNumber from any available verse (assuming the chapter exists)
            val chapterNumber = kjvEntities.firstOrNull()?.chapterNumber ?: teluguEntities.firstOrNull()?.chapterNumber ?: 1
            
            allVerseNumbers.map { verseNum ->
                val tVerse = teluguMap[verseNum]
                val kVerse = kjvMap[verseNum]
                ParallelVerse(
                    bookId = bookId,
                    chapterNumber = chapterNumber,
                    verseNumber = verseNum,
                    teluguText = tVerse?.text,
                    englishText = kVerse?.text
                )
            }
        }
    }
}

package com.biblevault.app.domain.repository

import com.biblevault.app.domain.model.*
import kotlinx.coroutines.flow.Flow

interface BibleRepository {
    fun getTranslations(): Flow<List<BibleTranslation>>
    fun getBooks(): Flow<List<Book>>
    fun getChapters(bookId: String): Flow<List<Chapter>>
    fun getVersesByChapter(chapterId: String, translationId: String): Flow<List<Verse>>
    fun searchVerses(query: String, translationId: String = "KJV"): Flow<List<Verse>>
    fun getParallelChapter(bookId: String, chapterId: String): Flow<List<ParallelVerse>>
    suspend fun getVerseCount(): Int
}

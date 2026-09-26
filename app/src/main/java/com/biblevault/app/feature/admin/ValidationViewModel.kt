package com.biblevault.app.feature.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.data.local.dao.BibleDao
import com.biblevault.app.data.local.dao.BookDiagnostic
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ValidationViewModel @Inject constructor(
    private val bibleDao: BibleDao,
    private val seeder: com.biblevault.app.data.seeder.DatabaseSeeder
) : ViewModel() {

    private val _bookCount = MutableStateFlow(0)
    val bookCount: StateFlow<Int> = _bookCount.asStateFlow()

    private val _chapterCount = MutableStateFlow(0)
    val chapterCount: StateFlow<Int> = _chapterCount.asStateFlow()

    private val _kjvVerseCount = MutableStateFlow(0)
    val kjvVerseCount: StateFlow<Int> = _kjvVerseCount.asStateFlow()

    private val _teluguVerseCount = MutableStateFlow(0)
    val teluguVerseCount: StateFlow<Int> = _teluguVerseCount.asStateFlow()

    private val _bookDiagnostics = MutableStateFlow<List<BookDiagnostic>>(emptyList())
    val bookDiagnostics: StateFlow<List<BookDiagnostic>> = _bookDiagnostics.asStateFlow()

    init {
        validateDatabase()
    }

    private fun validateDatabase() {
        viewModelScope.launch {
            _bookCount.value = bibleDao.getBookCount()
            _chapterCount.value = bibleDao.getChapterCount()
            _kjvVerseCount.value = bibleDao.getVerseCount("KJV")
            _teluguVerseCount.value = bibleDao.getVerseCount("TELUGU")
            _bookDiagnostics.value = bibleDao.getBookDiagnostics()
        }
    }

    fun resetDatabase() {
        viewModelScope.launch {
            bibleDao.clearVerses()
            bibleDao.clearChapters()
            bibleDao.clearBooks()
            bibleDao.clearTranslations()
            seeder.seedDatabaseIfEmpty()
            validateDatabase()
        }
    }
}

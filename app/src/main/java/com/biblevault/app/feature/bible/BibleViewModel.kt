package com.biblevault.app.feature.bible

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.data.seeder.DatabaseSeeder
import com.biblevault.app.data.preferences.UserPreferencesRepository
import com.biblevault.app.domain.model.*
import com.biblevault.app.domain.repository.BibleRepository
import com.biblevault.app.domain.repository.BookmarkRepository
import com.biblevault.app.domain.repository.HighlightRepository
import com.biblevault.app.domain.repository.NoteRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class BibleReaderState {
    LOADING, SELECT_TRANSLATION, SELECT_BOOK, SELECT_CHAPTER, READING, SEARCH, NOT_INSTALLED
}
enum class ReadingMode { KJV, TELUGU, BILINGUAL }

data class BibleReaderDestination(
    val bookId: String,
    val chapterNumber: Int,
    val targetVerseNumber: Int
)

@HiltViewModel
class BibleViewModel @Inject constructor(
    private val bibleRepository: BibleRepository,
    private val databaseSeeder: DatabaseSeeder,
    private val preferencesRepository: UserPreferencesRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val highlightRepository: HighlightRepository,
    private val noteRepository: NoteRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(BibleReaderState.LOADING)
    val uiState: StateFlow<BibleReaderState> = _uiState.asStateFlow()
    
    private val stateStack = ArrayDeque<BibleReaderState>()
    
    private val _verseHighlight = MutableStateFlow<BibleReaderDestination?>(null)
    val verseHighlight: StateFlow<BibleReaderDestination?> = _verseHighlight.asStateFlow()

    private val _lastReadingPosition = MutableStateFlow<LastReadingPosition?>(null)
    val lastReadingPosition: StateFlow<LastReadingPosition?> = _lastReadingPosition.asStateFlow()

    private var hasRestoredLastPosition = false
    private var saveReadingJob: Job? = null

    private fun navigateToState(newState: BibleReaderState) {
        if (_uiState.value != newState) {
            stateStack.addLast(_uiState.value)
            _uiState.value = newState
        }
    }
    
    private val _readingMode = MutableStateFlow(ReadingMode.BILINGUAL)
    val readingMode: StateFlow<ReadingMode> = _readingMode.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Verse>>(emptyList())
    val searchResults: StateFlow<List<Verse>> = _searchResults.asStateFlow()

    private val _translations = MutableStateFlow<List<BibleTranslation>>(emptyList())
    val translations: StateFlow<List<BibleTranslation>> = _translations.asStateFlow()

    private val _books = MutableStateFlow<List<Book>>(emptyList())
    val books: StateFlow<List<Book>> = _books.asStateFlow()

    private val _chapters = MutableStateFlow<List<Chapter>>(emptyList())
    val chapters: StateFlow<List<Chapter>> = _chapters.asStateFlow()

    private val _verses = MutableStateFlow<List<Verse>>(emptyList())
    val verses: StateFlow<List<Verse>> = _verses.asStateFlow()
    
    private val _parallelVerses = MutableStateFlow<List<ParallelVerse>>(emptyList())
    val parallelVerses: StateFlow<List<ParallelVerse>> = _parallelVerses.asStateFlow()

    private val _selectedTranslation = MutableStateFlow<BibleTranslation?>(null)
    val selectedTranslation: StateFlow<BibleTranslation?> = _selectedTranslation.asStateFlow()

    private val _selectedBook = MutableStateFlow<Book?>(null)
    val selectedBook: StateFlow<Book?> = _selectedBook.asStateFlow()

    private val _selectedChapter = MutableStateFlow<Chapter?>(null)
    val selectedChapter: StateFlow<Chapter?> = _selectedChapter.asStateFlow()

    private val _fontSize = MutableStateFlow(18f)
    val fontSize: StateFlow<Float> = _fontSize.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks.asStateFlow()

    private val _notes = MutableStateFlow<List<Note>>(emptyList())
    val notes: StateFlow<List<Note>> = _notes.asStateFlow()

    private val _highlights = MutableStateFlow<List<Highlight>>(emptyList())
    val highlights: StateFlow<List<Highlight>> = _highlights.asStateFlow()

    init {
        viewModelScope.launch {
            preferencesRepository.lastReadMode.collect { modeStr ->
                try {
                    _readingMode.value = ReadingMode.valueOf(modeStr)
                } catch (e: Exception) {
                    _readingMode.value = ReadingMode.BILINGUAL
                }
            }
        }
        viewModelScope.launch {
            bookmarkRepository.getAllBookmarks().collectLatest { bms ->
                _bookmarks.value = bms
            }
        }
        viewModelScope.launch {
            noteRepository.getAllNotes().collectLatest { nts ->
                _notes.value = nts
            }
        }
        viewModelScope.launch {
            highlightRepository.getAllHighlights().collectLatest { hls ->
                _highlights.value = hls
            }
        }
        viewModelScope.launch {
            preferencesRepository.lastReadingPosition.collectLatest { pos ->
                _lastReadingPosition.value = pos
            }
        }
        checkAndSeed()
    }

    private fun checkAndSeed() {
        viewModelScope.launch {
            _uiState.value = BibleReaderState.LOADING
            stateStack.clear()
            stateStack.addLast(BibleReaderState.LOADING)
            databaseSeeder.seedDatabaseIfEmpty()
            loadTranslations()
        }
    }

    private fun loadTranslations() {
        viewModelScope.launch {
            bibleRepository.getTranslations().collect { trans ->
                if (trans.isNotEmpty()) {
                    _translations.value = trans
                    val primaryId = if (_readingMode.value == ReadingMode.TELUGU) "TELUGU" else "KJV"
                    val primaryTrans = trans.find { it.id == primaryId }
                    if (primaryTrans != null) {
                        selectTranslation(primaryTrans)
                    } else {
                        if (_readingMode.value == ReadingMode.TELUGU || _readingMode.value == ReadingMode.BILINGUAL) {
                            navigateToState(BibleReaderState.NOT_INSTALLED)
                        } else {
                            selectTranslation(trans.first())
                        }
                    }
                }
            }
        }
    }
    
    fun setReadingMode(mode: ReadingMode) {
        _readingMode.value = mode
        viewModelScope.launch {
            preferencesRepository.saveReadingMode(mode.name)
        }
        val primaryId = if (mode == ReadingMode.TELUGU) "TELUGU" else "KJV"
        val primaryTrans = _translations.value.find { it.id == primaryId }
        if (primaryTrans == null && mode == ReadingMode.TELUGU) {
            navigateToState(BibleReaderState.NOT_INSTALLED)
        } else {
            val validTrans = primaryTrans ?: _translations.value.find { it.id == "KJV" }
            if (validTrans != null) {
                val currentChapter = _selectedChapter.value
                if (currentChapter != null) {
                    selectTranslation(validTrans)
                    selectChapter(currentChapter)
                } else {
                    selectTranslation(validTrans)
                }
            }
        }
    }

    fun selectTranslation(translation: BibleTranslation) {
        _selectedTranslation.value = translation
        viewModelScope.launch {
            bibleRepository.getBooks().collect { bks ->
                _books.value = bks
                if (!hasRestoredLastPosition) {
                    val saved = preferencesRepository.lastReadingPosition.first()
                    if (saved != null) {
                        hasRestoredLastPosition = true
                        jumpToVerse(BibleReaderDestination(saved.bookId, saved.chapterNumber, saved.verseNumber))
                        return@collect
                    } else {
                        hasRestoredLastPosition = true
                        navigateToState(BibleReaderState.SELECT_BOOK)
                    }
                } else {
                    navigateToState(BibleReaderState.SELECT_BOOK)
                }
            }
        }
    }

    fun selectBook(book: Book) {
        _selectedBook.value = book
        viewModelScope.launch {
            bibleRepository.getChapters(book.id).collect { chs ->
                _chapters.value = chs
                navigateToState(BibleReaderState.SELECT_CHAPTER)
            }
        }
    }

    fun selectChapter(chapter: Chapter) {
        _selectedChapter.value = chapter
        val transId = _selectedTranslation.value?.id ?: return
        val currentBook = _selectedBook.value
        val bookId = currentBook?.id ?: ""
        val bookName = currentBook?.englishName ?: bookId

        viewModelScope.launch {
            if (_readingMode.value == ReadingMode.BILINGUAL) {
                bibleRepository.getParallelChapter(bookId, chapter.id).collect { pVerses ->
                    _parallelVerses.value = pVerses
                    navigateToState(BibleReaderState.READING)
                    val targetVerse = _verseHighlight.value?.targetVerseNumber ?: 1
                    preferencesRepository.saveReadingProgress(
                        mode = _readingMode.value.name,
                        bookId = bookId,
                        bookName = bookName,
                        chapterId = chapter.id,
                        chapterNumber = chapter.number,
                        verseNumber = targetVerse
                    )
                }
            } else {
                bibleRepository.getVersesByChapter(chapter.id, transId).collect { vs ->
                    _verses.value = vs
                    navigateToState(BibleReaderState.READING)
                    val targetVerse = _verseHighlight.value?.targetVerseNumber ?: 1
                    preferencesRepository.saveReadingProgress(
                        mode = _readingMode.value.name,
                        bookId = bookId,
                        bookName = bookName,
                        chapterId = chapter.id,
                        chapterNumber = chapter.number,
                        verseNumber = targetVerse
                    )
                }
            }
        }
    }

    fun updateReadingPosition(
        bookId: String,
        bookName: String,
        chapterId: String,
        chapterNumber: Int,
        verseNumber: Int,
        scrollOffset: Int = 0
    ) {
        saveReadingJob?.cancel()
        saveReadingJob = viewModelScope.launch {
            kotlinx.coroutines.delay(600L)
            preferencesRepository.saveReadingProgress(
                mode = _readingMode.value.name,
                bookId = bookId,
                bookName = bookName,
                chapterId = chapterId,
                chapterNumber = chapterNumber,
                verseNumber = verseNumber,
                scrollOffset = scrollOffset
            )
        }
    }

    fun goBackToBookSelection() {
        navigateToState(BibleReaderState.SELECT_BOOK)
    }
    
    fun nextChapter() {
        val currentBook = _selectedBook.value ?: return
        val currentChapter = _selectedChapter.value ?: return
        
        val allChapters = _chapters.value
        val currentIndex = allChapters.indexOfFirst { it.id == currentChapter.id }
        
        if (currentIndex != -1 && currentIndex < allChapters.size - 1) {
            selectChapter(allChapters[currentIndex + 1])
        } else {
            // Need to go to next book
            val allBooks = _books.value
            val bookIndex = allBooks.indexOfFirst { it.id == currentBook.id }
            if (bookIndex != -1 && bookIndex < allBooks.size - 1) {
                val nextBook = allBooks[bookIndex + 1]
                _selectedBook.value = nextBook
                viewModelScope.launch {
                    bibleRepository.getChapters(nextBook.id).collect { chs ->
                        _chapters.value = chs
                        if (chs.isNotEmpty()) {
                            selectChapter(chs.first())
                        }
                    }
                }
            }
        }
    }
    
    fun previousChapter() {
        val currentBook = _selectedBook.value ?: return
        val currentChapter = _selectedChapter.value ?: return
        
        val allChapters = _chapters.value
        val currentIndex = allChapters.indexOfFirst { it.id == currentChapter.id }
        
        if (currentIndex > 0) {
            selectChapter(allChapters[currentIndex - 1])
        } else {
            // Need to go to previous book
            val allBooks = _books.value
            val bookIndex = allBooks.indexOfFirst { it.id == currentBook.id }
            if (bookIndex > 0) {
                val prevBook = allBooks[bookIndex - 1]
                _selectedBook.value = prevBook
                viewModelScope.launch {
                    bibleRepository.getChapters(prevBook.id).collect { chs ->
                        _chapters.value = chs
                        if (chs.isNotEmpty()) {
                            selectChapter(chs.last())
                        }
                    }
                }
            }
        }
    }

    fun openSearch() {
        navigateToState(BibleReaderState.SEARCH)
    }

    fun jumpToVerse(destination: BibleReaderDestination) {
        viewModelScope.launch {
            var bks = _books.value
            if (bks.isEmpty()) {
                bks = bibleRepository.getBooks().first()
                _books.value = bks
            }
            val book = bks.find { it.id == destination.bookId } ?: bks.firstOrNull()
            if (book != null) {
                _selectedBook.value = book
                val chs = bibleRepository.getChapters(book.id).first()
                _chapters.value = chs
                val chapter = chs.find { it.number == destination.chapterNumber } ?: chs.firstOrNull()
                if (chapter != null) {
                    navigateToState(BibleReaderState.READING)
                    _verseHighlight.value = destination
                    selectChapter(chapter)
                }
            }
        }
    }

    fun clearHighlight() {
        _verseHighlight.value = null
    }

    fun goBack() {
        if (stateStack.isNotEmpty()) {
            val previousState = stateStack.removeLast()
            // In case the last state was the same as current (e.g., pushed by mistake), try again
            if (previousState == _uiState.value && stateStack.isNotEmpty()) {
                _uiState.value = stateStack.removeLast()
            } else {
                _uiState.value = previousState
            }
        } else {
            // Default fallback if stack is empty
            when (_uiState.value) {
                BibleReaderState.READING -> _uiState.value = BibleReaderState.SELECT_CHAPTER
                BibleReaderState.SELECT_CHAPTER -> _uiState.value = BibleReaderState.SELECT_BOOK
                BibleReaderState.SELECT_BOOK -> {
                    if (_translations.value.size > 1) {
                        _uiState.value = BibleReaderState.SELECT_TRANSLATION
                    }
                }
                BibleReaderState.SEARCH -> _uiState.value = BibleReaderState.READING
                BibleReaderState.NOT_INSTALLED -> {
                     _readingMode.value = ReadingMode.KJV
                     val primaryTrans = _translations.value.find { it.id == "KJV" }
                     if(primaryTrans != null) selectTranslation(primaryTrans)
                }
                else -> {}
            }
        }
    }


    fun performSearch(query: String) {
        _searchQuery.value = query
        viewModelScope.launch {
            if (query.isNotBlank()) {
                bibleRepository.searchVerses(query).collect { results ->
                    _searchResults.value = results
                }
            } else {
                _searchResults.value = emptyList()
            }
        }
    }

    fun increaseFontSize() {
        if (_fontSize.value < 32f) _fontSize.value += 2f
    }

    fun decreaseFontSize() {
        if (_fontSize.value > 12f) _fontSize.value -= 2f
    }

    fun toggleBookmark(verse: Verse) {
        viewModelScope.launch {
            val existing = bookmarkRepository.getBookmark(verse.bookId, verse.chapterNumber, verse.verseNumber, verse.translationId)
            if (existing != null) {
                bookmarkRepository.removeBookmark(verse.bookId, verse.chapterNumber, verse.verseNumber, verse.translationId)
            } else {
                bookmarkRepository.addBookmark(
                    Bookmark(
                        bookId = verse.bookId,
                        chapterNumber = verse.chapterNumber,
                        verseNumber = verse.verseNumber,
                        translationId = verse.translationId
                    )
                )
            }
        }
    }

    fun addNote(verse: Verse, content: String) {
        viewModelScope.launch {
            noteRepository.addNote(
                Note(
                    bookId = verse.bookId,
                    chapterNumber = verse.chapterNumber,
                    verseNumber = verse.verseNumber,
                    translationId = verse.translationId,
                    content = content
                )
            )
        }
    }

    fun toggleHighlight(bookId: String, chapterNumber: Int, verseNumber: Int) {
        viewModelScope.launch {
            val existing = highlightRepository.getHighlight(bookId, chapterNumber, verseNumber)
            if (existing != null) {
                highlightRepository.removeHighlight(bookId, chapterNumber, verseNumber)
            } else {
                highlightRepository.addHighlight(
                    Highlight(
                        bookId = bookId,
                        chapterNumber = chapterNumber,
                        verseNumber = verseNumber
                    )
                )
            }
        }
    }
}

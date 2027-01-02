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
import com.biblevault.app.feature.bible.voice.BibleVoiceReader
import com.biblevault.app.feature.bible.voice.VoiceReadingState
import com.biblevault.app.feature.bible.voice.VoiceVerse
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.biblevault.app.domain.model.BibleSearchResult

enum class BibleReaderState {
    LOADING, SELECT_TRANSLATION, SELECT_BOOK, SELECT_CHAPTER, READING, SEARCH, NOT_INSTALLED
}
enum class ReadingMode { KJV, TELUGU, BILINGUAL }

data class BibleReaderDestination(
    val bookId: String,
    val chapterNumber: Int,
    val targetVerseNumber: Int,
    val translationId: String? = null
)

@HiltViewModel
class BibleViewModel @Inject constructor(
    private val bibleRepository: BibleRepository,
    private val databaseSeeder: DatabaseSeeder,
    private val preferencesRepository: UserPreferencesRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val highlightRepository: HighlightRepository,
    private val noteRepository: NoteRepository,
    private val voiceReader: BibleVoiceReader,
    private val offlineAnswerEngine: com.biblevault.app.core.offline.OfflineBibleAnswerEngine
) : ViewModel() {

    private val _uiState = MutableStateFlow(BibleReaderState.LOADING)
    val uiState: StateFlow<BibleReaderState> = _uiState.asStateFlow()
    
    private val stateStack = ArrayDeque<BibleReaderState>()
    
    private val _verseHighlight = MutableStateFlow<BibleReaderDestination?>(null)
    val verseHighlight: StateFlow<BibleReaderDestination?> = _verseHighlight.asStateFlow()

    // ── Voice Reading State Management ───────────────────────
    val voiceReadingState: StateFlow<VoiceReadingState> = voiceReader.state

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

    private var searchJob: Job? = null

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchTranslationId = MutableStateFlow("KJV")
    val searchTranslationId: StateFlow<String> = _searchTranslationId.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _searchResults = MutableStateFlow<List<BibleSearchResult>>(emptyList())
    val searchResults: StateFlow<List<BibleSearchResult>> = _searchResults.asStateFlow()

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

    // In-memory tracking of dismissed metadata row (no-op: visibility is reactive per-chapter without permanent dismissal)
    private val _dismissedBookMetadataIds = MutableStateFlow<Set<String>>(emptySet())
    val dismissedBookMetadataIds: StateFlow<Set<String>> = _dismissedBookMetadataIds.asStateFlow()

    fun dismissBookMetadata(bookId: String?, bookName: String? = null) {
        // No-op: scrolling does not permanently disable the chapter 1 historical information feature
    }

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
        voiceReader.onChapterCompleted = { bookId, finishedChapterNumber ->
            viewModelScope.launch {
                loadAndPlayNextChapter(bookId, finishedChapterNumber)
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
        stopVoiceReading()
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
        stopVoiceReading()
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
        stopVoiceReading()
        _selectedBook.value = book
        viewModelScope.launch {
            bibleRepository.getChapters(book.id).collect { chs ->
                _chapters.value = chs
                navigateToState(BibleReaderState.SELECT_CHAPTER)
            }
        }
    }

    fun selectChapter(chapter: Chapter, stopVoice: Boolean = true) {
        if (stopVoice) {
            stopVoiceReading()
        }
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
        stopVoiceReading()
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
        stopVoiceReading()
        val currentLang = if (_readingMode.value == ReadingMode.TELUGU) "TELUGU" else "KJV"
        _searchTranslationId.value = currentLang
        navigateToState(BibleReaderState.SEARCH)
        if (_searchQuery.value.isNotBlank()) {
            performSearch(_searchQuery.value, currentLang)
        }
    }

    fun setSearchTranslation(translationId: String) {
        if (_searchTranslationId.value != translationId) {
            _searchTranslationId.value = translationId
            if (_searchQuery.value.isNotBlank()) {
                performSearch(_searchQuery.value, translationId)
            }
        }
    }

    fun jumpToVerse(destination: BibleReaderDestination) {
        stopVoiceReading()
        viewModelScope.launch {
            if (destination.translationId != null) {
                val targetTrans = _translations.value.find { it.id == destination.translationId }
                if (targetTrans != null) {
                    _selectedTranslation.value = targetTrans
                    if (destination.translationId == "TELUGU" && _readingMode.value == ReadingMode.KJV) {
                        _readingMode.value = ReadingMode.TELUGU
                        preferencesRepository.saveReadingMode(ReadingMode.TELUGU.name)
                    } else if (destination.translationId == "KJV" && _readingMode.value == ReadingMode.TELUGU) {
                        _readingMode.value = ReadingMode.KJV
                        preferencesRepository.saveReadingMode(ReadingMode.KJV.name)
                    }
                }
            }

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
        stopVoiceReading()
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

    fun performSearch(query: String, explicitTranslationId: String? = null) {
        _searchQuery.value = query
        searchJob?.cancel()

        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            _searchResults.value = emptyList()
            _isSearching.value = false
            return
        }

        // Auto-detect Telugu Unicode script range (\u0C00..\u0C7F)
        val hasTeluguChars = trimmed.any { it in '\u0C00'..'\u0C7F' }
        val targetTrans = explicitTranslationId
            ?: if (hasTeluguChars) "TELUGU"
            else _searchTranslationId.value

        _searchTranslationId.value = targetTrans
        _isSearching.value = true

        searchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(150) // Debounce rapid typing

            var bks = _books.value
            if (bks.isEmpty()) {
                bks = bibleRepository.getBooks().first()
                _books.value = bks
            }
            val booksMap = bks.associateBy { it.id }

            val smartResults = offlineAnswerEngine.searchVersesSmart(trimmed, targetTrans, limit = 80)
            val sourceVerses = if (smartResults.isNotEmpty()) {
                smartResults.map { v ->
                    Verse(
                        id = v.id,
                        translationId = v.translationId,
                        bookId = v.bookId,
                        chapterId = v.chapterId,
                        chapterNumber = v.chapterNumber,
                        verseNumber = v.verseNumber,
                        text = v.text
                    )
                }
            } else {
                bibleRepository.searchVerses(trimmed, targetTrans).first()
            }
            val mapped = sourceVerses.map { verse ->
                val book = booksMap[verse.bookId]
                val localizedBookName = if (targetTrans == "TELUGU") {
                    book?.teluguName ?: verse.bookId
                } else {
                    book?.englishName ?: verse.bookId
                }
                BibleSearchResult(
                    verse = verse,
                    bookName = localizedBookName,
                    referenceText = "$localizedBookName ${verse.chapterNumber}:${verse.verseNumber}",
                    testament = book?.testament ?: "OT",
                    translationId = targetTrans
                )
            }
            _searchResults.value = mapped
            _isSearching.value = false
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

    // ── Voice Reading Controls ──────────────────────────────────────

    /**
     * Start continuous scripture voice reading starting from the selected verse.
     * Enforces strict automatic language rules:
     * - KJV Mode -> English text only with English TTS voice
     * - Telugu Mode -> Telugu text only with Telugu TTS voice
     * - Parallel Mode -> Telugu text ONLY with Telugu TTS voice (never reads English in parallel)
     */
    fun startVoiceReading(selectedVerse: Verse) {
        val currentBook = _selectedBook.value
        val currentChapter = _selectedChapter.value
        val bookId = currentBook?.id ?: selectedVerse.bookId
        val chapterNumber = currentChapter?.number ?: selectedVerse.chapterNumber

        val lang = when (_readingMode.value) {
            ReadingMode.KJV -> "en"
            ReadingMode.TELUGU -> "te"
            ReadingMode.BILINGUAL -> "te" // Parallel Bible reads Telugu text ONLY
        }
        val translationId = if (_readingMode.value == ReadingMode.KJV) "KJV" else "TELUGU"
        val bookDisplayName = if (lang == "te") {
            currentBook?.teluguName?.takeIf { it.isNotBlank() } ?: currentBook?.englishName ?: bookId
        } else {
            currentBook?.englishName ?: bookId
        }

        viewModelScope.launch {
            val voiceVerses = if (_readingMode.value == ReadingMode.BILINGUAL) {
                var pList = _parallelVerses.value
                if (pList.isEmpty() || pList.firstOrNull()?.chapterNumber != chapterNumber) {
                    pList = bibleRepository.getParallelChapter(bookId, currentChapter?.id ?: selectedVerse.chapterId).firstOrNull() ?: emptyList()
                    _parallelVerses.value = pList
                }
                pList.mapNotNull { pv ->
                    val t = pv.teluguText?.trim().orEmpty()
                    if (t.isNotBlank()) VoiceVerse(pv.bookId, pv.chapterNumber, pv.verseNumber, t) else null
                }
            } else {
                var vList = _verses.value
                if (vList.isEmpty() || vList.firstOrNull()?.chapterNumber != chapterNumber) {
                    vList = bibleRepository.getVersesByChapter(currentChapter?.id ?: selectedVerse.chapterId, translationId).firstOrNull() ?: emptyList()
                    _verses.value = vList
                }
                vList.mapNotNull { v ->
                    if (v.text.isNotBlank()) VoiceVerse(v.bookId, v.chapterNumber, v.verseNumber, v.text) else null
                }
            }

            if (voiceVerses.isNotEmpty()) {
                voiceReader.startReading(
                    bookId = bookId,
                    chapterNumber = chapterNumber,
                    bookDisplayName = bookDisplayName,
                    language = lang,
                    translationId = translationId,
                    verses = voiceVerses,
                    startVerseNumber = selectedVerse.verseNumber
                )
            }
        }
    }

    /**
     * Automatically loads and proceeds to reading the subsequent chapter in the current book
     * when the final verse of the active chapter completes.
     */
    private suspend fun loadAndPlayNextChapter(bookId: String, finishedChapterNumber: Int) {
        val currentBook = _selectedBook.value ?: return
        val allChapters = _chapters.value
        val currentIndex = allChapters.indexOfFirst { it.number == finishedChapterNumber }

        if (currentIndex != -1 && currentIndex < allChapters.size - 1) {
            val nextChapter = allChapters[currentIndex + 1]
            _selectedChapter.value = nextChapter

            val lang = when (_readingMode.value) {
                ReadingMode.KJV -> "en"
                ReadingMode.TELUGU -> "te"
                ReadingMode.BILINGUAL -> "te"
            }
            val translationId = if (_readingMode.value == ReadingMode.KJV) "KJV" else "TELUGU"
            val bookDisplayName = if (lang == "te") {
                currentBook.teluguName.takeIf { it.isNotBlank() } ?: currentBook.englishName
            } else {
                currentBook.englishName
            }

            val voiceVerses = if (_readingMode.value == ReadingMode.BILINGUAL) {
                val pList = bibleRepository.getParallelChapter(currentBook.id, nextChapter.id).firstOrNull() ?: emptyList()
                _parallelVerses.value = pList
                pList.mapNotNull { pv ->
                    val t = pv.teluguText?.trim().orEmpty()
                    if (t.isNotBlank()) VoiceVerse(pv.bookId, pv.chapterNumber, pv.verseNumber, t) else null
                }
            } else {
                val vList = bibleRepository.getVersesByChapter(nextChapter.id, translationId).firstOrNull() ?: emptyList()
                _verses.value = vList
                vList.mapNotNull { v ->
                    if (v.text.isNotBlank()) VoiceVerse(v.bookId, v.chapterNumber, v.verseNumber, v.text) else null
                }
            }

            if (voiceVerses.isNotEmpty()) {
                preferencesRepository.saveReadingProgress(
                    mode = _readingMode.value.name,
                    bookId = currentBook.id,
                    bookName = bookDisplayName,
                    chapterId = nextChapter.id,
                    chapterNumber = nextChapter.number,
                    verseNumber = 1
                )
                voiceReader.startReading(
                    bookId = currentBook.id,
                    chapterNumber = nextChapter.number,
                    bookDisplayName = bookDisplayName,
                    language = lang,
                    translationId = translationId,
                    verses = voiceVerses,
                    startVerseNumber = 1
                )
            } else {
                stopVoiceReading()
            }
        } else {
            // End of book reached: stop reading smoothly
            stopVoiceReading()
        }
    }

    fun nextVoiceVerse() {
        voiceReader.next()
    }

    fun previousVoiceVerse() {
        voiceReader.previous()
    }

    fun pauseVoiceReading() {
        voiceReader.pause()
    }

    fun resumeVoiceReading() {
        voiceReader.resume()
    }

    fun stopVoiceReading() {
        voiceReader.stop()
    }

    fun seekToVoiceVerse(verseNumber: Int) {
        voiceReader.seekToVerse(verseNumber)
    }

    fun clearVoiceError() {
        voiceReader.clearError()
    }

    fun openTtsSettings(context: android.content.Context) {
        voiceReader.openTtsSettings(context)
    }

    fun isLanguageAvailable(language: String): Boolean {
        return voiceReader.isLanguageAvailable(language)
    }

    override fun onCleared() {
        super.onCleared()
        voiceReader.release()
    }
}

package com.biblevault.app.feature.bookmarks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.domain.model.Bookmark
import com.biblevault.app.domain.model.Highlight
import com.biblevault.app.domain.repository.BookmarkRepository
import com.biblevault.app.domain.repository.HighlightRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SavedTab {
    BOOKMARKS,
    HIGHLIGHTS
}

@HiltViewModel
class BookmarksViewModel @Inject constructor(
    private val bookmarkRepository: BookmarkRepository,
    private val highlightRepository: HighlightRepository
) : ViewModel() {

    private val _selectedTab = MutableStateFlow(SavedTab.BOOKMARKS)
    val selectedTab: StateFlow<SavedTab> = _selectedTab.asStateFlow()

    val bookmarks: StateFlow<List<Bookmark>> = bookmarkRepository.getAllBookmarks()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val highlights: StateFlow<List<Highlight>> = highlightRepository.getAllHighlights()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun selectTab(tab: SavedTab) {
        _selectedTab.value = tab
    }

    fun removeBookmark(id: Long) {
        viewModelScope.launch {
            bookmarkRepository.removeBookmarkById(id)
        }
    }

    fun removeHighlight(id: Long) {
        viewModelScope.launch {
            highlightRepository.removeHighlightById(id)
        }
    }
}

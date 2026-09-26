package com.biblevault.app.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.data.preferences.UserPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {
    val lastReadMode = preferencesRepository.lastReadMode.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), "KJV"
    )
    val lastBookId = preferencesRepository.lastBookId.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), ""
    )
    val lastChapterId = preferencesRepository.lastChapterId.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), ""
    )
}

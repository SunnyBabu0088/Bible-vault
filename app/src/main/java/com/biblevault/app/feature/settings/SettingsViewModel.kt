package com.biblevault.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.data.repository.UserDataRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface DeletionState {
    object Idle : DeletionState
    object InProgress : DeletionState
    data class Success(val message: String) : DeletionState
    data class Error(val error: String) : DeletionState
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val userDataRepository: UserDataRepository
) : ViewModel() {

    private val _deletionState = MutableStateFlow<DeletionState>(DeletionState.Idle)
    val deletionState: StateFlow<DeletionState> = _deletionState.asStateFlow()

    fun deleteAllUserData() {
        viewModelScope.launch {
            _deletionState.value = DeletionState.InProgress
            val result = userDataRepository.clearAllLocalUserData()
            _deletionState.value = if (result.isSuccess) {
                DeletionState.Success("All local data, notes, bookmarks, and AI conversations have been permanently deleted.")
            } else {
                DeletionState.Error(result.exceptionOrNull()?.message ?: "Failed to delete user data.")
            }
        }
    }

    fun deleteAiHistory() {
        viewModelScope.launch {
            _deletionState.value = DeletionState.InProgress
            val result = userDataRepository.clearAiHistory()
            _deletionState.value = if (result.isSuccess) {
                DeletionState.Success("All AI conversation history has been cleared.")
            } else {
                DeletionState.Error(result.exceptionOrNull()?.message ?: "Failed to clear AI history.")
            }
        }
    }

    fun deleteNotesAndBookmarks() {
        viewModelScope.launch {
            _deletionState.value = DeletionState.InProgress
            val result = userDataRepository.clearNotesAndBookmarks()
            _deletionState.value = if (result.isSuccess) {
                DeletionState.Success("All bookmarks and notes have been cleared.")
            } else {
                DeletionState.Error(result.exceptionOrNull()?.message ?: "Failed to clear bookmarks and notes.")
            }
        }
    }

    fun resetDeletionState() {
        _deletionState.value = DeletionState.Idle
    }
}

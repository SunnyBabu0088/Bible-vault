package com.biblevault.app.feature.settings

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.core.billing.SubscriptionEntitlementManager
import com.biblevault.app.data.repository.UserDataRepository
import com.biblevault.app.domain.model.BackupExportResult
import com.biblevault.app.domain.model.BackupRestoreResult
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

sealed interface BackupState {
    object Idle : BackupState
    object InProgress : BackupState
    data class ExportSuccess(val result: BackupExportResult) : BackupState
    data class RestoreSuccess(val result: BackupRestoreResult) : BackupState
    data class Error(val message: String) : BackupState
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val userDataRepository: UserDataRepository,
    private val entitlementManager: SubscriptionEntitlementManager
) : ViewModel() {

    private val _deletionState = MutableStateFlow<DeletionState>(DeletionState.Idle)
    val deletionState: StateFlow<DeletionState> = _deletionState.asStateFlow()

    private val _backupState = MutableStateFlow<BackupState>(BackupState.Idle)
    val backupState: StateFlow<BackupState> = _backupState.asStateFlow()

    fun exportBackup(contentResolver: ContentResolver, uri: Uri) {
        if (!entitlementManager.canUseManualBackup()) {
            _backupState.value = BackupState.Error("Subscribe to BibleNova AI Pro to unlock Manual Backup & Restore.")
            return
        }
        viewModelScope.launch {
            _backupState.value = BackupState.InProgress
            val res = userDataRepository.exportBackupToUri(contentResolver, uri)
            _backupState.value = if (res.isSuccess) {
                BackupState.ExportSuccess(res.getOrThrow())
            } else {
                BackupState.Error(res.exceptionOrNull()?.message ?: "Export failed.")
            }
        }
    }

    fun restoreBackup(contentResolver: ContentResolver, uri: Uri) {
        if (!entitlementManager.canUseManualBackup()) {
            _backupState.value = BackupState.Error("Subscribe to BibleNova AI Pro to unlock Manual Backup & Restore.")
            return
        }
        viewModelScope.launch {
            _backupState.value = BackupState.InProgress
            val res = userDataRepository.importBackupFromUri(contentResolver, uri)
            _backupState.value = if (res.isSuccess) {
                BackupState.RestoreSuccess(res.getOrThrow())
            } else {
                BackupState.Error(res.exceptionOrNull()?.message ?: "Restore failed.")
            }
        }
    }

    fun resetBackupState() {
        _backupState.value = BackupState.Idle
    }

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

package com.biblevault.app.core.designsystem.theme

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.data.preferences.UserPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ThemeViewModel @Inject constructor(
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    val themeMode: StateFlow<ThemeMode> = preferencesRepository.themeMode
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = ThemeMode.SYSTEM
        )

    val colorTheme: StateFlow<ColorTheme> = preferencesRepository.colorTheme
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = ColorTheme.BIBLE_CLASSIC
        )

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            preferencesRepository.saveThemeMode(mode)
        }
    }

    fun setColorTheme(theme: ColorTheme) {
        viewModelScope.launch {
            preferencesRepository.saveColorTheme(theme)
        }
    }

    fun toggleDarkLight(isCurrentlyDark: Boolean) {
        viewModelScope.launch {
            val nextMode = if (isCurrentlyDark) ThemeMode.LIGHT else ThemeMode.DARK
            preferencesRepository.saveThemeMode(nextMode)
        }
    }
}

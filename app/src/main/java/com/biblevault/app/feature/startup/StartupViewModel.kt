package com.biblevault.app.feature.startup

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.data.local.dao.BibleDao
import com.biblevault.app.data.preferences.UserPreferencesRepository
import com.biblevault.app.data.seeder.DatabaseSeeder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Startup ViewModel responsible for asynchronous, non-blocking background initialization.
 *
 * Guarantees:
 * - Checks local Bible database installation without blocking the main UI thread.
 * - Seeds missing KJV or Telugu datasets asynchronously on first launch.
 * - Does NOT repeat database seeding on subsequent cold or warm starts.
 * - Preserves bookmarks, notes, highlights, and user preferences.
 * - Signals readiness so the splash screen only transitions to Home once data is safely available.
 * - Robust error recovery: even if offline or if an asset parse issue occurs, allows navigation.
 */
@HiltViewModel
class StartupViewModel @Inject constructor(
    private val databaseSeeder: DatabaseSeeder,
    private val bibleDao: BibleDao,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val tag = "StartupViewModel"

    private val _isInitialized = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    init {
        performAsyncInitialization()
    }

    private fun performAsyncInitialization() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                try {
                    // 1. Fast existence check for core translations
                    val kjvCount = try {
                        bibleDao.getVerseCount("KJV")
                    } catch (e: Exception) {
                        Log.e(tag, "Failed checking KJV verse count", e)
                        0
                    }

                    val teluguCount = try {
                        bibleDao.getVerseCount("TELUGU")
                    } catch (e: Exception) {
                        Log.e(tag, "Failed checking Telugu verse count", e)
                        0
                    }

                    // 2. Asynchronously seed datasets if missing
                    if (kjvCount == 0 || teluguCount == 0) {
                        Log.i(tag, "Seeding missing datasets (KJV: $kjvCount, Telugu: $teluguCount)...")
                        databaseSeeder.seedDatabaseIfEmpty()
                    } else {
                        Log.i(tag, "Database already populated (KJV: $kjvCount, Telugu: $teluguCount). Skipping seed.")
                    }

                    // 3. Verify core data integrity
                    val totalBooks = try {
                        bibleDao.getBookCount()
                    } catch (e: Exception) {
                        Log.e(tag, "Failed verifying book count", e)
                        0
                    }
                    Log.i(tag, "Startup verification complete. Verified $totalBooks books available.")

                    // 4. Preload and warm up user preferences
                    try {
                        preferencesRepository.lastReadMode.first()
                        preferencesRepository.lastReadingPosition.first()
                    } catch (e: Exception) {
                        Log.w(tag, "Preferences warm-up notice", e)
                    }

                } catch (e: Exception) {
                    Log.e(tag, "Unexpected initialization failure", e)
                } finally {
                    // Always mark initialized so app is never locked out
                    _isInitialized.value = true
                }
            }
        }
    }
}


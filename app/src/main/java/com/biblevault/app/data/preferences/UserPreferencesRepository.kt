package com.biblevault.app.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.biblevault.app.core.designsystem.theme.ColorTheme
import com.biblevault.app.core.designsystem.theme.ThemeMode
import com.biblevault.app.domain.model.LastReadingPosition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

data class PersistedEntitlementSnapshot(
    val statusName: String = "FREE",
    val productId: String? = null,
    val expiryTimeMillis: Long? = null,
    val tokenHash: String? = null
)

class UserPreferencesRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>
) {
    private val LAST_READ_MODE = stringPreferencesKey("last_read_mode")
    private val LAST_BOOK_ID = stringPreferencesKey("last_book_id")
    private val LAST_BOOK_NAME = stringPreferencesKey("last_book_name")
    private val LAST_CHAPTER_ID = stringPreferencesKey("last_chapter_id")
    private val LAST_CHAPTER_NUMBER = intPreferencesKey("last_chapter_number")
    private val LAST_VERSE_NUMBER = intPreferencesKey("last_verse_number")
    private val LAST_SCROLL_OFFSET = intPreferencesKey("last_scroll_offset")
    private val LAST_UPDATED_AT = longPreferencesKey("last_updated_at")

    private val THEME_MODE = stringPreferencesKey("theme_mode")
    private val COLOR_THEME = stringPreferencesKey("color_theme")

    private val IS_PRO_USER = booleanPreferencesKey("is_pro_user")
    private val ACTIVE_SUB_PRODUCT_ID = stringPreferencesKey("active_sub_product_id")
    private val ENTITLEMENT_STATUS = stringPreferencesKey("entitlement_status")
    private val ENTITLEMENT_EXPIRY_MILLIS = longPreferencesKey("entitlement_expiry_millis")
    private val ENTITLEMENT_TOKEN_HASH = stringPreferencesKey("entitlement_token_hash")

    private fun ageBandKey(uid: String?): Preferences.Key<String> {
        val scoped = uid?.trim()?.takeIf { it.isNotBlank() } ?: "guest"
        return stringPreferencesKey("age_band_$scoped")
    }

    private fun ageGateCompletedKey(uid: String?): Preferences.Key<Boolean> {
        val scoped = uid?.trim()?.takeIf { it.isNotBlank() } ?: "guest"
        return booleanPreferencesKey("age_gate_completed_$scoped")
    }

    fun ageBandForAccount(uid: String?): Flow<String> {
        val key = ageBandKey(uid)
        return dataStore.data.map { preferences ->
            preferences[key] ?: "UNKNOWN"
        }
    }

    fun ageGateCompletedForAccount(uid: String?): Flow<Boolean> {
        val key = ageGateCompletedKey(uid)
        return dataStore.data.map { preferences ->
            preferences[key] ?: false
        }
    }

    suspend fun setAgeGateCompletedForAccount(uid: String?, completed: Boolean) {
        val key = ageGateCompletedKey(uid)
        dataStore.edit { preferences ->
            preferences[key] = completed
        }
    }

    suspend fun saveAgeBandForAccount(uid: String?, bandName: String) {
        val key = ageBandKey(uid)
        dataStore.edit { preferences ->
            preferences[key] = bandName
        }
    }

    suspend fun clearAgeBandForAccount(uid: String?) {
        val bandKey = ageBandKey(uid)
        val doneKey = ageGateCompletedKey(uid)
        dataStore.edit { preferences ->
            preferences.remove(bandKey)
            preferences.remove(doneKey)
        }
    }

    val isProUser: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[IS_PRO_USER] ?: false
    }

    val activeSubProductId: Flow<String?> = dataStore.data.map { preferences ->
        preferences[ACTIVE_SUB_PRODUCT_ID]
    }

    val entitlementSnapshot: Flow<PersistedEntitlementSnapshot> = dataStore.data.map { preferences ->
        PersistedEntitlementSnapshot(
            statusName = preferences[ENTITLEMENT_STATUS] ?: "FREE",
            productId = preferences[ACTIVE_SUB_PRODUCT_ID],
            expiryTimeMillis = preferences[ENTITLEMENT_EXPIRY_MILLIS],
            tokenHash = preferences[ENTITLEMENT_TOKEN_HASH]
        )
    }

    suspend fun setProSubscription(
        isPro: Boolean,
        productId: String? = null,
        statusName: String? = null,
        expiryTimeMillis: Long? = null,
        tokenHash: String? = null
    ) {
        dataStore.edit { preferences ->
            preferences[IS_PRO_USER] = isPro
            if (productId != null) {
                preferences[ACTIVE_SUB_PRODUCT_ID] = productId
            } else {
                preferences.remove(ACTIVE_SUB_PRODUCT_ID)
            }
            if (statusName != null) {
                preferences[ENTITLEMENT_STATUS] = statusName
            }
            if (expiryTimeMillis != null) {
                preferences[ENTITLEMENT_EXPIRY_MILLIS] = expiryTimeMillis
            }
            if (tokenHash != null) {
                preferences[ENTITLEMENT_TOKEN_HASH] = tokenHash
            } else if (statusName == "FREE") {
                preferences.remove(ENTITLEMENT_TOKEN_HASH)
            }
        }
    }

    val lastReadMode: Flow<String> = dataStore.data.map { preferences ->
        preferences[LAST_READ_MODE] ?: "BILINGUAL"
    }

    val lastBookId: Flow<String> = dataStore.data.map { preferences ->
        preferences[LAST_BOOK_ID] ?: ""
    }
    
    val lastChapterId: Flow<String> = dataStore.data.map { preferences ->
        preferences[LAST_CHAPTER_ID] ?: ""
    }

    val lastReadingPosition: Flow<LastReadingPosition?> = dataStore.data.map { preferences ->
        val bookId = preferences[LAST_BOOK_ID]
        val chapterNum = preferences[LAST_CHAPTER_NUMBER]
        if (!bookId.isNullOrBlank() && chapterNum != null && chapterNum > 0) {
            LastReadingPosition(
                bookId = bookId,
                bookName = preferences[LAST_BOOK_NAME] ?: bookId,
                chapterNumber = chapterNum,
                verseNumber = preferences[LAST_VERSE_NUMBER] ?: 1,
                readingMode = preferences[LAST_READ_MODE] ?: "BILINGUAL",
                scrollOffset = preferences[LAST_SCROLL_OFFSET] ?: 0,
                updatedAt = preferences[LAST_UPDATED_AT] ?: System.currentTimeMillis()
            )
        } else {
            null
        }
    }

    val themeMode: Flow<ThemeMode> = dataStore.data.map { preferences ->
        val raw = preferences[THEME_MODE] ?: "SYSTEM"
        try {
            ThemeMode.valueOf(raw)
        } catch (e: Exception) {
            ThemeMode.SYSTEM
        }
    }

    val colorTheme: Flow<ColorTheme> = dataStore.data.map { preferences ->
        val raw = preferences[COLOR_THEME] ?: "BIBLE_CLASSIC"
        try {
            ColorTheme.valueOf(raw)
        } catch (e: Exception) {
            ColorTheme.BIBLE_CLASSIC
        }
    }

    suspend fun saveThemeMode(mode: ThemeMode) {
        dataStore.edit { preferences ->
            preferences[THEME_MODE] = mode.name
        }
    }

    suspend fun saveColorTheme(theme: ColorTheme) {
        dataStore.edit { preferences ->
            preferences[COLOR_THEME] = theme.name
        }
    }

    suspend fun saveReadingProgress(
        mode: String,
        bookId: String,
        bookName: String,
        chapterId: String,
        chapterNumber: Int,
        verseNumber: Int = 1,
        scrollOffset: Int = 0
    ) {
        dataStore.edit { preferences ->
            preferences[LAST_READ_MODE] = mode
            preferences[LAST_BOOK_ID] = bookId
            preferences[LAST_BOOK_NAME] = bookName
            preferences[LAST_CHAPTER_ID] = chapterId
            preferences[LAST_CHAPTER_NUMBER] = chapterNumber
            preferences[LAST_VERSE_NUMBER] = verseNumber
            preferences[LAST_SCROLL_OFFSET] = scrollOffset
            preferences[LAST_UPDATED_AT] = System.currentTimeMillis()
        }
    }

    suspend fun saveReadingMode(mode: String) {
        dataStore.edit { preferences ->
            preferences[LAST_READ_MODE] = mode
        }
    }

    suspend fun clearUserPreferences() {
        dataStore.edit { preferences ->
            preferences.clear()
        }
    }
}

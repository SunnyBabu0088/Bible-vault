package com.biblevault.app.core.stories

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.biblevault.app.core.offline.OfflineBibleQueryNormalizer
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class StoryPendingReward(
    val nonce: String,
    val uid: String,
    val storyId: String,
    val createdAtMs: Long,
    val expiresAtMs: Long
)

/**
 * Isolated SQLite FTS4 storage for Bible Stories (`bible_stories.db`).
 *
 * - Never modifies `biblevault_db` user data (notes, bookmarks, highlights, chats).
 * - Lazy background indexing off the main thread (`Dispatchers.IO`).
 * - Account-scoped bookmarks, reading progress, permanent rewarded unlocks, and pending SSV recovery.
 */
@Singleton
class StorySqliteStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gson: Gson
) {
    private val helper = StoriesDbHelper(context)
    private val storyListType = object : TypeToken<List<StoryEntry>>() {}.type
    private val stringListType = object : TypeToken<List<String>>() {}.type
    private val langContentType = object : TypeToken<StoryLanguageContent>() {}.type

    @Volatile
    private var indexed = false
    private val lock = Any()

    fun ensureIndexed() {
        if (indexed) return
        synchronized(lock) {
            if (indexed) return
            try {
                val manifest = loadManifest() ?: return
                val db = helper.writableDatabase
                val curVer = getMeta(db, META_VERSION)?.toIntOrNull() ?: 0
                val curCount = countTable(db, TABLE_STORIES)
                if (curVer != manifest.contentVersion || curCount == 0) {
                    rebuild(db, manifest)
                }
                indexed = true
            } catch (_: Exception) {}
        }
    }

    private fun loadManifest(): StoryManifest? {
        return try {
            context.assets.open(MANIFEST_PATH).bufferedReader(Charsets.UTF_8).use {
                gson.fromJson(it.readText(), StoryManifest::class.java)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun rebuild(db: SQLiteDatabase, manifest: StoryManifest) {
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM $TABLE_FTS")
            db.execSQL("DELETE FROM $TABLE_STORIES")

            val ins = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE_STORIES (
                    id, book_id, book_name_en, book_name_te, testament,
                    chapter, verse_start, verse_end, ref_en, ref_te,
                    category, est_minutes, characters_json, related_json,
                    keywords_json, aliases_en_json, aliases_te_json, aliases_rom_json,
                    review_status, content_version, title_en, title_te,
                    en_json, te_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            val ftsIns = db.compileStatement("INSERT INTO $TABLE_FTS (story_id, search_text) VALUES (?, ?)")

            for (batch in manifest.batches) {
                val list: List<StoryEntry> = try {
                    context.assets.open(batch.path).bufferedReader(Charsets.UTF_8).use {
                        gson.fromJson(it.readText(), storyListType) ?: emptyList()
                    }
                } catch (_: Exception) {
                    emptyList()
                }
                for (s in list) {
                    ins.clearBindings()
                    ins.bindString(1, s.id)
                    ins.bindString(2, s.bookId)
                    ins.bindString(3, s.bookNameEn)
                    ins.bindString(4, s.bookNameTe)
                    ins.bindString(5, s.testament)
                    ins.bindLong(6, s.chapter.toLong())
                    ins.bindLong(7, s.verseStart.toLong())
                    ins.bindLong(8, s.verseEnd.toLong())
                    ins.bindString(9, s.referenceLabelEn)
                    ins.bindString(10, s.referenceLabelTe)
                    ins.bindString(11, s.category)
                    ins.bindLong(12, s.estimatedMinutes.toLong())
                    ins.bindString(13, gson.toJson(s.characters))
                    ins.bindString(14, gson.toJson(s.relatedStoryIds))
                    ins.bindString(15, gson.toJson(s.keywords))
                    ins.bindString(16, gson.toJson(s.aliasesEn))
                    ins.bindString(17, gson.toJson(s.aliasesTe))
                    ins.bindString(18, gson.toJson(s.aliasesRom))
                    ins.bindString(19, s.reviewStatus)
                    ins.bindLong(20, s.contentVersion.toLong())
                    ins.bindString(21, s.en.title)
                    ins.bindString(22, s.te.title)
                    ins.bindString(23, gson.toJson(s.en))
                    ins.bindString(24, gson.toJson(s.te))
                    ins.executeInsert()

                    val searchText = buildString {
                        append(s.en.title).append(' ').append(s.te.title).append(' ')
                        append(s.bookNameEn).append(' ').append(s.bookNameTe).append(' ')
                        append(s.category).append(' ')
                        s.characters.forEach { append(it).append(' ') }
                        s.keywords.forEach { append(it).append(' ') }
                        s.aliasesEn.forEach { append(it).append(' ') }
                        s.aliasesTe.forEach { append(it).append(' ') }
                        s.aliasesRom.forEach { append(it).append(' ') }
                    }
                    ftsIns.clearBindings()
                    ftsIns.bindString(1, s.id)
                    ftsIns.bindString(2, searchText)
                    ftsIns.executeInsert()
                }
            }
            setMeta(db, META_VERSION, manifest.contentVersion.toString())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getAllStories(approvedOnly: Boolean): List<StoryEntry> {
        ensureIndexed()
        return try {
            val db = helper.readableDatabase
            val where = if (approvedOnly) " WHERE review_status = '${StoryReviewStatus.APPROVED}'" else ""
            val out = ArrayList<StoryEntry>()
            db.rawQuery("SELECT * FROM $TABLE_STORIES$where ORDER BY rowid ASC", null).use { c ->
                while (c.moveToNext()) out.add(readStory(c))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getStoryById(storyId: String, approvedOnly: Boolean): StoryEntry? {
        ensureIndexed()
        return try {
            val db = helper.readableDatabase
            val clause = if (approvedOnly) " AND review_status = '${StoryReviewStatus.APPROVED}'" else ""
            db.rawQuery("SELECT * FROM $TABLE_STORIES WHERE id = ?$clause LIMIT 1", arrayOf(storyId)).use { c ->
                if (c.moveToFirst()) readStory(c) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun searchStories(query: String, approvedOnly: Boolean, limit: Int = 30): List<StoryEntry> {
        ensureIndexed()
        val trimmed = query.trim()
        if (trimmed.isBlank()) return getAllStories(approvedOnly)
        val ftsExpr = OfflineBibleQueryNormalizer.buildFtsMatchQuery(OfflineBibleQueryNormalizer.expandTokens(trimmed))
        if (ftsExpr.isBlank()) return emptyList()
        return try {
            val db = helper.readableDatabase
            val clause = if (approvedOnly) " AND s.review_status = '${StoryReviewStatus.APPROVED}'" else ""
            val out = ArrayList<StoryEntry>()
            db.rawQuery(
                """
                SELECT s.* FROM $TABLE_STORIES s
                JOIN $TABLE_FTS f ON f.story_id = s.id
                WHERE $TABLE_FTS MATCH ?$clause
                LIMIT $limit
                """.trimIndent(),
                arrayOf(ftsExpr)
            ).use { c ->
                while (c.moveToNext()) out.add(readStory(c))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    // --- Account-scoped permanent rewarded unlocks ---
    fun getUnlockedIds(uid: String): Set<String> {
        if (uid.isBlank()) return emptySet()
        ensureIndexed()
        return try {
            val db = helper.readableDatabase
            val set = LinkedHashSet<String>()
            db.rawQuery("SELECT story_id FROM $TABLE_UNLOCKS WHERE uid = ?", arrayOf(uid)).use { c ->
                while (c.moveToNext()) set.add(c.getString(0))
            }
            set
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun saveUnlockedIds(uid: String, storyIds: Collection<String>, nowMs: Long = System.currentTimeMillis()) {
        if (uid.isBlank()) return
        ensureIndexed()
        try {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                for (id in storyIds) {
                    val cv = ContentValues().apply {
                        put("uid", uid)
                        put("story_id", id)
                        put("unlocked_at", nowMs)
                    }
                    db.insertWithOnConflict(TABLE_UNLOCKS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (_: Exception) {}
    }

    fun replaceUnlockedIds(uid: String, storyIds: Collection<String>, nowMs: Long = System.currentTimeMillis()) {
        if (uid.isBlank()) return
        ensureIndexed()
        try {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                db.delete(TABLE_UNLOCKS, "uid = ?", arrayOf(uid))
                for (id in storyIds) {
                    val cv = ContentValues().apply {
                        put("uid", uid)
                        put("story_id", id)
                        put("unlocked_at", nowMs)
                    }
                    db.insertWithOnConflict(TABLE_UNLOCKS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (_: Exception) {}
    }

    // --- Account-scoped bookmarks ---
    fun getBookmarkedIds(uid: String): Set<String> {
        ensureIndexed()
        return try {
            val db = helper.readableDatabase
            val set = LinkedHashSet<String>()
            db.rawQuery("SELECT story_id FROM $TABLE_BOOKMARKS WHERE uid = ? ORDER BY created_at DESC", arrayOf(uid)).use { c ->
                while (c.moveToNext()) set.add(c.getString(0))
            }
            set
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun toggleBookmark(uid: String, storyId: String): Boolean {
        ensureIndexed()
        val db = helper.writableDatabase
        val exists = db.rawQuery(
            "SELECT 1 FROM $TABLE_BOOKMARKS WHERE uid = ? AND story_id = ? LIMIT 1",
            arrayOf(uid, storyId)
        ).use { it.moveToFirst() }
        return if (exists) {
            db.delete(TABLE_BOOKMARKS, "uid = ? AND story_id = ?", arrayOf(uid, storyId))
            false
        } else {
            val cv = ContentValues().apply {
                put("uid", uid)
                put("story_id", storyId)
                put("created_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict(TABLE_BOOKMARKS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            true
        }
    }

    // --- Account-scoped reading progress ---
    fun saveProgress(uid: String, progress: StoryProgress) {
        ensureIndexed()
        try {
            val cv = ContentValues().apply {
                put("uid", uid)
                put("story_id", progress.storyId)
                put("last_mode", progress.lastMode)
                put("paragraph_index", progress.paragraphIndex)
                put("last_read_at", progress.lastReadAtMs)
                put("completed", if (progress.completed) 1 else 0)
            }
            helper.writableDatabase.insertWithOnConflict(TABLE_PROGRESS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {}
    }

    fun getProgressList(uid: String): List<StoryProgress> {
        ensureIndexed()
        return try {
            val out = ArrayList<StoryProgress>()
            helper.readableDatabase.rawQuery(
                "SELECT story_id, last_mode, paragraph_index, last_read_at, completed FROM $TABLE_PROGRESS WHERE uid = ? ORDER BY last_read_at DESC",
                arrayOf(uid)
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(StoryProgress(c.getString(0), c.getString(1), c.getInt(2), c.getLong(3), c.getInt(4) == 1))
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    // --- Pending SSV reward recovery ---
    fun savePendingReward(reward: StoryPendingReward) {
        ensureIndexed()
        try {
            val cv = ContentValues().apply {
                put("nonce", reward.nonce)
                put("uid", reward.uid)
                put("story_id", reward.storyId)
                put("created_at", reward.createdAtMs)
                put("expires_at", reward.expiresAtMs)
            }
            helper.writableDatabase.insertWithOnConflict(TABLE_PENDING, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {}
    }

    fun getPendingRewardForStory(uid: String, storyId: String): StoryPendingReward? {
        ensureIndexed()
        return try {
            helper.readableDatabase.rawQuery(
                "SELECT nonce, uid, story_id, created_at, expires_at FROM $TABLE_PENDING WHERE uid = ? AND story_id = ? LIMIT 1",
                arrayOf(uid, storyId)
            ).use { c ->
                if (c.moveToFirst()) StoryPendingReward(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4)) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun deletePendingReward(nonce: String) {
        ensureIndexed()
        try {
            helper.writableDatabase.delete(TABLE_PENDING, "nonce = ?", arrayOf(nonce))
        } catch (_: Exception) {}
    }

    fun clearAccountData(uid: String) {
        if (uid.isBlank()) return
        ensureIndexed()
        try {
            val db = helper.writableDatabase
            db.delete(TABLE_UNLOCKS, "uid = ?", arrayOf(uid))
            db.delete(TABLE_BOOKMARKS, "uid = ?", arrayOf(uid))
            db.delete(TABLE_PROGRESS, "uid = ?", arrayOf(uid))
            db.delete(TABLE_PENDING, "uid = ?", arrayOf(uid))
        } catch (_: Exception) {}
    }

    fun getDbFileBytes(): Long = context.getDatabasePath(DB_NAME).takeIf { it.exists() }?.length() ?: 0L

    private fun readStory(c: android.database.Cursor): StoryEntry {
        return StoryEntry(
            id = c.getString(0),
            bookId = c.getString(1),
            bookNameEn = c.getString(2),
            bookNameTe = c.getString(3),
            testament = c.getString(4),
            chapter = c.getInt(5),
            verseStart = c.getInt(6),
            verseEnd = c.getInt(7),
            referenceLabelEn = c.getString(8),
            referenceLabelTe = c.getString(9),
            category = c.getString(10),
            estimatedMinutes = c.getInt(11),
            characters = gson.fromJson(c.getString(12), stringListType) ?: emptyList(),
            relatedStoryIds = gson.fromJson(c.getString(13), stringListType) ?: emptyList(),
            keywords = gson.fromJson(c.getString(14), stringListType) ?: emptyList(),
            aliasesEn = gson.fromJson(c.getString(15), stringListType) ?: emptyList(),
            aliasesTe = gson.fromJson(c.getString(16), stringListType) ?: emptyList(),
            aliasesRom = gson.fromJson(c.getString(17), stringListType) ?: emptyList(),
            reviewStatus = c.getString(18),
            contentVersion = c.getInt(19),
            en = gson.fromJson(c.getString(22), langContentType) ?: StoryLanguageContent(),
            te = gson.fromJson(c.getString(23), langContentType) ?: StoryLanguageContent()
        )
    }

    private fun countTable(db: SQLiteDatabase, t: String): Int =
        db.rawQuery("SELECT COUNT(*) FROM $t", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    private fun getMeta(db: SQLiteDatabase, key: String): String? =
        db.rawQuery("SELECT value FROM $TABLE_META WHERE key = ? LIMIT 1", arrayOf(key)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    private fun setMeta(db: SQLiteDatabase, key: String, value: String) {
        val cv = ContentValues().apply { put("key", key); put("value", value) }
        db.insertWithOnConflict(TABLE_META, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private class StoriesDbHelper(ctx: Context) : SQLiteOpenHelper(ctx, DB_NAME, null, DB_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE_META (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_STORIES (
                    id TEXT PRIMARY KEY, book_id TEXT NOT NULL, book_name_en TEXT NOT NULL,
                    book_name_te TEXT NOT NULL, testament TEXT NOT NULL,
                    chapter INTEGER NOT NULL, verse_start INTEGER NOT NULL, verse_end INTEGER NOT NULL,
                    ref_en TEXT NOT NULL, ref_te TEXT NOT NULL, category TEXT NOT NULL,
                    est_minutes INTEGER NOT NULL, characters_json TEXT NOT NULL, related_json TEXT NOT NULL,
                    keywords_json TEXT NOT NULL, aliases_en_json TEXT NOT NULL, aliases_te_json TEXT NOT NULL,
                    aliases_rom_json TEXT NOT NULL, review_status TEXT NOT NULL, content_version INTEGER NOT NULL,
                    title_en TEXT NOT NULL, title_te TEXT NOT NULL, en_json TEXT NOT NULL, te_json TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_st_book ON $TABLE_STORIES(book_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_st_test ON $TABLE_STORIES(testament)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_st_cat ON $TABLE_STORIES(category)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_st_status ON $TABLE_STORIES(review_status)")
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(story_id, search_text, tokenize=unicode61)")
            db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE_UNLOCKS (uid TEXT NOT NULL, story_id TEXT NOT NULL, unlocked_at INTEGER NOT NULL, PRIMARY KEY(uid, story_id))")
            db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE_BOOKMARKS (uid TEXT NOT NULL, story_id TEXT NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(uid, story_id))")
            db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE_PROGRESS (uid TEXT NOT NULL, story_id TEXT NOT NULL, last_mode TEXT NOT NULL, paragraph_index INTEGER NOT NULL, last_read_at INTEGER NOT NULL, completed INTEGER NOT NULL, PRIMARY KEY(uid, story_id))")
            db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE_PENDING (nonce TEXT PRIMARY KEY, uid TEXT NOT NULL, story_id TEXT NOT NULL, created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = onCreate(db)
    }

    companion object {
        const val DB_NAME = "bible_stories.db"
        const val DB_VERSION = 1
        const val MANIFEST_PATH = "stories/stories_manifest.json"
        private const val META_VERSION = "content_version"
        private const val TABLE_META = "story_meta"
        private const val TABLE_STORIES = "stories"
        private const val TABLE_FTS = "stories_fts"
        private const val TABLE_UNLOCKS = "story_unlocks"
        private const val TABLE_BOOKMARKS = "story_bookmarks"
        private const val TABLE_PROGRESS = "story_progress"
        private const val TABLE_PENDING = "story_pending_rewards"
    }
}

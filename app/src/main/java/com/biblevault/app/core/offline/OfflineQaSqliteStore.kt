package com.biblevault.app.core.offline

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.biblevault.app.domain.model.BibleReference
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class OfflineKbStats(
    val kbVersion: Int,
    val totalEntries: Int,
    val totalVariations: Int,
    val approvedCount: Int,
    val unreviewedDraftCount: Int,
    val cachedPublicAnswers: Int,
    val dbFileBytes: Long
)

data class CachedPublicAnswer(
    val reply: String,
    val references: List<BibleReference>,
    val createdAtMs: Long,
    val expiresAtMs: Long
)

/**
 * Scalable SQLite FTS4 Knowledge Base store (separate from user `biblevault_db`).
 *
 * - Lazily opens & indexes `offline/bible_qa_manifest.json` batches strictly off the main thread.
 * - Keeps startup overhead at 0 ms and heap footprint tiny even when scaled to 50,000+ entries.
 * - Stores NO duplicated Scripture text—references point straight into `biblevault_db`.
 * - Separates human-`APPROVED` entries from `UNREVIEWED_DRAFT` entries via indexed `review_status`.
 * - Provides a bounded TTL-based `qa_public_cache` table strictly for safe non-personalized answers.
 */
@Singleton
class OfflineQaSqliteStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gson: Gson
) {
    private val helper = KbOpenHelper(context)
    private val entryListType = object : TypeToken<List<OfflineQaEntry>>() {}.type
    private val refListType = object : TypeToken<List<OfflineQaReference>>() {}.type
    private val domainRefListType = object : TypeToken<List<BibleReference>>() {}.type
    private val stringListType = object : TypeToken<List<String>>() {}.type

    @Volatile
    private var initialized = false

    private val initLock = Any()

    fun ensureIndexed() {
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return
            try {
                val manifest = loadManifest() ?: return
                val db = helper.writableDatabase
                val currentVersion = getMetaInt(db, META_KB_VERSION, 0)
                val currentCount = countTable(db, TABLE_ENTRIES)
                if (currentVersion != manifest.kbVersion || currentCount == 0) {
                    rebuildFromManifest(db, manifest)
                }
                pruneExpiredCache(db, System.currentTimeMillis())
                initialized = true
            } catch (_: Exception) {
                // Fail safely without crashing app startup or user database
            }
        }
    }

    private fun loadManifest(): OfflineQaManifest? {
        return try {
            context.assets.open(MANIFEST_PATH).bufferedReader(Charsets.UTF_8).use {
                gson.fromJson(it.readText(), OfflineQaManifest::class.java)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun rebuildFromManifest(db: SQLiteDatabase, manifest: OfflineQaManifest) {
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM $TABLE_VARIATIONS")
            db.execSQL("DELETE FROM $TABLE_FTS")
            db.execSQL("DELETE FROM $TABLE_ENTRIES")

            val entryStmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE_ENTRIES (
                    id, topic, review_status, book_id, chapter, verse_start, verse_end,
                    question_en, question_te, answer_en, answer_te,
                    references_json, aliases_json, keywords_json, norm_en, norm_te
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            val varStmt = db.compileStatement(
                "INSERT INTO $TABLE_VARIATIONS (qa_id, norm_text, raw_text) VALUES (?, ?, ?)"
            )
            val ftsStmt = db.compileStatement(
                "INSERT INTO $TABLE_FTS (qa_id, search_text) VALUES (?, ?)"
            )

            var indexedCount = 0
            var variationCount = 0
            var approvedCount = 0

            for (batch in manifest.batches) {
                val entries: List<OfflineQaEntry> = try {
                    context.assets.open(batch.path).bufferedReader(Charsets.UTF_8).use {
                        gson.fromJson(it.readText(), entryListType) ?: emptyList()
                    }
                } catch (_: Exception) {
                    emptyList()
                }

                for (e in entries) {
                    val primaryRef = e.references.firstOrNull()
                    val normEn = OfflineBibleQueryNormalizer.normalizeExact(e.questionEn)
                    val normTe = OfflineBibleQueryNormalizer.normalizeExact(e.questionTe)
                    val status = if (e.reviewStatus == OfflineQaEntry.REVIEW_APPROVED) {
                        approvedCount++
                        OfflineQaEntry.REVIEW_APPROVED
                    } else {
                        OfflineQaEntry.REVIEW_UNREVIEWED_DRAFT
                    }

                    entryStmt.clearBindings()
                    entryStmt.bindString(1, e.id)
                    entryStmt.bindString(2, e.topic)
                    entryStmt.bindString(3, status)
                    if (primaryRef != null) {
                        entryStmt.bindString(4, primaryRef.bookId)
                        entryStmt.bindLong(5, primaryRef.chapter.toLong())
                        entryStmt.bindLong(6, primaryRef.verseStart.toLong())
                        entryStmt.bindLong(7, (primaryRef.verseEnd ?: primaryRef.verseStart).toLong())
                    } else {
                        entryStmt.bindNull(4)
                        entryStmt.bindNull(5)
                        entryStmt.bindNull(6)
                        entryStmt.bindNull(7)
                    }
                    entryStmt.bindString(8, e.questionEn)
                    entryStmt.bindString(9, e.questionTe)
                    entryStmt.bindString(10, e.answerEn)
                    entryStmt.bindString(11, e.answerTe)
                    entryStmt.bindString(12, gson.toJson(e.references))
                    entryStmt.bindString(13, gson.toJson(e.romanizedAliases))
                    entryStmt.bindString(14, gson.toJson(e.keywords))
                    entryStmt.bindString(15, normEn)
                    entryStmt.bindString(16, normTe)
                    entryStmt.executeInsert()
                    indexedCount++

                    // Deduplicated variation rows for O(log N) exact lookup
                    val allVars = LinkedHashSet<String>()
                    (e.romanizedAliases as List<String>?).orEmpty().forEach { if (it.isNotBlank()) allVars.add(it.trim()) }
                    (e.variations as List<String>?).orEmpty().forEach { if (it.isNotBlank()) allVars.add(it.trim()) }

                    val seenNorms = HashSet<String>()
                    for (rawVar in allVars) {
                        val nv = OfflineBibleQueryNormalizer.normalizeExact(rawVar)
                        if (nv.isNotEmpty() && seenNorms.add(nv)) {
                            varStmt.clearBindings()
                            varStmt.bindString(1, e.id)
                            varStmt.bindString(2, nv)
                            varStmt.bindString(3, rawVar)
                            varStmt.executeInsert()
                            variationCount++
                        }
                    }

                    // Compact FTS4 search document (NO full Scripture text!)
                    val searchText = buildString {
                        append(e.questionEn).append(' ')
                        append(e.questionTe).append(' ')
                        append(e.topic).append(' ')
                        e.keywords.forEach { append(it).append(' ') }
                        allVars.forEach { append(it).append(' ') }
                    }
                    ftsStmt.clearBindings()
                    ftsStmt.bindString(1, e.id)
                    ftsStmt.bindString(2, searchText)
                    ftsStmt.executeInsert()
                }
            }

            setMeta(db, META_KB_VERSION, manifest.kbVersion.toString())
            setMeta(db, META_ENTRY_COUNT, indexedCount.toString())
            setMeta(db, META_VARIATION_COUNT, variationCount.toString())
            setMeta(db, META_APPROVED_COUNT, approvedCount.toString())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun findExact(normQuery: String, approvedOnly: Boolean = false): OfflineQaEntry? {
        if (normQuery.isBlank()) return null
        ensureIndexed()
        return try {
            val db = helper.readableDatabase
            val statusClause = if (approvedOnly) " AND review_status = '${OfflineQaEntry.REVIEW_APPROVED}'" else ""

            db.rawQuery(
                "SELECT * FROM $TABLE_ENTRIES WHERE (norm_en = ? OR norm_te = ?)$statusClause LIMIT 1",
                arrayOf(normQuery, normQuery)
            ).use { c ->
                if (c.moveToFirst()) return readEntry(c, emptyList())
            }

            db.rawQuery(
                """
                SELECT e.* FROM $TABLE_ENTRIES e
                INNER JOIN $TABLE_VARIATIONS v ON v.qa_id = e.id
                WHERE v.norm_text = ?$statusClause
                LIMIT 1
                """.trimIndent(),
                arrayOf(normQuery)
            ).use { c ->
                if (c.moveToFirst()) return readEntry(c, emptyList())
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    fun findByReference(
        bookId: String,
        chapter: Int,
        verseStart: Int?,
        approvedOnly: Boolean = false,
        limit: Int = 6
    ): List<OfflineQaEntry> {
        ensureIndexed()
        return try {
            val db = helper.readableDatabase
            val statusClause = if (approvedOnly) " AND review_status = '${OfflineQaEntry.REVIEW_APPROVED}'" else ""
            val sql: String
            val args: Array<String>
            if (verseStart != null) {
                sql = "SELECT * FROM $TABLE_ENTRIES WHERE book_id = ? AND chapter = ? AND ? BETWEEN verse_start AND verse_end$statusClause LIMIT $limit"
                args = arrayOf(bookId, chapter.toString(), verseStart.toString())
            } else {
                sql = "SELECT * FROM $TABLE_ENTRIES WHERE book_id = ? AND chapter = ?$statusClause LIMIT $limit"
                args = arrayOf(bookId, chapter.toString())
            }
            val out = ArrayList<OfflineQaEntry>()
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) out.add(readEntry(c, emptyList()))
            }
            // Fallback ONLY to the chapter-specific study entry (never generic BOOK_* / QA_BOOK_* notes)
            if (out.isEmpty() && verseStart != null) {
                val chapterEntryId = "CH_${bookId}_${chapter.toString().padStart(3, '0')}"
                db.rawQuery(
                    "SELECT * FROM $TABLE_ENTRIES WHERE id = ?$statusClause LIMIT 1",
                    arrayOf(chapterEntryId)
                ).use { c ->
                    while (c.moveToNext()) out.add(readEntry(c, emptyList()))
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun searchCandidates(
        ftsMatchQuery: String,
        limit: Int = 25,
        approvedOnly: Boolean = false
    ): List<OfflineQaEntry> {
        if (ftsMatchQuery.isBlank()) return emptyList()
        ensureIndexed()
        return try {
            val db = helper.readableDatabase
            val statusClause = if (approvedOnly) " AND e.review_status = '${OfflineQaEntry.REVIEW_APPROVED}'" else ""
            val out = ArrayList<OfflineQaEntry>()
            db.rawQuery(
                """
                SELECT e.* FROM $TABLE_ENTRIES e
                INNER JOIN $TABLE_FTS f ON f.qa_id = e.id
                WHERE $TABLE_FTS MATCH ?$statusClause
                LIMIT $limit
                """.trimIndent(),
                arrayOf(ftsMatchQuery)
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(readEntry(c, emptyList()))
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getCachedPublicAnswer(cacheKey: String, nowMs: Long = System.currentTimeMillis()): CachedPublicAnswer? {
        ensureIndexed()
        return try {
            val db = helper.readableDatabase
            db.rawQuery(
                "SELECT reply, references_json, created_at, expires_at FROM $TABLE_PUBLIC_CACHE WHERE cache_key = ? AND expires_at > ? LIMIT 1",
                arrayOf(cacheKey, nowMs.toString())
            ).use { c ->
                if (c.moveToFirst()) {
                    val refs: List<BibleReference> = gson.fromJson(c.getString(1), domainRefListType) ?: emptyList()
                    CachedPublicAnswer(
                        reply = c.getString(0),
                        references = refs,
                        createdAtMs = c.getLong(2),
                        expiresAtMs = c.getLong(3)
                    )
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun putCachedPublicAnswer(
        cacheKey: String,
        normQuery: String,
        lang: String,
        translation: String,
        reply: String,
        references: List<BibleReference>,
        ttlMs: Long = DEFAULT_CACHE_TTL_MS,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (reply.isBlank() || cacheKey.isBlank()) return
        ensureIndexed()
        try {
            val db = helper.writableDatabase
            val cv = ContentValues().apply {
                put("cache_key", cacheKey)
                put("norm_query", normQuery)
                put("lang", lang)
                put("translation", translation)
                put("reply", reply)
                put("references_json", gson.toJson(references))
                put("created_at", nowMs)
                put("expires_at", nowMs + ttlMs)
            }
            db.insertWithOnConflict(TABLE_PUBLIC_CACHE, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            // Keep cache bounded at MAX_CACHE_ROWS (LRU by created_at)
            db.execSQL(
                """
                DELETE FROM $TABLE_PUBLIC_CACHE
                WHERE cache_key IN (
                    SELECT cache_key FROM $TABLE_PUBLIC_CACHE
                    ORDER BY created_at DESC
                    LIMIT -1 OFFSET $MAX_CACHE_ROWS
                )
                """.trimIndent()
            )
        } catch (_: Exception) {}
    }

    fun getStats(): OfflineKbStats {
        ensureIndexed()
        val db = helper.readableDatabase
        val entries = countTable(db, TABLE_ENTRIES)
        val vars = countTable(db, TABLE_VARIATIONS)
        val approved = getMetaInt(db, META_APPROVED_COUNT, 0)
        val cached = countTable(db, TABLE_PUBLIC_CACHE)
        val kbVersion = getMetaInt(db, META_KB_VERSION, 0)
        val bytes = context.getDatabasePath(DB_NAME).takeIf { it.exists() }?.length() ?: 0L
        return OfflineKbStats(
            kbVersion = kbVersion,
            totalEntries = entries,
            totalVariations = vars,
            approvedCount = approved,
            unreviewedDraftCount = (entries - approved).coerceAtLeast(0),
            cachedPublicAnswers = cached,
            dbFileBytes = bytes
        )
    }

    private fun pruneExpiredCache(db: SQLiteDatabase, nowMs: Long) {
        try {
            db.delete(TABLE_PUBLIC_CACHE, "expires_at <= ?", arrayOf(nowMs.toString()))
        } catch (_: Exception) {}
    }

    private fun readEntry(c: android.database.Cursor, variations: List<String>): OfflineQaEntry {
        val refs: List<OfflineQaReference> = gson.fromJson(c.getString(11), refListType) ?: emptyList()
        val aliases: List<String> = gson.fromJson(c.getString(12), stringListType) ?: emptyList()
        val keywords: List<String> = gson.fromJson(c.getString(13), stringListType) ?: emptyList()
        return OfflineQaEntry(
            id = c.getString(0),
            topic = c.getString(1),
            reviewStatus = c.getString(2),
            questionEn = c.getString(7),
            questionTe = c.getString(8),
            romanizedAliases = aliases,
            answerEn = c.getString(9),
            answerTe = c.getString(10),
            references = refs,
            keywords = keywords,
            variations = variations
        )
    }

    private fun countTable(db: SQLiteDatabase, table: String): Int {
        return try {
            db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun getMetaInt(db: SQLiteDatabase, key: String, fallback: Int): Int {
        return try {
            db.rawQuery("SELECT value FROM $TABLE_META WHERE key = ? LIMIT 1", arrayOf(key)).use { c ->
                if (c.moveToFirst()) c.getString(0)?.toIntOrNull() ?: fallback else fallback
            }
        } catch (_: Exception) {
            fallback
        }
    }

    private fun setMeta(db: SQLiteDatabase, key: String, value: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        db.insertWithOnConflict(TABLE_META, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private class KbOpenHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE_META (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_ENTRIES (
                    id TEXT PRIMARY KEY,
                    topic TEXT NOT NULL,
                    review_status TEXT NOT NULL,
                    book_id TEXT,
                    chapter INTEGER,
                    verse_start INTEGER,
                    verse_end INTEGER,
                    question_en TEXT NOT NULL,
                    question_te TEXT NOT NULL,
                    answer_en TEXT NOT NULL,
                    answer_te TEXT NOT NULL,
                    references_json TEXT NOT NULL,
                    aliases_json TEXT NOT NULL,
                    keywords_json TEXT NOT NULL,
                    norm_en TEXT NOT NULL,
                    norm_te TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_qa_norm_en ON $TABLE_ENTRIES(norm_en)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_qa_norm_te ON $TABLE_ENTRIES(norm_te)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_qa_status ON $TABLE_ENTRIES(review_status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_qa_ref ON $TABLE_ENTRIES(book_id, chapter, verse_start)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_VARIATIONS (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    qa_id TEXT NOT NULL,
                    norm_text TEXT NOT NULL,
                    raw_text TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_qavar_norm ON $TABLE_VARIATIONS(norm_text)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_qavar_qaid ON $TABLE_VARIATIONS(qa_id)")
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(qa_id, search_text, tokenize=unicode61)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_PUBLIC_CACHE (
                    cache_key TEXT PRIMARY KEY,
                    norm_query TEXT NOT NULL,
                    lang TEXT NOT NULL,
                    translation TEXT NOT NULL,
                    reply TEXT NOT NULL,
                    references_json TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    expires_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_qacache_exp ON $TABLE_PUBLIC_CACHE(expires_at)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            onCreate(db)
        }
    }

    companion object {
        const val DB_NAME = "offline_qa_kb.db"
        const val DB_VERSION = 1
        const val MANIFEST_PATH = "offline/bible_qa_manifest.json"

        private const val TABLE_META = "kb_meta"
        private const val TABLE_ENTRIES = "qa_entries"
        private const val TABLE_VARIATIONS = "qa_variations"
        private const val TABLE_FTS = "qa_fts"
        private const val TABLE_PUBLIC_CACHE = "qa_public_cache"

        private const val META_KB_VERSION = "kb_version"
        private const val META_ENTRY_COUNT = "entry_count"
        private const val META_VARIATION_COUNT = "variation_count"
        private const val META_APPROVED_COUNT = "approved_count"

        const val DEFAULT_CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        const val MAX_CACHE_ROWS = 500

        fun buildPublicCacheKey(
            query: String,
            lang: String,
            translation: String,
            contextRef: String = ""
        ): String {
            val normQ = OfflineBibleQueryNormalizer.normalizeExact(query)
            val raw = "v1|$lang|$translation|${contextRef.lowercase()}|$normQ"
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

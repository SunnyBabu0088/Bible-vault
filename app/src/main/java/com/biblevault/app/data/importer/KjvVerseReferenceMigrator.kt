package com.biblevault.app.data.importer

/**
 * Pure reference mapper for migrating existing KJV-only user bookmarks and notes
 * from the legacy 31,100-verse kjv_full.json dataset to the standard 31,102-verse
 * 1769 Oxford KJV versification.
 *
 * Safety guarantees:
 * - Only apply to rows explicitly tagged with translationId = "KJV" when migrating
 *   from legacy count == 31,100.
 * - Never apply to TELUGU rows (already standard 31,102 numbering).
 * - Never blindly apply to highlights (HighlightEntity has no translationId column,
 *   so shifting could corrupt highlights created in Telugu/Parallel mode).
 */
object KjvVerseReferenceMigrator {
    const val LEGACY_KJV_VERSE_COUNT = 31100
    const val STANDARD_KJV_VERSE_COUNT = 31102

    data class VerseRef(
        val bookId: String,
        val chapter: Int,
        val verse: Int
    )

    fun migrateLegacyKjvReference(bookId: String, chapter: Int, verse: Int): VerseRef {
        return when (bookId) {
            // 6 chapters with 1 omitted verse (subsequent verses shift +1)
            "MAT" -> when {
                chapter == 2 && verse >= 16 -> VerseRef(bookId, chapter, verse + 1)
                chapter == 22 && verse >= 1 -> VerseRef(bookId, chapter, verse + 1)
                chapter == 26 && verse >= 38 -> VerseRef(bookId, chapter, verse + 1)
                else -> VerseRef(bookId, chapter, verse)
            }
            "MRK" -> when {
                chapter == 4 && verse >= 40 -> VerseRef(bookId, chapter, verse + 1)
                chapter == 7 && verse >= 11 -> VerseRef(bookId, chapter, verse + 1)
                chapter == 8 && verse >= 8 -> VerseRef(bookId, chapter, verse + 1)
                else -> VerseRef(bookId, chapter, verse)
            }
            // 4 chapters with 1 extra split verse (merged back to standard reference)
            "1SA" -> if (chapter == 20 && verse == 43) VerseRef(bookId, chapter, 42) else VerseRef(bookId, chapter, verse)
            "1KI" -> if (chapter == 22 && verse == 54) VerseRef(bookId, chapter, 53) else VerseRef(bookId, chapter, verse)
            "3JN" -> if (chapter == 1 && verse == 15) VerseRef(bookId, chapter, 14) else VerseRef(bookId, chapter, verse)
            "REV" -> if (chapter == 12 && verse == 18) VerseRef(bookId, 13, 1) else VerseRef(bookId, chapter, verse)
            else -> VerseRef(bookId, chapter, verse)
        }
    }
}

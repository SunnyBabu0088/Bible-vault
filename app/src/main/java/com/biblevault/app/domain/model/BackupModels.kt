package com.biblevault.app.domain.model

data class BibleBackupData(
    val version: Int = 1,
    val app: String = "BibleNova AI",
    val exportedAt: Long = System.currentTimeMillis(),
    val bookmarks: List<BackupBookmark> = emptyList(),
    val highlights: List<BackupHighlight> = emptyList(),
    val notes: List<BackupNote> = emptyList()
)

data class BackupBookmark(
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val translationId: String,
    val createdAt: Long
)

data class BackupHighlight(
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val timestamp: Long
)

data class BackupNote(
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val translationId: String,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long
)

data class BackupRestoreResult(
    val restoredBookmarks: Int,
    val restoredHighlights: Int,
    val restoredNotes: Int
)

data class BackupExportResult(
    val exportedBookmarks: Int,
    val exportedHighlights: Int,
    val exportedNotes: Int
)

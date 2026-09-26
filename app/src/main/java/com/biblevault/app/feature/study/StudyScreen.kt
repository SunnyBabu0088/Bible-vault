package com.biblevault.app.feature.study

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.core.navigation.Screen
import com.biblevault.app.domain.model.Bookmark
import com.biblevault.app.domain.model.Note
import com.biblevault.app.feature.bible.BibleReaderDestination
import com.biblevault.app.feature.bible.BibleViewModel
import com.biblevault.app.feature.bookmarks.BookmarksViewModel
import com.biblevault.app.feature.notes.NotesViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyScreen(
    bibleViewModel: BibleViewModel = hiltViewModel(),
    bookmarksViewModel: BookmarksViewModel = hiltViewModel(),
    notesViewModel: NotesViewModel = hiltViewModel(),
    onNavigateToVerse: (BibleReaderDestination) -> Unit = {},
    onNavigateToTab: (String) -> Unit = {},
    onNavigateToAppearance: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {}
) {
    val lastReadingPos by bibleViewModel.lastReadingPosition.collectAsState()
    val bookmarks by bookmarksViewModel.bookmarks.collectAsState()
    val notes by notesViewModel.notes.collectAsState()
    val highlights by bibleViewModel.highlights.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Study",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Settings & About",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onNavigateToAppearance) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = "Appearance & Themes",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // ── 1. CONTINUE READING (Primary Action) ─────────────────────
            item {
                Text(
                    text = "CONTINUE READING",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.secondary,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(10.dp))

                val pos = lastReadingPos
                val isPopulated = pos != null
                val bookTitle = pos?.bookName ?: "Genesis"
                val chapterNum = pos?.chapterNumber ?: 1
                val verseNum = pos?.verseNumber ?: 1

                Surface(
                    onClick = {
                        if (isPopulated) {
                            onNavigateToVerse(BibleReaderDestination(pos!!.bookId, chapterNum, verseNum))
                        } else {
                            onNavigateToVerse(BibleReaderDestination("GEN", 1, 1))
                        }
                    },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.MenuBook,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }

                        Spacer(Modifier.width(16.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bookTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (isPopulated) "Chapter $chapterNum • Verse $verseNum" else "Chapter 1",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (isPopulated) "Resume reading" else "Start reading",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }

                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "Open reader",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // ── 2. STUDY STATISTICS (Compact Row) ─────────────────────────
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CompactMetricPill(
                        icon = Icons.Rounded.AutoAwesome,
                        count = highlights.size,
                        label = "Highlights",
                        onClick = { onNavigateToTab(Screen.Bookmarks.route) },
                        modifier = Modifier.weight(1f)
                    )
                    CompactMetricPill(
                        icon = Icons.Rounded.Bookmark,
                        count = bookmarks.size,
                        label = "Bookmarks",
                        onClick = { onNavigateToTab(Screen.Bookmarks.route) },
                        modifier = Modifier.weight(1f)
                    )
                    CompactMetricPill(
                        icon = Icons.Rounded.EditNote,
                        count = notes.size,
                        label = "Notes",
                        onClick = { onNavigateToTab(Screen.Notes.route) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // ── 3. RECENT BOOKMARKS (Only when bookmarks exist) ───────────
            if (bookmarks.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "RECENT BOOKMARKS",
                        showViewAll = bookmarks.size > 3,
                        onViewAllClick = { onNavigateToTab(Screen.Bookmarks.route) }
                    )
                    Spacer(Modifier.height(8.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        bookmarks.take(3).forEach { bookmark ->
                            RecentItemRow(
                                icon = Icons.Rounded.Bookmark,
                                iconTint = MaterialTheme.colorScheme.primary,
                                title = "${bookmark.bookId} ${bookmark.chapterNumber}:${bookmark.verseNumber}",
                                subtitle = "Saved verse • ${bookmark.translationId}",
                                onClick = {
                                    onNavigateToVerse(
                                        BibleReaderDestination(
                                            bookmark.bookId,
                                            bookmark.chapterNumber,
                                            bookmark.verseNumber
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // ── 4. RECENT NOTES (Only when notes exist) ───────────────────
            if (notes.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "RECENT NOTES",
                        showViewAll = notes.size > 3,
                        onViewAllClick = { onNavigateToTab(Screen.Notes.route) }
                    )
                    Spacer(Modifier.height(8.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        notes.take(3).forEach { note ->
                            RecentItemRow(
                                icon = Icons.Rounded.EditNote,
                                iconTint = MaterialTheme.colorScheme.tertiary,
                                title = "${note.bookId} ${note.chapterNumber}:${note.verseNumber}",
                                subtitle = note.content,
                                onClick = {
                                    onNavigateToVerse(
                                        BibleReaderDestination(
                                            note.bookId,
                                            note.chapterNumber,
                                            note.verseNumber
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

// ── Minimal Components ──────────────────────────────────────────

@Composable
private fun SectionHeader(
    title: String,
    showViewAll: Boolean,
    onViewAllClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.secondary,
            letterSpacing = 1.sp
        )
        if (showViewAll) {
            Text(
                text = "View all →",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onViewAllClick)
                    .padding(4.dp)
            )
        }
    }
}

@Composable
private fun CompactMetricPill(
    icon: ImageVector,
    count: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        tonalElevation = 1.dp,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "$count $label",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RecentItemRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

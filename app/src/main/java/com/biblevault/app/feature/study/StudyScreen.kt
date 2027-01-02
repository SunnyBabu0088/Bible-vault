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
import com.biblevault.app.core.designsystem.theme.BibleVaultThemeTokens
import com.biblevault.app.feature.bookmarks.BookmarksViewModel
import com.biblevault.app.feature.bookmarks.SavedTab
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
    onNavigateToSettings: () -> Unit = {},
    onNavigateToStories: () -> Unit = {}
) {
    val lastReadingPos by bibleViewModel.lastReadingPosition.collectAsState()
    val bookmarks by bookmarksViewModel.bookmarks.collectAsState()
    val notes by notesViewModel.notes.collectAsState()
    val highlights by bibleViewModel.highlights.collectAsState()

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0.dp),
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
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                Spacer(Modifier.height(6.dp))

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
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.MenuBook,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Spacer(Modifier.width(12.dp))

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
                            Spacer(Modifier.height(2.dp))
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
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // ── 1B. BIBLE STORIES LIBRARY ────────────────────────────────
            item {
                Surface(
                    onClick = onNavigateToStories,
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.MenuBook,
                                    contentDescription = "Bible Stories",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Bible Stories",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "English & తెలుగు • Narration, Drama, Voice & Quiz",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "Open Bible Stories",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // ── 2. STUDY STATISTICS (Compact Row) ─────────────────────────
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactMetricPill(
                        icon = Icons.Rounded.AutoAwesome,
                        count = highlights.size,
                        label = "Highlights",
                        iconTint = BibleVaultThemeTokens.highlightIconGold,
                        onClick = {
                            bookmarksViewModel.selectTab(SavedTab.HIGHLIGHTS)
                            onNavigateToTab(Screen.Bookmarks.route)
                        },
                        modifier = Modifier.weight(1f)
                    )
                    CompactMetricPill(
                        icon = Icons.Rounded.Bookmark,
                        count = bookmarks.size,
                        label = "Bookmarks",
                        onClick = {
                            bookmarksViewModel.selectTab(SavedTab.BOOKMARKS)
                            onNavigateToTab(Screen.Bookmarks.route)
                        },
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

            // ── 3. EMPTY STATE HELPER (When no highlights, bookmarks, or notes) ────
            if (highlights.isEmpty() && bookmarks.isEmpty() && notes.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Start Your Study Journey",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Long-press any Bible verse to highlight in gold, bookmark for quick access, or write personal study notes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            }

            // ── 4. RECENT HIGHLIGHTS (Only when highlights exist) ──────────
            if (highlights.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "RECENT HIGHLIGHTS",
                        showViewAll = highlights.size > 3,
                        onViewAllClick = {
                            bookmarksViewModel.selectTab(SavedTab.HIGHLIGHTS)
                            onNavigateToTab(Screen.Bookmarks.route)
                        }
                    )
                    Spacer(Modifier.height(6.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        highlights.take(3).forEach { highlight ->
                            RecentItemRow(
                                icon = Icons.Rounded.AutoAwesome,
                                iconTint = BibleVaultThemeTokens.highlightIconGold,
                                title = "${highlight.bookId} ${highlight.chapterNumber}:${highlight.verseNumber}",
                                subtitle = "Highlighted scripture",
                                onClick = {
                                    onNavigateToVerse(
                                        BibleReaderDestination(
                                            highlight.bookId,
                                            highlight.chapterNumber,
                                            highlight.verseNumber
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // ── 5. RECENT BOOKMARKS (Only when bookmarks exist) ───────────
            if (bookmarks.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "RECENT BOOKMARKS",
                        showViewAll = bookmarks.size > 3,
                        onViewAllClick = {
                            bookmarksViewModel.selectTab(SavedTab.BOOKMARKS)
                            onNavigateToTab(Screen.Bookmarks.route)
                        }
                    )
                    Spacer(Modifier.height(6.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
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

            // ── 6. RECENT NOTES (Only when notes exist) ───────────────────
            if (notes.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "RECENT NOTES",
                        showViewAll = notes.size > 3,
                        onViewAllClick = { onNavigateToTab(Screen.Notes.route) }
                    )
                    Spacer(Modifier.height(6.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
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
    modifier: Modifier = Modifier,
    iconTint: Color = MaterialTheme.colorScheme.primary
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        tonalElevation = 1.dp,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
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
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

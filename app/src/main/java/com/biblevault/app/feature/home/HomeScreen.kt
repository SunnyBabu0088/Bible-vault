package com.biblevault.app.feature.home

import android.content.Intent
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Animatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import com.biblevault.app.core.designsystem.component.ThemeToggleSwitch
import com.biblevault.app.core.designsystem.theme.BibleVaultThemeTokens
import com.biblevault.app.core.designsystem.theme.LocalThemeManager
import com.biblevault.app.domain.model.AskVerseContext
import com.biblevault.app.domain.model.Book
import com.biblevault.app.domain.model.Verse
import com.biblevault.app.feature.bible.BibleReaderDestination
import com.biblevault.app.feature.bible.BibleReaderState
import com.biblevault.app.feature.bible.BibleViewModel
import com.biblevault.app.feature.bible.ChapterSelector
import com.biblevault.app.feature.bible.LoadingScreen
import com.biblevault.app.feature.bible.NotInstalledScreen
import com.biblevault.app.feature.bible.ReadingMode
import com.biblevault.app.feature.bible.SearchScreen
import com.biblevault.app.feature.bible.components.BookAuthorshipRow
import com.biblevault.app.feature.bible.components.VerseText
import com.biblevault.app.feature.bible.components.VoicePlaybackBar
import com.biblevault.app.feature.events.SeasonalEventManager
import com.biblevault.app.feature.events.data.SeasonalEventRegistry
import com.biblevault.app.feature.events.ui.CinematicRevealScreen
import com.biblevault.app.feature.events.ui.EventDetailScreen
import com.biblevault.app.feature.events.ui.SeasonalEventThumbnail

// ─────────────────────────────────────────────────────────
// HomeScreen — routes to the correct sub-screen
// All ModalBottomSheet state lives at this root level
// ─────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: BibleViewModel = hiltViewModel(),
    onNavigateToAskVerse: ((AskVerseContext) -> Unit)? = null,
    onNavigateToAppearance: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsState()
    val book by viewModel.selectedBook.collectAsState()
    val bookmarks by viewModel.bookmarks.collectAsState()
    val highlights by viewModel.highlights.collectAsState()
    val readingMode by viewModel.readingMode.collectAsState()
    val context = LocalContext.current

    BackHandler(enabled = uiState != BibleReaderState.SELECT_BOOK) {
        viewModel.goBack()
    }

    var longPressedVerse by remember { mutableStateOf<Verse?>(null) }
    var showActionsSheet by remember { mutableStateOf(false) }
    var noteEditorVerse by remember { mutableStateOf<Verse?>(null) }
    var noteText by remember { mutableStateOf("") }
    val voiceState by viewModel.voiceReadingState.collectAsState()

    when (uiState) {
        BibleReaderState.LOADING -> LoadingScreen()
        BibleReaderState.SELECT_BOOK,
        BibleReaderState.SELECT_TRANSLATION -> BookLibrary(viewModel)
        BibleReaderState.SELECT_CHAPTER -> ChapterSelector(viewModel)
        BibleReaderState.SEARCH -> SearchScreen(viewModel)
        BibleReaderState.NOT_INSTALLED -> NotInstalledScreen(viewModel)
        BibleReaderState.READING -> HomeReader(
            viewModel = viewModel,
            onNavigateToAppearance = onNavigateToAppearance,
            onNavigateToSettings = onNavigateToSettings,
            onVerseLongPressed = { verse ->
                Log.d("BibleLongPress", "LONG PRESS DETECTED — ${verse.bookId} ${verse.chapterNumber}:${verse.verseNumber}")
                longPressedVerse = verse
                showActionsSheet = true
            }
        )
    }

    // ── Contextual Action Menu (Bottom Sheet) ─────────────────
    if (showActionsSheet && longPressedVerse != null) {
        val vInfo = longPressedVerse!!
        val isBookmarked = bookmarks.any {
            it.bookId == vInfo.bookId &&
            it.chapterNumber == vInfo.chapterNumber &&
            it.verseNumber == vInfo.verseNumber
        }
        val isHighlighted = highlights.any {
            it.bookId == vInfo.bookId &&
            it.chapterNumber == vInfo.chapterNumber &&
            it.verseNumber == vInfo.verseNumber
        }

        ModalBottomSheet(
            onDismissRequest = {
                showActionsSheet = false
                longPressedVerse = null
            },
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 36.dp)
            ) {
                // Verse Reference Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.MenuBook,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(
                            text = "${book?.englishName ?: vInfo.bookId} ${vInfo.chapterNumber}:${vInfo.verseNumber}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        book?.teluguName?.let { tName ->
                            Text(
                                text = "$tName ${vInfo.chapterNumber}:${vInfo.verseNumber}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Divider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )

                // 1. Highlight
                Surface(
                    onClick = {
                        viewModel.toggleHighlight(vInfo.bookId, vInfo.chapterNumber, vInfo.verseNumber)
                        showActionsSheet = false
                        longPressedVerse = null
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isHighlighted) Icons.Rounded.HighlightOff else Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = if (isHighlighted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = if (isHighlighted) "Remove Highlight" else "Highlight Verse",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // 2. Bookmark
                Surface(
                    onClick = {
                        viewModel.toggleBookmark(vInfo)
                        showActionsSheet = false
                        longPressedVerse = null
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isBookmarked) Icons.Rounded.BookmarkRemove else Icons.Rounded.BookmarkBorder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = if (isBookmarked) "Remove Bookmark" else "Bookmark Verse",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // 3. Notes
                Surface(
                    onClick = {
                        noteText = ""
                        noteEditorVerse = vInfo
                        showActionsSheet = false
                        longPressedVerse = null
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EditNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = "Add Note",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // 4. Share
                Surface(
                    onClick = {
                        val shareText = "${book?.englishName ?: vInfo.bookId} ${vInfo.chapterNumber}:${vInfo.verseNumber}\n\n${vInfo.text}\n\n— BibleNova AI"
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareText)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share Scripture"))
                        showActionsSheet = false
                        longPressedVerse = null
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = "Share Verse",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // 5. Voice Reading
                Surface(
                    onClick = {
                        val v = vInfo
                        showActionsSheet = false
                        longPressedVerse = null
                        viewModel.startVoiceReading(v)
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VolumeUp,
                            contentDescription = "Voice Reading",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = "Voice Reading",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // 6. Ask AI
                Surface(
                    onClick = {
                        val currentBook = book
                        val isTelugu = readingMode == ReadingMode.TELUGU
                        val bookDisplayName = if (isTelugu) currentBook?.teluguName ?: vInfo.bookId else currentBook?.englishName ?: vInfo.bookId
                        val lang = if (isTelugu) "te" else "en"
                        val prompt = if (isTelugu) {
                            "దయచేసి ఈ వచనం గురించి వివరించండి: $bookDisplayName ${vInfo.chapterNumber}:${vInfo.verseNumber}\n\"${vInfo.text}\""
                        } else {
                            "Please explain this verse: $bookDisplayName ${vInfo.chapterNumber}:${vInfo.verseNumber}\n\"${vInfo.text}\""
                        }
                        val askContext = AskVerseContext(
                            verse = vInfo,
                            bookDisplayName = bookDisplayName,
                            language = lang,
                            prompt = prompt
                        )
                        showActionsSheet = false
                        longPressedVerse = null
                        onNavigateToAskVerse?.invoke(askContext)
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "Ask AI about this verse",
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = "Ask AI about this verse",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }

    // ── Missing Voice Data Dialog ──────────────────────────────────────
    if (voiceState.isLanguageMissing && voiceState.errorMessage != null) {
        AlertDialog(
            onDismissRequest = { viewModel.clearVoiceError() },
            title = {
                Text(
                    text = "Text-to-Speech Voice Required",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = voiceState.errorMessage
                        ?: "The required voice data is not installed on this device. Please install or enable speech data in Android Text-to-Speech settings.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.openTtsSettings(context)
                        viewModel.clearVoiceError()
                    }
                ) {
                    Text("Open Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.clearVoiceError() }) {
                    Text("Dismiss")
                }
            }
        )
    }

    // ── Note Editor Sheet ─────────────────────────────────────────────
    if (noteEditorVerse != null) {
        val nVerse = noteEditorVerse!!
        ModalBottomSheet(
            onDismissRequest = { noteEditorVerse = null },
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 36.dp)
            ) {
                Text(
                    text = "Add Personal Note",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${book?.englishName ?: nVerse.bookId} ${nVerse.chapterNumber}:${nVerse.verseNumber}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    placeholder = { Text("Write your reflections, study notes, or prayers…") },
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { noteEditorVerse = null }) {
                        Text("Cancel")
                    }
                    Spacer(Modifier.width(12.dp))
                    Button(
                        onClick = {
                            if (noteText.isNotBlank()) {
                                viewModel.addNote(nVerse, noteText.trim())
                            }
                            noteEditorVerse = null
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Save Note")
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────
// HomeReader — the continuous Scripture reading screen
// ─────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeReader(
    viewModel: BibleViewModel,
    onNavigateToAppearance: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onVerseLongPressed: (Verse) -> Unit
) {
    val verses by viewModel.verses.collectAsState()
    val parallelVerses by viewModel.parallelVerses.collectAsState()
    val mode by viewModel.readingMode.collectAsState()
    val book by viewModel.selectedBook.collectAsState()
    val chapter by viewModel.selectedChapter.collectAsState()
    val fontSize by viewModel.fontSize.collectAsState()
    val highlightTarget by viewModel.verseHighlight.collectAsState()
    val highlights by viewModel.highlights.collectAsState()
    val voiceState by viewModel.voiceReadingState.collectAsState()

    val listState = rememberLazyListState()
    var selectedVerseKey by remember { mutableStateOf<String?>(null) }
    var showVersionMenu by remember { mutableStateOf(false) }
    val themeManager = LocalThemeManager.current
    val isDark = themeManager?.isDark ?: isSystemInDarkTheme()
    val coroutineScope = rememberCoroutineScope()

    // Auto-scroll when active voice reading verse advances
    LaunchedEffect(voiceState.currentVerseNumber) {
        val curVerseNum = voiceState.currentVerseNumber ?: return@LaunchedEffect
        if (voiceState.isActive) {
            val idx = if (mode == ReadingMode.BILINGUAL) {
                parallelVerses.indexOfFirst { it.verseNumber == curVerseNum }
            } else {
                verses.indexOfFirst { it.verseNumber == curVerseNum }
            }
            if (idx != -1) {
                listState.animateScrollToItem(idx)
            }
        }
    }

    // Reset scroll to verse 1 whenever book or chapter changes without an explicit jump target
    LaunchedEffect(book?.id, chapter?.id) {
        if (highlightTarget == null) {
            listState.scrollToItem(0)
        }
    }

    // Scroll to a target verse when navigating from search/bookmarks/notes
    LaunchedEffect(verses, parallelVerses, highlightTarget) {
        val target = highlightTarget ?: return@LaunchedEffect
        if (target.bookId == book?.id && target.chapterNumber == chapter?.number) {
            val idx = if (mode == ReadingMode.BILINGUAL)
                parallelVerses.indexOfFirst { it.verseNumber == target.targetVerseNumber }
            else
                verses.indexOfFirst { it.verseNumber == target.targetVerseNumber }
            if (idx != -1) {
                listState.animateScrollToItem(idx)
            }
        }
    }

    // Persist current reading position when user scrolls or reads (uses snapshotFlow to avoid scroll recomposition)
    LaunchedEffect(book, chapter, mode) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { firstVisibleIndex ->
            val b = book ?: return@collect
            val c = chapter ?: return@collect
            val currentVerse = if (mode == ReadingMode.BILINGUAL) {
                parallelVerses.getOrNull(firstVisibleIndex)?.verseNumber ?: 1
            } else {
                verses.getOrNull(firstVisibleIndex)?.verseNumber ?: 1
            }
            viewModel.updateReadingPosition(
                bookId = b.id,
                bookName = b.englishName,
                chapterId = c.id,
                chapterNumber = c.number,
                verseNumber = currentVerse,
                scrollOffset = listState.firstVisibleItemScrollOffset
            )
        }
    }

    val highlightColor = BibleVaultThemeTokens.highlightYellow
    val pulseColor = BibleVaultThemeTokens.highlightPulse
    val selectedColor = BibleVaultThemeTokens.selectedTint

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    TopAppBar(
                        windowInsets = WindowInsets(0.dp),
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { viewModel.goBackToBookSelection() }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                val bookTitle = when (mode) {
                                    ReadingMode.KJV -> book?.englishName ?: "Bible"
                                    ReadingMode.TELUGU -> book?.teluguName ?: "బైబిల్"
                                    ReadingMode.BILINGUAL -> "${book?.englishName ?: ""} (${book?.teluguName ?: ""})"
                                }
                                Text(
                                    text = "$bookTitle ${chapter?.number ?: "1"}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Rounded.ArrowDropDown,
                                    contentDescription = "Select Chapter",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        actions = {
                            ThemeToggleSwitch(
                                isDark = themeManager.isDark,
                                onToggle = { themeManager.toggleTheme() }
                            )
                            Spacer(Modifier.width(8.dp))
                            IconButton(onClick = { viewModel.openSearch() }) {
                                Icon(
                                    Icons.Rounded.Search,
                                    contentDescription = "Search Scripture",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(onClick = onNavigateToSettings) {
                                Icon(
                                    Icons.Rounded.Settings,
                                    contentDescription = "Settings & About",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent
                        )
                    )

                    // Subtle Version Selector & Chapter Quick Navigation
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { viewModel.previousChapter() },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ChevronLeft,
                                contentDescription = "Previous Chapter",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Version selector pill
                        Box {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.clickable { showVersionMenu = true }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val modeLabel = when (mode) {
                                        ReadingMode.TELUGU -> "Telugu Bible"
                                        ReadingMode.KJV -> "King James Version"
                                        ReadingMode.BILINGUAL -> "Parallel Bible"
                                    }
                                    Text(
                                        text = modeLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showVersionMenu,
                                onDismissRequest = { showVersionMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Parallel Bible (Telugu + KJV)") },
                                    leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                                    onClick = {
                                        viewModel.setReadingMode(ReadingMode.BILINGUAL)
                                        showVersionMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Telugu Bible") },
                                    onClick = {
                                        viewModel.setReadingMode(ReadingMode.TELUGU)
                                        showVersionMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("King James Version (KJV)") },
                                    onClick = {
                                        viewModel.setReadingMode(ReadingMode.KJV)
                                        showVersionMenu = false
                                    }
                                )
                            }
                        }

                        IconButton(
                            onClick = { viewModel.nextChapter() },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = "Next Chapter",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // ── Historical Information Row (Authorship & Date) ──
                    val currentBookId = book?.id ?: verses.firstOrNull()?.bookId ?: parallelVerses.firstOrNull()?.bookId
                    val currentBookName = book?.englishName ?: book?.teluguName
                    val currentChapterNumber = chapter?.number ?: verses.firstOrNull()?.chapterNumber ?: parallelVerses.firstOrNull()?.chapterNumber ?: 1
                    val isChapterOne = currentChapterNumber == 1
                    val isScrolledAway by remember {
                        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 24 }
                    }
                    val isMetadataVisible = isChapterOne && !isScrolledAway

                    AnimatedVisibility(
                        visible = isMetadataVisible,
                        enter = fadeIn(animationSpec = tween(350)) + expandVertically(animationSpec = tween(350), expandFrom = Alignment.Top),
                        exit = fadeOut(animationSpec = tween(350)) + shrinkVertically(animationSpec = tween(350), shrinkTowards = Alignment.Top)
                    ) {
                        Column {
                            BookAuthorshipRow(
                                bookId = currentBookId,
                                bookName = currentBookName
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // ── Single vertically-scrollable LazyColumn for Continuous Scripture ──
            LazyColumn(
                state = listState,
                userScrollEnabled = true,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = if (voiceState.isActive) 96.dp else 16.dp)
            ) {
                if (mode == ReadingMode.BILINGUAL) {
                    // ── PARALLEL BIBLE — Continuous Scripture layout ───────
                    items(
                        items = parallelVerses,
                        key = { pv -> "${pv.bookId}_${pv.chapterNumber}_${pv.verseNumber}" }
                    ) { pVerse ->
                        val verseKey = "${pVerse.bookId}_${pVerse.chapterNumber}_${pVerse.verseNumber}"
                        val isTarget = highlightTarget?.targetVerseNumber == pVerse.verseNumber &&
                                highlightTarget?.bookId == book?.id
                        val isHighlighted = highlights.any {
                            it.bookId == pVerse.bookId &&
                            it.chapterNumber == pVerse.chapterNumber &&
                            it.verseNumber == pVerse.verseNumber
                        }
                        val isVoiceReading = voiceState.isActive && voiceState.currentVerseNumber == pVerse.verseNumber
                        val isSelected = selectedVerseKey == verseKey

                        // Smooth animated highlight color transition (250-350ms)
                        val navBgColor = remember { Animatable(Color.Transparent) }
                        LaunchedEffect(isTarget) {
                            if (isTarget) {
                                navBgColor.snapTo(pulseColor)
                                navBgColor.animateTo(Color.Transparent, animationSpec = tween(2200))
                                viewModel.clearHighlight()
                            }
                        }

                        val targetBg = when {
                            isTarget -> navBgColor.value
                            isVoiceReading -> if (isDark) Color(0xFF261D3B).copy(alpha = 0.85f) else Color(0xFFF3EDFC)
                            isSelected -> selectedColor
                            isHighlighted -> highlightColor
                            else -> Color.Transparent
                        }

                        val animatedBg by animateColorAsState(
                            targetValue = targetBg,
                            animationSpec = tween(durationMillis = 300),
                            label = "verseHighlightAnim"
                        )

                        // Continuous Scripture Verse Item
                        // Natural spacing: Verse number -> Telugu text -> KJV text -> small vertical gap
                        // NO borders, NO cards, NO dividers, NO redundant translation labels!
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(animatedBg)
                                .pointerInput(verseKey) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val longPress = awaitLongPressOrCancellation(down.id)
                                        if (longPress != null) {
                                            longPress.consume()
                                            Log.d("BibleLongPress", "LONG PRESS — ${pVerse.bookId} ${pVerse.chapterNumber}:${pVerse.verseNumber}")
                                            selectedVerseKey = verseKey
                                            val combinedText = buildString {
                                                if (!pVerse.teluguText.isNullOrEmpty()) append(pVerse.teluguText)
                                                if (!pVerse.englishText.isNullOrEmpty()) {
                                                    if (isNotEmpty()) append("\n\n")
                                                    append(pVerse.englishText)
                                                }
                                            }
                                            onVerseLongPressed(
                                                Verse(
                                                    id = "",
                                                    bookId = pVerse.bookId,
                                                    chapterId = "",
                                                    chapterNumber = pVerse.chapterNumber,
                                                    verseNumber = pVerse.verseNumber,
                                                    text = combinedText,
                                                    translationId = "BILINGUAL"
                                                )
                                            )
                                        }
                                    }
                                }
                                .padding(horizontal = 20.dp, vertical = 8.dp)
                        ) {
                            // Verse number with active voice reading indicator
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = pVerse.verseNumber.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isVoiceReading) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                                if (isVoiceReading) {
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        imageVector = if (voiceState.isSpeaking) Icons.Rounded.VolumeUp else Icons.Rounded.PauseCircle,
                                        contentDescription = "Currently Reading",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp).padding(bottom = 4.dp)
                                    )
                                }
                            }

                            // Telugu text: comfortable line height, proper spacing
                            if (!pVerse.teluguText.isNullOrEmpty()) {
                                Text(
                                    text = pVerse.teluguText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontSize = fontSize.sp,
                                    lineHeight = (fontSize * 1.65f).sp,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            // Small natural separation between translations
                            if (!pVerse.englishText.isNullOrEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                // KJV text: clean English typography, slightly distinct serif feel without labels
                                Text(
                                    text = pVerse.englishText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontFamily = FontFamily.Serif,
                                    fontSize = (fontSize * 0.95f).sp,
                                    lineHeight = (fontSize * 1.55f).sp,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                } else {
                    // ── SINGLE TRANSLATION (Telugu or KJV) ────────────────
                    itemsIndexed(
                        items = verses,
                        key = { _, v -> "${v.bookId}_${v.chapterNumber}_${v.verseNumber}" }
                    ) { _, primaryVerse ->
                        val verseKey = "${primaryVerse.bookId}_${primaryVerse.chapterNumber}_${primaryVerse.verseNumber}"
                        val isTarget = highlightTarget?.targetVerseNumber == primaryVerse.verseNumber &&
                                highlightTarget?.bookId == book?.id
                        val isHighlighted = highlights.any {
                            it.bookId == primaryVerse.bookId &&
                            it.chapterNumber == primaryVerse.chapterNumber &&
                            it.verseNumber == primaryVerse.verseNumber
                        }
                        val isVoiceReading = voiceState.isActive && voiceState.currentVerseNumber == primaryVerse.verseNumber
                        val isSelected = selectedVerseKey == verseKey

                        val navBgColor = remember { Animatable(Color.Transparent) }
                        LaunchedEffect(isTarget) {
                            if (isTarget) {
                                navBgColor.snapTo(pulseColor)
                                navBgColor.animateTo(Color.Transparent, animationSpec = tween(2200))
                                viewModel.clearHighlight()
                            }
                        }

                        val targetBg = when {
                            isTarget -> navBgColor.value
                            isVoiceReading -> if (isDark) Color(0xFF261D3B).copy(alpha = 0.85f) else Color(0xFFF3EDFC)
                            isSelected -> selectedColor
                            isHighlighted -> highlightColor
                            else -> Color.Transparent
                        }

                        val animatedBg by animateColorAsState(
                            targetValue = targetBg,
                            animationSpec = tween(durationMillis = 300),
                            label = "singleVerseHighlightAnim"
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(animatedBg)
                                .pointerInput(verseKey) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val longPress = awaitLongPressOrCancellation(down.id)
                                        if (longPress != null) {
                                            longPress.consume()
                                            selectedVerseKey = verseKey
                                            onVerseLongPressed(primaryVerse)
                                        }
                                    }
                                }
                        ) {
                            VerseText(
                                verse = primaryVerse,
                                fontSize = fontSize,
                                isSpeaking = isVoiceReading,
                                onClick = { },
                                onLongClick = { }
                            )
                        }
                    }
                }

                // Chapter navigation footer (Continuous flow into next chapter)
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.previousChapter() },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.ChevronLeft, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Previous")
                        }
                        Button(
                            onClick = { viewModel.nextChapter() },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Next Chapter")
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                        }
                    }
                }
            }

            // ── Floating Voice Playback Controls ──
            VoicePlaybackBar(
                state = voiceState,
                onPlayPause = {
                    if (voiceState.isSpeaking) {
                        viewModel.pauseVoiceReading()
                    } else {
                        viewModel.resumeVoiceReading()
                    }
                },
                onStop = {
                    viewModel.stopVoiceReading()
                },
                onPrevious = {
                    viewModel.previousVoiceVerse()
                },
                onNext = {
                    viewModel.nextVoiceVerse()
                },
                onBarClick = {
                    val curVerseNum = voiceState.currentVerseNumber ?: return@VoicePlaybackBar
                    coroutineScope.launch {
                        val idx = if (mode == ReadingMode.BILINGUAL) {
                            parallelVerses.indexOfFirst { it.verseNumber == curVerseNum }
                        } else {
                            verses.indexOfFirst { it.verseNumber == curVerseNum }
                        }
                        if (idx != -1) {
                            listState.animateScrollToItem(idx)
                        }
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
            )
        }
    }
}

// ─────────────────────────────────────────────────────────
// BookLibrary — book selection list
// ─────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookLibrary(viewModel: BibleViewModel) {
    val books by viewModel.books.collectAsState()
    val mode by viewModel.readingMode.collectAsState()
    val themeManager = LocalThemeManager.current
    val activeEvent by SeasonalEventManager.activeEvent.collectAsState()
    val event = activeEvent ?: SeasonalEventRegistry.CHRISTMAS_EVENT
    var showCinematicReveal by remember { mutableStateOf(false) }
    var showEventDetail by remember { mutableStateOf(false) }

    if (showCinematicReveal) {
        CinematicRevealScreen(
            event = event,
            onDismiss = { showCinematicReveal = false },
            onExploreEvent = {
                showCinematicReveal = false
                showEventDetail = true
            }
        )
    } else if (showEventDetail) {
        EventDetailScreen(
            event = event,
            onBackClick = { showEventDetail = false },
            onWatchReveal = {
                showEventDetail = false
                showCinematicReveal = true
            },
            onNavigateToReading = { reading ->
                showEventDetail = false
                viewModel.jumpToVerse(
                    BibleReaderDestination(
                        bookId = reading.bookId,
                        chapterNumber = reading.chapterNumber,
                        targetVerseNumber = reading.verseNumber
                    )
                )
            }
        )
    } else {
        val oldTestament = remember(books) { books.filter { it.testament == "OT" } }
        val newTestament = remember(books) { books.filter { it.testament == "NT" } }
        val listState = rememberLazyListState()
        val coroutineScope = rememberCoroutineScope()

        Scaffold(
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        TopAppBar(
                            windowInsets = WindowInsets(0.dp),
                            title = {
                                Text(
                                    "Scripture Library",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            actions = {
                                SeasonalEventThumbnail(
                                    event = event,
                                    onClick = { showCinematicReveal = true }
                                )
                                Spacer(Modifier.width(8.dp))
                                ThemeToggleSwitch(
                                    isDark = themeManager.isDark,
                                    onToggle = { themeManager.toggleTheme() }
                                )
                                Spacer(Modifier.width(8.dp))
                                IconButton(onClick = { viewModel.openSearch() }) {
                                    Icon(
                                        Icons.Rounded.Search,
                                        contentDescription = "Search Scripture",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = Color.Transparent
                            )
                        )

                        // Compact Quick-Access Buttons: Old Testament & New Testament
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                onClick = {
                                    coroutineScope.launch {
                                        listState.animateScrollToItem(0)
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Old Testament",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            Surface(
                                onClick = {
                                    val ntIndex = if (oldTestament.isNotEmpty()) oldTestament.size + 1 else 0
                                    coroutineScope.launch {
                                        listState.animateScrollToItem(ntIndex)
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "New Testament",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { padding ->
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                if (oldTestament.isNotEmpty()) {
                    item {
                        Text(
                            "OLD TESTAMENT",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 6.dp)
                        )
                    }
                    items(oldTestament, key = { "ot_${it.id}" }) { book ->
                        BookRow(book, mode) { viewModel.selectBook(book) }
                    }
                }
                if (newTestament.isNotEmpty()) {
                    item {
                        Text(
                            "NEW TESTAMENT",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 6.dp)
                        )
                    }
                    items(newTestament, key = { "nt_${it.id}" }) { book ->
                        BookRow(book, mode) { viewModel.selectBook(book) }
                    }
                }
            }
        }
    }
}

@Composable
fun BookRow(book: Book, mode: ReadingMode, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                when (mode) {
                    ReadingMode.KJV -> {
                        Text(
                            text = book.englishName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    ReadingMode.TELUGU -> {
                        Text(
                            text = book.teluguName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    ReadingMode.BILINGUAL -> {
                        Text(
                            text = book.englishName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = book.teluguName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${book.chapterCount} chapters",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
    Divider(
        modifier = Modifier.padding(horizontal = 20.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
    )
}

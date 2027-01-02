package com.biblevault.app.feature.bible

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.activity.compose.BackHandler
import android.content.Intent
import kotlinx.coroutines.launch
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.biblevault.app.core.designsystem.theme.LocalThemeManager
import com.biblevault.app.domain.model.BibleSearchResult
import com.biblevault.app.domain.model.Book
import com.biblevault.app.domain.model.Chapter
import com.biblevault.app.domain.model.Verse
import com.biblevault.app.domain.model.ParallelVerse
import com.biblevault.app.feature.bible.components.BookAuthorshipProvider
import com.biblevault.app.feature.bible.components.BookAuthorshipRow
import com.biblevault.app.feature.bible.components.VoicePlaybackBar

// ─────────────────────────────────────────────────────────
// BibleScreen — top-level host
// All modal state lives here so ModalBottomSheet is rendered
// OUTSIDE of any Scaffold, which is required by Material 3.
// ─────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BibleScreen(
    viewModel: BibleViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

    BackHandler(enabled = uiState != BibleReaderState.SELECT_BOOK) {
        viewModel.goBack()
    }

    // ── Verse action state lives at THIS level ──────────────
    var longPressedVerse by remember { mutableStateOf<Verse?>(null) }
    var showActionsSheet by remember { mutableStateOf(false) }
    var noteEditorVerse by remember { mutableStateOf<Verse?>(null) }
    var noteText by remember { mutableStateOf("") }

    val bookmarks by viewModel.bookmarks.collectAsState()
    val highlights by viewModel.highlights.collectAsState()
    val book by viewModel.selectedBook.collectAsState()
    val chapter by viewModel.selectedChapter.collectAsState()
    val voiceState by viewModel.voiceReadingState.collectAsState()
    val readingMode by viewModel.readingMode.collectAsState()
    val context = LocalContext.current

    // ── Routing ─────────────────────────────────────────────
    when (uiState) {
        BibleReaderState.LOADING -> LoadingScreen()
        BibleReaderState.SELECT_TRANSLATION -> TranslationSelector(viewModel)
        BibleReaderState.SELECT_BOOK -> BookSelector(viewModel)
        BibleReaderState.SELECT_CHAPTER -> ChapterSelector(viewModel)
        BibleReaderState.READING -> VerseReader(
            viewModel = viewModel,
            onVerseLongPressed = { verse ->
                Log.d("BibleLongPress", "LONG PRESS DETECTED — ${verse.bookId} ${verse.chapterNumber}:${verse.verseNumber}")
                longPressedVerse = verse
                showActionsSheet = true
            }
        )
        BibleReaderState.SEARCH -> SearchScreen(viewModel)
        BibleReaderState.NOT_INSTALLED -> NotInstalledScreen(viewModel)
    }

    // ── Verse Actions ModalBottomSheet — at TOP LEVEL outside Scaffold ──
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
            onDismissRequest = { showActionsSheet = false }
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
                Text(
                    text = "${book?.englishName ?: vInfo.bookId} ${vInfo.chapterNumber}:${vInfo.verseNumber}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
                Divider()

                ListItem(
                    headlineContent = { Text(if (isHighlighted) "Remove Highlight" else "Highlight") },
                    leadingContent = { Icon(Icons.Filled.Highlight, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        viewModel.toggleHighlight(vInfo.bookId, vInfo.chapterNumber, vInfo.verseNumber)
                        showActionsSheet = false
                    }
                )

                ListItem(
                    headlineContent = { Text(if (isBookmarked) "Remove Bookmark" else "Bookmark") },
                    leadingContent = {
                        Icon(
                            if (isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier.clickable {
                        viewModel.toggleBookmark(vInfo)
                        showActionsSheet = false
                    }
                )

                ListItem(
                    headlineContent = { Text("Notes") },
                    leadingContent = { Icon(Icons.Filled.NoteAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        noteText = ""
                        noteEditorVerse = vInfo
                        showActionsSheet = false
                    }
                )

                ListItem(
                    headlineContent = { Text("Share") },
                    leadingContent = { Icon(Icons.Filled.Share, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        val shareText = "${book?.englishName ?: vInfo.bookId} ${vInfo.chapterNumber}:${vInfo.verseNumber}\n\n${vInfo.text}"
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareText)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share Verse"))
                        showActionsSheet = false
                    }
                )

                ListItem(
                    headlineContent = { Text("Voice Reading") },
                    leadingContent = {
                        Icon(
                            Icons.Filled.VolumeUp,
                            contentDescription = "Voice Reading",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier.clickable {
                        val v = vInfo
                        showActionsSheet = false
                        viewModel.startVoiceReading(v)
                    }
                )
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

    // ── Note Editor ModalBottomSheet ─────────────────────────
    if (noteEditorVerse != null) {
        ModalBottomSheet(
            onDismissRequest = { noteEditorVerse = null }
        ) {
            val nVerse = noteEditorVerse!!
            Column(modifier = Modifier.padding(16.dp).padding(bottom = 32.dp)) {
                Text(
                    "Add Note — ${book?.englishName ?: nVerse.bookId} ${chapter?.number ?: nVerse.chapterNumber}:${nVerse.verseNumber}",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                    placeholder = { Text("Write your note here…") }
                )
                Spacer(Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { noteEditorVerse = null }) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        viewModel.addNote(nVerse, noteText)
                        noteEditorVerse = null
                    }) { Text("Save Note") }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────
// VerseReader — renders the list of verses
// Receives onVerseLongPressed callback from parent
// ─────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerseReader(
    viewModel: BibleViewModel,
    onVerseLongPressed: (Verse) -> Unit
) {
    val verses by viewModel.verses.collectAsState()
    val parallelVerses by viewModel.parallelVerses.collectAsState()
    val mode by viewModel.readingMode.collectAsState()

    val book by viewModel.selectedBook.collectAsState()
    val chapter by viewModel.selectedChapter.collectAsState()
    val fontSize by viewModel.fontSize.collectAsState()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val highlightTarget by viewModel.verseHighlight.collectAsState()
    val highlights by viewModel.highlights.collectAsState()
    val voiceState by viewModel.voiceReadingState.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var showTranslationMenu by remember { mutableStateOf(false) }
    // Track which verse is currently selected (for visual feedback only)
    var selectedVerseKey by remember { mutableStateOf<String?>(null) }
    val isDark = LocalThemeManager.current?.isDark ?: isSystemInDarkTheme()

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
                        title = { Text("${book?.englishName ?: "Genesis"} ${chapter?.number ?: 1}") },
                        navigationIcon = {
                            IconButton(onClick = { viewModel.goBack() }) {
                                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                            }
                        },
                        actions = {
                            IconButton(onClick = { showTranslationMenu = true }) {
                                Icon(Icons.Filled.Translate, contentDescription = "Translate")
                            }
                            DropdownMenu(expanded = showTranslationMenu, onDismissRequest = { showTranslationMenu = false }) {
                                DropdownMenuItem(text = { Text("English KJV") }, onClick = { viewModel.setReadingMode(ReadingMode.KJV); showTranslationMenu = false })
                                DropdownMenuItem(text = { Text("Telugu") }, onClick = { viewModel.setReadingMode(ReadingMode.TELUGU); showTranslationMenu = false })
                                DropdownMenuItem(text = { Text("Telugu + English") }, onClick = { viewModel.setReadingMode(ReadingMode.BILINGUAL); showTranslationMenu = false })
                            }
                            IconButton(onClick = { viewModel.openSearch() }) {
                                Icon(Icons.Filled.Search, contentDescription = "Search")
                            }
                            IconButton(onClick = { viewModel.decreaseFontSize() }) {
                                Icon(Icons.Filled.Remove, contentDescription = "Decrease Font")
                            }
                            IconButton(onClick = { viewModel.increaseFontSize() }) {
                                Icon(Icons.Filled.Add, contentDescription = "Increase Font")
                            }
                        }
                    )
                }
            }
        }
    ) { padding ->
        val currentBookId = book?.id ?: chapter?.bookId ?: verses.firstOrNull()?.bookId ?: parallelVerses.firstOrNull()?.bookId ?: "GEN"
        val currentBookName = book?.englishName ?: "Genesis"
        val isChapterOne = (chapter?.number ?: verses.firstOrNull()?.chapterNumber ?: parallelVerses.firstOrNull()?.chapterNumber ?: 1) == 1
        val isScrolledAway by remember {
            derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 24 }
        }
        val isMetadataVisible = isChapterOne && !isScrolledAway

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Book authorship and writing date: smooth fade out & height collapse on scroll down
            AnimatedVisibility(
                visible = isMetadataVisible,
                enter = fadeIn(animationSpec = tween(350)) + expandVertically(animationSpec = tween(350), expandFrom = Alignment.Top),
                exit = fadeOut(animationSpec = tween(350)) + shrinkVertically(animationSpec = tween(350), shrinkTowards = Alignment.Top)
            ) {
                BookAuthorshipRow(
                    bookId = currentBookId,
                    bookName = currentBookName
                )
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {

            if (mode == ReadingMode.BILINGUAL) {
                // ── PARALLEL BIBLE ─────────────────────────────────
                items(parallelVerses) { pVerse ->
                    val verseKey = "${pVerse.bookId}_${pVerse.chapterNumber}_${pVerse.verseNumber}"
                    val isTarget = highlightTarget?.targetVerseNumber == pVerse.verseNumber && highlightTarget?.bookId == book?.id
                    val isHighlighted = highlights.any { it.bookId == pVerse.bookId && it.chapterNumber == pVerse.chapterNumber && it.verseNumber == pVerse.verseNumber }
                    val isSelected = selectedVerseKey == verseKey

                    val navBgColor = remember { androidx.compose.animation.Animatable(Color.Transparent) }
                    val navHighlightColor = MaterialTheme.colorScheme.primaryContainer
                    LaunchedEffect(isTarget) {
                        if (isTarget) {
                            navBgColor.snapTo(navHighlightColor)
                            navBgColor.animateTo(Color.Transparent, animationSpec = androidx.compose.animation.core.tween(2000))
                            viewModel.clearHighlight()
                        }
                    }

                    val isVoiceReading = voiceState.isActive && voiceState.currentVerseNumber == pVerse.verseNumber
                    val bgColor = when {
                        isTarget -> navBgColor.value
                        isVoiceReading -> if (isDark) Color(0xFF261D3B).copy(alpha = 0.85f) else Color(0xFFF3EDFC)
                        isSelected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                        isHighlighted -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
                        else -> Color.Transparent
                    }

                    // Scroll-safe long press:
                    // awaitFirstDown(requireUnconsumed=false) → observes DOWN without consuming it
                    // → LazyColumn still receives it and can scroll freely
                    // awaitLongPressOrCancellation → returns null if finger moves (scroll), non-null on genuine hold
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bgColor)
                            .pointerInput(verseKey) {
                                detectTapGestures(
                                    onTap = {
                                        viewModel.toggleHighlight(
                                            pVerse.bookId,
                                            pVerse.chapterNumber,
                                            pVerse.verseNumber
                                        )
                                    },
                                    onLongPress = {
                                        Log.d("BibleLongPress", "LONG PRESS DETECTED — ${pVerse.bookId} ${pVerse.chapterNumber}:${pVerse.verseNumber}")
                                        selectedVerseKey = verseKey
                                        val combinedText = buildString {
                                            if (!pVerse.teluguText.isNullOrEmpty()) append(pVerse.teluguText)
                                            if (!pVerse.englishText.isNullOrEmpty()) {
                                                if (isNotEmpty()) append("\n")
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
                                )
                            }
                            .padding(16.dp)
                    ) {
                        // Verse number
                        Text(
                            text = pVerse.verseNumber.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(8.dp))

                        // Telugu text
                        Text(
                            text = if (pVerse.teluguText.isNullOrEmpty()) "Telugu text is unavailable for this verse." else pVerse.teluguText,
                            style = MaterialTheme.typography.bodyLarge,
                            fontSize = fontSize.sp,
                            color = if (pVerse.teluguText.isNullOrEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(12.dp))

                        // KJV text
                        Text(
                            text = pVerse.englishText ?: "English text is unavailable.",
                            style = MaterialTheme.typography.bodyLarge,
                            fontSize = fontSize.sp,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            } else {
                // ── SINGLE TRANSLATION (KJV or Telugu) ────────────
                itemsIndexed(verses) { _, primaryVerse ->
                    val verseKey = "${primaryVerse.bookId}_${primaryVerse.chapterNumber}_${primaryVerse.verseNumber}"
                    val isTarget = highlightTarget?.targetVerseNumber == primaryVerse.verseNumber && highlightTarget?.bookId == book?.id
                    val isHighlighted = highlights.any { it.bookId == primaryVerse.bookId && it.chapterNumber == primaryVerse.chapterNumber && it.verseNumber == primaryVerse.verseNumber }
                    val isSelected = selectedVerseKey == verseKey

                    val navBgColor = remember { androidx.compose.animation.Animatable(Color.Transparent) }
                    val navHighlightColor2 = MaterialTheme.colorScheme.primaryContainer
                    LaunchedEffect(isTarget) {
                        if (isTarget) {
                            navBgColor.snapTo(navHighlightColor2)
                            navBgColor.animateTo(Color.Transparent, animationSpec = androidx.compose.animation.core.tween(2000))
                            viewModel.clearHighlight()
                        }
                    }

                    val isVoiceReading = voiceState.isActive && voiceState.currentVerseNumber == primaryVerse.verseNumber
                    val bgColor = when {
                        isTarget -> navBgColor.value
                        isVoiceReading -> if (isDark) Color(0xFF261D3B).copy(alpha = 0.85f) else Color(0xFFF3EDFC)
                        isSelected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                        isHighlighted -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
                        else -> Color.Transparent
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bgColor)
                            .pointerInput(verseKey) {
                                detectTapGestures(
                                    onTap = {
                                        viewModel.toggleHighlight(
                                            primaryVerse.bookId,
                                            primaryVerse.chapterNumber,
                                            primaryVerse.verseNumber
                                        )
                                    },
                                    onLongPress = {
                                        Log.d("BibleLongPress", "LONG PRESS DETECTED — ${primaryVerse.bookId} ${primaryVerse.chapterNumber}:${primaryVerse.verseNumber}")
                                        selectedVerseKey = verseKey
                                        onVerseLongPressed(primaryVerse)
                                    }
                                )
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        // Verse number
                        Text(
                            text = "${primaryVerse.verseNumber}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp, end = 8.dp).width(28.dp)
                        )
                        // Verse text
                        Text(
                            text = primaryVerse.text,
                            style = MaterialTheme.typography.bodyLarge,
                            fontSize = fontSize.sp,
                            lineHeight = (fontSize * 1.55f).sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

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
                .align(Alignment.CenterHorizontally)
                .padding(bottom = 8.dp)
        )
        }
    }
}

// ─────────────────────────────────────────────────────────
// Supporting composables (unchanged)
// ─────────────────────────────────────────────────────────

@Composable
fun NotInstalledScreen(viewModel: BibleViewModel) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("Telugu Bible content is not installed yet.", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text("Import a licensed/public-domain Bible dataset to continue.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
            Button(onClick = { viewModel.goBack() }) { Text("Go Back") }
        }
    }
}

@Composable
fun LoadingScreen() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text("Bible content not installed.", color = MaterialTheme.colorScheme.onBackground)
            Text("Import a licensed/public-domain Bible dataset to continue.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslationSelector(viewModel: BibleViewModel) {
    val translations by viewModel.translations.collectAsState()
    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = { TopAppBar(windowInsets = WindowInsets(0.dp), title = { Text("Select Translation") }) }
    ) { padding ->
        LazyColumn(modifier = Modifier.padding(padding)) {
            items(translations) { trans ->
                ListItem(
                    headlineContent = { Text(trans.name) },
                    supportingContent = { Text(trans.language) },
                    modifier = Modifier.clickable { viewModel.selectTranslation(trans) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookSelector(viewModel: BibleViewModel) {
    val books by viewModel.books.collectAsState()
    val trans by viewModel.selectedTranslation.collectAsState()
    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0.dp),
                title = { Text(trans?.name ?: "Books") },
                navigationIcon = {
                    IconButton(onClick = { viewModel.goBack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(modifier = Modifier.padding(padding)) {
            items(books) { book ->
                ListItem(
                    headlineContent = { Text(book.englishName) },
                    supportingContent = { Text(if (book.testament == "OT") "Old Testament" else "New Testament") },
                    modifier = Modifier.clickable { viewModel.selectBook(book) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChapterSelector(viewModel: BibleViewModel) {
    val chapters by viewModel.chapters.collectAsState()
    val book by viewModel.selectedBook.collectAsState()
    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0.dp),
                title = {
                    Column {
                        Text(
                            book?.englishName ?: "Select Chapter",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                        )
                        book?.teluguName?.let { tName ->
                            Text(
                                tName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { viewModel.goBack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 60.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(chapters, key = { it.id }) { chapter ->
                Surface(
                    onClick = { viewModel.selectChapter(chapter) },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    tonalElevation = 1.dp
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            chapter.number.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(viewModel: BibleViewModel) {
    val query by viewModel.searchQuery.collectAsState()
    val results by viewModel.searchResults.collectAsState()
    val searchTrans by viewModel.searchTranslationId.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val isTelugu = searchTrans == "TELUGU"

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
                            TextField(
                                value = query,
                                onValueChange = { viewModel.performSearch(it) },
                                placeholder = {
                                    Text(
                                        if (isTelugu) "66 పుస్తకాలలో వాక్యాలను వెతకండి…" else "Search across all 66 books…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    )
                                },
                                singleLine = true,
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.Search,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                trailingIcon = {
                                    if (query.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.performSearch("") }) {
                                            Icon(
                                                Icons.Rounded.Close,
                                                contentDescription = "Clear",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                },
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { viewModel.goBack() }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent
                        )
                    )

                    // ── Translation Selector (Telugu vs KJV) ─────────────
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SearchTranslationPill(
                            selected = isTelugu,
                            label = "తెలుగు బైబిల్ (Telugu)",
                            onClick = { viewModel.setSearchTranslation("TELUGU") },
                            modifier = Modifier.weight(1f)
                        )
                        SearchTranslationPill(
                            selected = !isTelugu,
                            label = "KJV Bible (English)",
                            onClick = { viewModel.setSearchTranslation("KJV") },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (isSearching) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        if (query.isBlank()) {
            // Initial Empty State with Quick Inspiration Chips
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(top = 36.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = if (isTelugu) "పరిశుద్ధ గ్రంథ శోధన" else "Search the Holy Bible",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isTelugu) "పాత మరియు క్రొత్త నిబంధనల 66 పుస్తకాలలోని ఏ వచనమైనా శోధించండి."
                               else "Search verses, words, or phrases across all 66 books of the Bible.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(20.dp))

                    Text(
                        text = if (isTelugu) "ప్రముఖ శోధనలు" else "POPULAR SEARCHES",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 1.sp
                    )
                    Spacer(Modifier.height(10.dp))

                    val suggestions = if (isTelugu) {
                        listOf("దేవుడు", "ప్రేమ", "శాంతి", "వెలుగు", "విశ్వాసము", "ప్రార్థన")
                    } else {
                        listOf("God", "love", "peace", "light", "faith", "grace")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        suggestions.take(3).forEach { term ->
                            SearchSuggestionChip(
                                term = term,
                                onClick = { viewModel.performSearch(term) }
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        suggestions.drop(3).take(3).forEach { term ->
                            SearchSuggestionChip(
                                term = term,
                                onClick = { viewModel.performSearch(term) }
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                }
            }
        } else if (results.isEmpty() && !isSearching) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(top = 40.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.SearchOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = if (isTelugu) "వచనాలు కనుగొనబడలేదు" else "No matches found",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isTelugu) "\"$query\" తో సరిపోలే వచనాలు ఏవీ లేవు. వేరే పదంతో ప్రయత్నించండి."
                               else "No verses matching \"$query\" in ${if (isTelugu) "Telugu Bible" else "King James Version"}. Try searching for another word.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Results summary header
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isTelugu) "${results.size} వచనములు కనుగొనబడ్డాయి" else "${results.size} verses found",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                        ) {
                            Text(
                                text = if (isTelugu) "తెలుగు బైబిల్" else "King James Version",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                items(
                    results,
                    key = { "${it.translationId}_${it.verse.bookId}_${it.verse.chapterNumber}_${it.verse.verseNumber}" }
                ) { result ->
                    Surface(
                        onClick = {
                            viewModel.jumpToVerse(
                                BibleReaderDestination(
                                    bookId = result.verse.bookId,
                                    chapterNumber = result.verse.chapterNumber,
                                    targetVerseNumber = result.verse.verseNumber,
                                    translationId = result.translationId
                                )
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = result.referenceText,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                ) {
                                    Text(
                                        text = if (result.testament == "OT") {
                                            if (isTelugu) "పాత నిబంధన" else "OT"
                                        } else {
                                            if (isTelugu) "క్రొత్త నిబంధన" else "NT"
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            HighlightedVerseText(
                                text = result.verse.text,
                                query = query
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchTranslationPill(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
        border = if (selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
        } else null,
        modifier = modifier.height(38.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SearchSuggestionChip(
    term: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
    ) {
        Text(
            text = term,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@Composable
fun HighlightedVerseText(
    text: String,
    query: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = MaterialTheme.colorScheme.onBackground,
    maxLines: Int = 4
) {
    val isDark = LocalThemeManager.current?.isDark ?: isSystemInDarkTheme()

    val highlightBg = if (isDark) {
        Color(0xFFFFD54F).copy(alpha = 0.35f)
    } else {
        Color(0xFFFFC107).copy(alpha = 0.35f)
    }
    val highlightTextColor = if (isDark) {
        Color(0xFFFFE082)
    } else {
        Color(0xFFB78103)
    }

    val annotatedString = remember(text, query, isDark) {
        buildSearchAnnotatedString(
            fullText = text,
            searchQuery = query.trim(),
            highlightBg = highlightBg,
            highlightTextColor = highlightTextColor
        )
    }

    Text(
        text = annotatedString,
        modifier = modifier,
        style = style,
        color = color,
        maxLines = maxLines,
        lineHeight = 22.sp
    )
}

fun buildSearchAnnotatedString(
    fullText: String,
    searchQuery: String,
    highlightBg: Color,
    highlightTextColor: Color
): AnnotatedString {
    if (searchQuery.isBlank()) {
        return AnnotatedString(fullText)
    }

    val builder = AnnotatedString.Builder()
    val lowerText = fullText.lowercase()
    val lowerQuery = searchQuery.lowercase()

    var startIndex = 0
    while (startIndex < fullText.length) {
        val matchIndex = lowerText.indexOf(lowerQuery, startIndex)
        if (matchIndex == -1) {
            builder.append(fullText.substring(startIndex))
            break
        }

        if (matchIndex > startIndex) {
            builder.append(fullText.substring(startIndex, matchIndex))
        }

        val endIndex = matchIndex + searchQuery.length
        val matchedSegment = fullText.substring(matchIndex, endIndex)

        builder.pushStyle(
            SpanStyle(
                background = highlightBg,
                color = highlightTextColor,
                fontWeight = FontWeight.Bold
            )
        )
        builder.append(matchedSegment)
        builder.pop()

        startIndex = endIndex
    }

    return builder.toAnnotatedString()
}

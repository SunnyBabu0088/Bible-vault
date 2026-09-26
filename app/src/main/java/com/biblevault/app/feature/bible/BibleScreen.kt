package com.biblevault.app.feature.bible

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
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
import android.util.Log
import com.biblevault.app.domain.model.Book
import com.biblevault.app.domain.model.Chapter
import com.biblevault.app.domain.model.Verse
import com.biblevault.app.domain.model.ParallelVerse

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
            }
        }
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

    var showTranslationMenu by remember { mutableStateOf(false) }
    // Track which verse is currently selected (for visual feedback only)
    var selectedVerseKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(verses, parallelVerses, highlightTarget) {
        val target = highlightTarget ?: return@LaunchedEffect
        if (target.bookId == book?.id && target.chapterNumber == chapter?.number) {
            val idx = if (mode == ReadingMode.BILINGUAL)
                parallelVerses.indexOfFirst { it.verseNumber == target.targetVerseNumber }
            else
                verses.indexOfFirst { it.verseNumber == target.targetVerseNumber }
            if (idx != -1) listState.animateScrollToItem(idx)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${book?.englishName} ${chapter?.number}") },
                navigationIcon = {
                    IconButton(onClick = { viewModel.goBack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    // ── DEBUG TEST BUTTON ─────────────────────────
                    // Tap this to test: does the bottom sheet work?
                    // If YES → gesture problem. If NO → sheet/state problem.
                    IconButton(onClick = {
                        val testVerse = if (mode == ReadingMode.BILINGUAL)
                            parallelVerses.firstOrNull()?.let { pv ->
                                Verse("", pv.bookId, "", pv.chapterNumber, pv.verseNumber,
                                    "${pv.teluguText ?: ""}\n${pv.englishText ?: ""}", "BILINGUAL")
                            }
                        else
                            verses.firstOrNull()
                        if (testVerse != null) {
                            Log.d("BibleLongPress", "TEST BUTTON — ${testVerse.bookId} ${testVerse.chapterNumber}:${testVerse.verseNumber}")
                            onVerseLongPressed(testVerse)
                        }
                    }) {
                        Icon(Icons.Filled.BugReport, contentDescription = "Test Verse Actions")
                    }
                    // ─────────────────────────────────────────────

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
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding)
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

                    val bgColor = when {
                        isTarget -> navBgColor.value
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
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val longPress = awaitLongPressOrCancellation(down.id)
                                    if (longPress != null) {
                                        longPress.consume()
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
                                }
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

                    val bgColor = when {
                        isTarget -> navBgColor.value
                        isSelected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                        isHighlighted -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
                        else -> Color.Transparent
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bgColor)
                            .pointerInput(verseKey) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val longPress = awaitLongPressOrCancellation(down.id)
                                    if (longPress != null) {
                                        longPress.consume()
                                        Log.d("BibleLongPress", "LONG PRESS DETECTED — ${primaryVerse.bookId} ${primaryVerse.chapterNumber}:${primaryVerse.verseNumber}")
                                        selectedVerseKey = verseKey
                                        onVerseLongPressed(primaryVerse)
                                    }
                                }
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
    Scaffold(topBar = { TopAppBar(title = { Text("Select Translation") }) }) { padding ->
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
        topBar = {
            TopAppBar(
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
        topBar = {
            TopAppBar(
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    TextField(
                        value = query,
                        onValueChange = { viewModel.performSearch(it) },
                        placeholder = { Text("Search scripture, verses, words…") },
                        singleLine = true,
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { viewModel.performSearch("") }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Clear")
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
        if (results.isEmpty() && query.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "No verses found matching \"$query\"",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(results, key = { "${it.bookId}_${it.chapterNumber}_${it.verseNumber}" }) { verse ->
                    Surface(
                        onClick = {
                            viewModel.jumpToVerse(BibleReaderDestination(verse.bookId, verse.chapterNumber, verse.verseNumber))
                        },
                        color = Color.Transparent,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = "${verse.bookId} ${verse.chapterNumber}:${verse.verseNumber}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = verse.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 3
                            )
                        }
                    }
                    Divider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
                    )
                }
            }
        }
    }
}

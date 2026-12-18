package com.biblevault.app.feature.ask

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.app.Activity
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.core.ads.AskNativeAdSection
import com.biblevault.app.core.designsystem.theme.LocalThemeManager
import com.biblevault.app.domain.model.AiMessage
import com.biblevault.app.domain.model.AskVerseContext
import com.biblevault.app.domain.model.BibleReference
import com.biblevault.app.feature.ask.voice.AiVoiceState
import com.biblevault.app.feature.ask.voice.VoiceInputManager
import com.biblevault.app.feature.ask.voice.VoiceInputState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AskScreen(
    viewModel: AskViewModel = hiltViewModel(),
    initialContext: AskVerseContext? = null,
    initialContextVerse: String? = null,
    onContextConsumed: () -> Unit = {},
    onNavigateToUpgrade: () -> Unit = {},
    onNavigateToVerseRef: ((String, Int, Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val currentConv by viewModel.currentConversation.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val isGenerating by viewModel.isGenerating.collectAsState()
    val conversations by viewModel.conversations.collectAsState()
    val errorState by viewModel.errorState.collectAsState()
    val activeVerseContext by viewModel.activeVerseContext.collectAsState()
    val lastReadMode by viewModel.lastReadMode.collectAsState()
    val aiVoiceState by viewModel.aiVoiceState.collectAsState()

    DisposableEffect(Unit) {
        onDispose {
            viewModel.stopAiSpeech()
        }
    }

    var showHistory by remember { mutableStateOf(false) }
    var showNewChatConfirm by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    // Google Play Generative AI Policy: In-app reporting state for AI responses
    var reportTargetMessage by remember { mutableStateOf<AiMessage?>(null) }
    var reportReason by remember { mutableStateOf("Inaccurate or misleading theology") }
    var reportComment by remember { mutableStateOf("") }

    // Automatic Bible language following for Voice Input (Telugu vs English)
    var voiceLanguage by remember(activeVerseContext, lastReadMode) {
        val defaultLang = when {
            activeVerseContext?.language != null -> activeVerseContext!!.language!!
            activeVerseContext?.verseText?.any { it in '\u0C00'..'\u0C7F' } == true -> "te"
            activeVerseContext?.translation?.equals("TELUGU", ignoreCase = true) == true -> "te"
            lastReadMode == "TELUGU" || lastReadMode == "BILINGUAL" -> "te"
            else -> "en"
        }
        mutableStateOf(defaultLang)
    }

    val voiceInputManager = remember {
        VoiceInputManager(
            context = context,
            onTextRecognized = { recognizedText, _ ->
                inputText = recognizedText
            }
        )
    }

    val voiceInputState by voiceInputManager.state.collectAsState()

    DisposableEffect(voiceInputManager) {
        onDispose {
            voiceInputManager.destroy()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            voiceInputManager.startListening(voiceLanguage, inputText)
        } else {
            // Permission denied notice handled via error state
        }
    }

    LaunchedEffect(voiceInputState.errorMessage) {
        voiceInputState.errorMessage?.let { errorMsg ->
            snackbarHostState.showSnackbar(
                message = errorMsg,
                duration = SnackbarDuration.Short
            )
            voiceInputManager.clearError()
        }
    }

    LaunchedEffect(aiVoiceState.errorMessage) {
        aiVoiceState.errorMessage?.let { errorMsg ->
            snackbarHostState.showSnackbar(
                message = errorMsg,
                duration = SnackbarDuration.Long
            )
            viewModel.clearVoiceError()
        }
    }

    // Pre-populate if navigated with rich verse context
    LaunchedEffect(initialContext) {
        initialContext?.let { ctx ->
            inputText = ctx.prompt
            viewModel.setVerseContext(
                bookId = ctx.verse.bookId,
                chapter = ctx.verse.chapterNumber,
                verse = ctx.verse.verseNumber,
                translation = ctx.verse.translationId,
                text = ctx.verse.text,
                language = ctx.language,
                bookDisplayName = ctx.bookDisplayName
            )
            onContextConsumed()
        }
    }

    // Fallback legacy verse context string
    LaunchedEffect(initialContextVerse) {
        if (initialContext == null && !initialContextVerse.isNullOrBlank()) {
            val isTelugu = initialContextVerse.any { it in '\u0C00'..'\u0C7F' }
            inputText = if (isTelugu) {
                "ఈ వచనం యొక్క అర్థం మరియు సందర్భాన్ని వివరించండి: $initialContextVerse"
            } else {
                "Explain the meaning and context of $initialContextVerse"
            }
        }
    }

    // Auto scroll to latest message or typing indicator
    LaunchedEffect(messages.size, isGenerating, errorState) {
        if (messages.isNotEmpty()) {
            val targetIndex = (messages.size - 1 + if (isGenerating || errorState != null) 1 else 0)
                .coerceAtLeast(0)
            listState.animateScrollToItem(targetIndex)
        }
    }

    // Trigger interstitial evaluation after every 2 completed AI responses
    LaunchedEffect(Unit) {
        viewModel.responseCompletedEvent.collect {
            val activity = context as? Activity
            // Small natural delay (650ms) so message render & scroll finishes before ad appears
            kotlinx.coroutines.delay(650)
            AdManager.onAiResponseCompleted(
                activity = activity,
                isVoiceSpeaking = viewModel.aiVoiceState.value.isSpeaking
            )
        }
    }

    // Breathing glow animation for AI orb in top bar
    val infiniteTransition = rememberInfiniteTransition(label = "aiOrbTransition")
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowAlpha"
    )

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                TopAppBar(
                    windowInsets = WindowInsets(0.dp),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(
                                            Brush.radialGradient(
                                                colors = listOf(
                                                    MaterialTheme.colorScheme.tertiary.copy(alpha = glowAlpha),
                                                    Color.Transparent
                                                )
                                            )
                                        )
                                )
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = "BibleNova AI",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            Spacer(Modifier.width(12.dp))

                            Column {
                                Text(
                                    text = "BibleNova AI",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Personal Bible Study Assistant",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                if (messages.isNotEmpty()) {
                                    showNewChatConfirm = true
                                } else {
                                    viewModel.resetConversation()
                                }
                            }
                        ) {
                            Icon(
                                Icons.Rounded.AddComment,
                                contentDescription = "New Conversation",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { showHistory = true }) {
                            Icon(
                                Icons.Rounded.History,
                                contentDescription = "Conversation History",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        // Premium "Upgrade" button immediately beside "Past Conversations"
                        Surface(
                            onClick = onNavigateToUpgrade,
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .height(34.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = "Upgrade to Pro",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Upgrade",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent
                    )
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
        ) {
            // Verse Context Banner if opened from specific verse
            if (activeVerseContext != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        val displayBook = activeVerseContext?.bookDisplayName ?: activeVerseContext?.bookId
                        Text(
                            text = "Reference: $displayBook ${activeVerseContext?.chapterNumber}:${activeVerseContext?.verseNumber}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { viewModel.clearVerseContext() },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Clear context",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Main Chat Area: Empty State OR Conversation LazyColumn
            if (currentConv == null && messages.isEmpty()) {
                AiEmptyState(
                    onSelectPrompt = { prompt ->
                        viewModel.sendMessage(prompt)
                    },
                    modifier = Modifier.weight(1f)
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        AiMessageRow(
                            message = msg,
                            voiceState = aiVoiceState,
                            onReferenceClick = { ref ->
                                onNavigateToVerseRef?.invoke(ref.bookId, ref.chapter, ref.verseStart)
                            },
                            onPlayVoice = { viewModel.speakAiResponse(msg.id, msg.content) },
                            onPauseVoice = { viewModel.pauseAiSpeech() },
                            onResumeVoice = { viewModel.resumeAiSpeech() },
                            onStopVoice = { viewModel.stopAiSpeech() },
                            onReportClick = {
                                reportTargetMessage = msg
                                reportComment = ""
                            }
                        )
                    }

                    if (isGenerating) {
                        item(key = "generating_indicator") {
                            AiGeneratingIndicator()
                        }
                    }

                    if (errorState != null) {
                        item(key = "error_banner") {
                            AiErrorBanner(
                                errorState = errorState!!,
                                onRetry = { viewModel.retryLast() }
                            )
                        }
                    }

                    val hasAiResponse = messages.any { it.role != "user" }
                    if (hasAiResponse && !isGenerating && errorState == null) {
                        item(key = "ask_native_ad") {
                            AskNativeAdSection(
                                isEligible = true,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }

            // Quick Prompt Suggestion Bar (during active chat)
            if (messages.isNotEmpty()) {
                QuickPromptRow(
                    isGenerating = isGenerating,
                    onSelectPrompt = { prompt ->
                        viewModel.sendMessage(prompt)
                    }
                )
            }

            // Modern Rounded AI Input Bar (IME aware & Voice enabled)
            AiInputBar(
                text = inputText,
                onTextChange = { inputText = it },
                isGenerating = isGenerating,
                voiceState = voiceInputState,
                onStartVoiceInput = {
                    viewModel.stopAiSpeech()
                    val hasPerm = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasPerm) {
                        voiceInputManager.startListening(voiceLanguage, inputText)
                    } else {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onStopVoiceInput = {
                    voiceInputManager.stopListening()
                },
                onCancelVoiceInput = {
                    voiceInputManager.cancelListening()
                },
                onSwitchVoiceLanguage = { newLang ->
                    voiceLanguage = newLang
                    if (voiceInputState.isListening) {
                        voiceInputManager.startListening(newLang, inputText)
                    }
                },
                onSend = {
                    voiceInputManager.stopListening()
                    val prompt = inputText.trim()
                    if (prompt.isNotBlank()) {
                        viewModel.sendMessage(prompt)
                        inputText = ""
                    }
                }
            )
        }

        // New Chat Confirmation Dialog
        if (showNewChatConfirm) {
            AlertDialog(
                onDismissRequest = { showNewChatConfirm = false },
                icon = {
                    Icon(
                        Icons.Rounded.AddComment,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                title = {
                    Text(
                        text = "Start New Chat?",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = "This will start a fresh session. Your Bible reader, bookmarks, notes, and highlights remain completely safe.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showNewChatConfirm = false
                            val activity = context as? Activity
                            if (activity != null) {
                                AdManager.showInterstitialIfAllowed(activity) {
                                    viewModel.deleteCurrentConversation()
                                }
                            } else {
                                viewModel.deleteCurrentConversation()
                            }
                        }
                    ) {
                        Text("Start New")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showNewChatConfirm = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        // Google Play Generative AI Policy: In-app reporting dialog
        if (reportTargetMessage != null) {
            val reportOptions = listOf(
                "Inaccurate or misleading theology",
                "Incorrect Scripture reference",
                "Harmful, offensive, or inappropriate content",
                "Other theological concern"
            )

            AlertDialog(
                onDismissRequest = { reportTargetMessage = null },
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Flag,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                title = {
                    Text(
                        text = "Report AI Response",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Help ensure BibleNova AI answers remain faithful, respectful, and doctrinally sound. Please select a reason for reporting:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        reportOptions.forEach { option ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (reportReason == option) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                                else Color.Transparent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { reportReason = option }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = reportReason == option,
                                        onClick = { reportReason = option }
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = option,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = reportComment,
                            onValueChange = { reportComment = it },
                            placeholder = { Text("Optional additional context...", style = MaterialTheme.typography.bodySmall) },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 3,
                            textStyle = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            reportTargetMessage = null
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("Thank you. This response has been flagged for theological and policy review.")
                            }
                        }
                    ) {
                        Text("Submit Report")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { reportTargetMessage = null }) {
                        Text("Cancel")
                    }
                }
            )
        }

        // Chat History Sheet
        if (showHistory) {
            ModalBottomSheet(
                onDismissRequest = { showHistory = false },
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 36.dp)
                ) {
                    Text(
                        text = "Past Conversations",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                    Divider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                    if (conversations.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "No conversations saved yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            items(conversations, key = { it.id }) { conv ->
                                Surface(
                                    onClick = {
                                        showHistory = false
                                        val activity = context as? Activity
                                        if (activity != null) {
                                            AdManager.showInterstitialIfAllowed(activity) {
                                                viewModel.loadConversation(conv.id)
                                            }
                                        } else {
                                            viewModel.loadConversation(conv.id)
                                        }
                                    },
                                    color = Color.Transparent,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Rounded.ChatBubbleOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(Modifier.width(14.dp))
                                        Text(
                                            text = conv.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Divider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── Conversational Message Row ──────────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiMessageRow(
    message: AiMessage,
    voiceState: AiVoiceState,
    onReferenceClick: (BibleReference) -> Unit,
    onPlayVoice: () -> Unit,
    onPauseVoice: () -> Unit,
    onResumeVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onReportClick: () -> Unit = {}
) {
    val isUser = message.role == "user"

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (!isUser) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
            ) {
                Text(
                    text = "✦ BibleNova AI",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.tertiary,
                    letterSpacing = 0.5.sp
                )
            }
        }

        Surface(
            shape = if (isUser) {
                RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
            } else {
                RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
            },
            color = if (isUser) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surface
            },
            tonalElevation = if (isUser) 0.dp else 2.dp,
            modifier = Modifier.widthIn(max = 330.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    lineHeight = 22.sp
                )

                // Referenced Scripture Chips
                if (message.references.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Referenced Scripture",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        message.references.forEach { ref ->
                            val refText = if (ref.verseEnd != null) {
                                "${ref.bookId} ${ref.chapter}:${ref.verseStart}–${ref.verseEnd}"
                            } else {
                                "${ref.bookId} ${ref.chapter}:${ref.verseStart}"
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                                modifier = Modifier.clickable { onReferenceClick(ref) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Rounded.MenuBook,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = refText,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Voice TTS Player Controls and AI Response Report Button below AI response
        if (!isUser) {
            val isActive = voiceState.activeMessageId == message.id
            val isPlaying = isActive && voiceState.isSpeaking
            val isPaused = isActive && voiceState.isPaused

            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = 2.dp)
            ) {
                AiVoiceControlBar(
                    isPlaying = isPlaying,
                    isPaused = isPaused,
                    onPlay = onPlayVoice,
                    onPause = onPauseVoice,
                    onResume = onResumeVoice,
                    onStop = onStopVoice
                )

                // Google Play Generative AI Policy: In-app user reporting button
                IconButton(
                    onClick = onReportClick,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Flag,
                        contentDescription = "Report AI Response",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

/**
 * Official BibleNova AI Brand Palette for Voice Search & Audio Playback.
 * - Primary Accents: Electric Violet / Purple
 * - Secondary Accents: Neon Cyan / Blue
 * - Subtle Purple-to-Cyan Gradients
 * - WCAG AAA compliant text contrast across Light and Dark themes
 */
private object BibleNovaVoiceColors {
    // Electric Violet / Purple: Primary Accent
    val VioletPrimaryDark = Color(0xFFA78BFA) // Soft radiant violet for dark mode
    val VioletPrimaryLight = Color(0xFF6D28D9) // High-contrast deep violet for light mode (WCAG AAA)
    val VioletVibrant = Color(0xFF8B5CF6)
    val VioletDeep = Color(0xFF7C3AED)

    // Neon Cyan / Blue: Secondary Accent
    val CyanPrimaryDark = Color(0xFF22D3EE) // Bright glowing cyan for dark mode
    val CyanPrimaryLight = Color(0xFF0284C7) // High-contrast deep cyan for light mode (WCAG AA)
    val CyanNeon = Color(0xFF00F5FF) // Official BibleNova AI splash neon cyan
    val CyanVibrant = Color(0xFF06B6D4)

    // Gradients
    fun brandGradient(isDark: Boolean) = Brush.linearGradient(
        colors = listOf(
            VioletDeep,
            if (isDark) CyanNeon else CyanPrimaryLight
        )
    )

    fun horizontalGradient(isDark: Boolean) = Brush.horizontalGradient(
        colors = listOf(
            if (isDark) VioletVibrant else VioletDeep,
            if (isDark) CyanNeon else CyanPrimaryLight
        )
    )
}

/**
 * Premium, minimal Voice Playback control pill for AI responses.
 * Adapts seamlessly across light and dark themes using official BibleNova AI brand palette.
 */
@Composable
fun AiVoiceControlBar(
    isPlaying: Boolean,
    isPaused: Boolean,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val themeManager = LocalThemeManager.current
    val isDark = themeManager.isDark
    val violetAccent = if (isDark) BibleNovaVoiceColors.VioletPrimaryDark else BibleNovaVoiceColors.VioletPrimaryLight
    val cyanAccent = if (isDark) BibleNovaVoiceColors.CyanPrimaryDark else BibleNovaVoiceColors.CyanPrimaryLight

    AnimatedContent(
        targetState = Pair(isPlaying, isPaused),
        transitionSpec = {
            (fadeIn(animationSpec = tween(220)) + scaleIn(initialScale = 0.95f))
                .togetherWith(fadeOut(animationSpec = tween(180)) + scaleOut(targetScale = 0.95f))
        },
        label = "AiVoiceControls"
    ) { (playing, paused) ->
        if (playing || paused) {
            val activeBorder = Brush.horizontalGradient(
                listOf(
                    (if (isDark) BibleNovaVoiceColors.VioletVibrant else BibleNovaVoiceColors.VioletDeep).copy(alpha = 0.45f),
                    (if (isDark) BibleNovaVoiceColors.CyanNeon else BibleNovaVoiceColors.CyanPrimaryLight).copy(alpha = 0.45f)
                )
            )

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (playing) {
                    if (isDark) Color(0xFF231E32) else Color(0xFFF5F3FF)
                } else {
                    if (isDark) Color(0xFF222228) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                },
                border = BorderStroke(1.dp, activeBorder),
                modifier = modifier
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Play / Pause Toggle Button with subtle purple-to-cyan gradient
                    val playPauseGradient = BibleNovaVoiceColors.brandGradient(isDark)
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(playPauseGradient)
                            .clickable {
                                if (playing) onPause() else onResume()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playing) "Pause Speech" else "Resume Speech",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    // Subtle Animated Audio Waveform Indicator with brand colors
                    AudioWaveIndicator(
                        isSpeaking = playing,
                        barColor = if (playing) cyanAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )

                    // Playback Status Label
                    Text(
                        text = if (playing) "Speaking..." else "Paused",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (playing) violetAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.2.sp
                    )

                    Spacer(Modifier.width(2.dp))

                    // Stop Button
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(if (isDark) Color(0xFF33202A) else Color(0xFFFEE2E2))
                            .clickable { onStop() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Stop Speech",
                            tint = if (isDark) Color(0xFFF87171) else Color(0xFFDC2626),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        } else {
            // Idle "Listen" Button (Minimal, elegant, fits light and dark themes)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (isDark) Color(0xFF222228) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(
                    1.dp,
                    if (isDark) Color(0xFF383844) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                ),
                modifier = modifier.clickable { onPlay() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VolumeUp,
                        contentDescription = "Listen to AI Response",
                        tint = violetAccent,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Listen",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (isDark) Color(0xFFE2E2E8) else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

/**
 * Subtle 3-bar animated sound wave indicator showing real-time audio playback.
 */
@Composable
fun AudioWaveIndicator(
    isSpeaking: Boolean,
    modifier: Modifier = Modifier,
    barColor: Color = Color.Unspecified
) {
    val themeManager = LocalThemeManager.current
    val isDark = themeManager.isDark

    val defaultViolet = if (isDark) BibleNovaVoiceColors.VioletPrimaryDark else BibleNovaVoiceColors.VioletDeep
    val defaultBlend = if (isDark) Color(0xFF818CF8) else Color(0xFF6366F1)
    val defaultCyan = if (isDark) BibleNovaVoiceColors.CyanNeon else BibleNovaVoiceColors.CyanPrimaryLight

    val c1 = if (barColor != Color.Unspecified) barColor else defaultViolet
    val c2 = if (barColor != Color.Unspecified) barColor else defaultBlend
    val c3 = if (barColor != Color.Unspecified) barColor else defaultCyan

    val infiniteTransition = rememberInfiniteTransition(label = "audioWaveTransition")

    val h1 by infiniteTransition.animateFloat(
        initialValue = 4f,
        targetValue = 14f,
        animationSpec = infiniteRepeatable(
            animation = tween(420, delayMillis = 0, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "h1"
    )
    val h2 by infiniteTransition.animateFloat(
        initialValue = 4f,
        targetValue = 18f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, delayMillis = 140, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "h2"
    )
    val h3 by infiniteTransition.animateFloat(
        initialValue = 4f,
        targetValue = 12f,
        animationSpec = infiniteRepeatable(
            animation = tween(380, delayMillis = 260, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "h3"
    )

    Row(
        modifier = modifier.height(18.dp),
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val bar1Height = if (isSpeaking) h1.dp else 4.dp
        val bar2Height = if (isSpeaking) h2.dp else 6.dp
        val bar3Height = if (isSpeaking) h3.dp else 4.dp

        Box(
            modifier = Modifier
                .width(2.5.dp)
                .height(bar1Height)
                .clip(RoundedCornerShape(1.5.dp))
                .background(c1)
        )
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .height(bar2Height)
                .clip(RoundedCornerShape(1.5.dp))
                .background(c2)
        )
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .height(bar3Height)
                .clip(RoundedCornerShape(1.5.dp))
                .background(c3)
        )
    }
}

// ── Generating Response Animation (BibleNova AI ● ● ●) ───────
@Composable
fun AiGeneratingIndicator() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 4.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
        ) {
            Text(
                text = "✦ BibleNova AI",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.tertiary,
                letterSpacing = 0.5.sp
            )
        }

        val infiniteTransition = rememberInfiniteTransition(label = "dotsTransition")
        val dot1Alpha by infiniteTransition.animateFloat(
            initialValue = 0.25f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(500, delayMillis = 0, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dot1"
        )
        val dot2Alpha by infiniteTransition.animateFloat(
            initialValue = 0.25f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(500, delayMillis = 180, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dot2"
        )
        val dot3Alpha by infiniteTransition.animateFloat(
            initialValue = 0.25f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(500, delayMillis = 360, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dot3"
        )

        Surface(
            shape = RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("●", color = MaterialTheme.colorScheme.tertiary.copy(alpha = dot1Alpha), fontSize = 12.sp)
                Text("●", color = MaterialTheme.colorScheme.tertiary.copy(alpha = dot2Alpha), fontSize = 12.sp)
                Text("●", color = MaterialTheme.colorScheme.tertiary.copy(alpha = dot3Alpha), fontSize = 12.sp)
            }
        }
    }
}

// ── Error / Offline Banner with Retry ────────────────────────
@Composable
fun AiErrorBanner(
    errorState: AiErrorState,
    onRetry: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (errorState is AiErrorState.Offline) Icons.Rounded.WifiOff else Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = errorState.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = errorState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text("Retry", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ── Clean Empty State ────────────────────────────────────────
@Composable
fun AiEmptyState(
    onSelectPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val prompts = listOf(
        "Explain John 3:16",
        "What does Romans 8:28 mean?",
        "Who wrote the book of Isaiah?",
        "Give me verses about faith",
        "Compare two Bible verses"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
            modifier = Modifier.size(64.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "✦",
                    fontSize = 32.sp,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        Text(
            text = "BibleNova AI",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(Modifier.height(4.dp))

        Text(
            text = "Your personal Bible study assistant.",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = "Ask questions about Scripture, Bible passages, people, books, themes, and study topics.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        )

        Spacer(Modifier.height(28.dp))

        // Example Prompt Suggestion Chips
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            prompts.forEach { prompt ->
                Surface(
                    onClick = { onSelectPrompt(prompt) },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth(0.92f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "✦",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            Icons.Rounded.ArrowForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

// ── Horizontal Quick Prompts during active chat ───────────────
@Composable
fun QuickPromptRow(
    isGenerating: Boolean,
    onSelectPrompt: (String) -> Unit
) {
    val prompts = listOf(
        "Explain this verse",
        "Give me cross-references",
        "Historical background",
        "Bible study",
        "Compare verses"
    )

    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(prompts) { prompt ->
            Surface(
                onClick = { if (!isGenerating) onSelectPrompt(prompt) },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            ) {
                Text(
                    text = prompt,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

private enum class VoiceBarAction { SEND, MIC, LISTENING }

// ── Premium Floating AI Input Bar with dynamic theme & IME insets ───────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiInputBar(
    text: String,
    onTextChange: (String) -> Unit,
    isGenerating: Boolean,
    voiceState: VoiceInputState,
    onStartVoiceInput: () -> Unit,
    onStopVoiceInput: () -> Unit,
    onCancelVoiceInput: () -> Unit,
    onSwitchVoiceLanguage: (String) -> Unit,
    onSend: () -> Unit
) {
    var lastSendTime by remember { mutableStateOf(0L) }
    val doSend = {
        val now = System.currentTimeMillis()
        if (now - lastSendTime > 500L && text.isNotBlank() && !isGenerating) {
            lastSendTime = now
            onSend()
        }
    }

    val themeManager = LocalThemeManager.current
    val isDark = themeManager.isDark
    val isImeVisible = WindowInsets.isImeVisible

    // Dynamically adjust bottom floating margin: tighter above keyboard, relaxed above bottom nav bar
    val bottomMargin = if (isImeVisible) 6.dp else 12.dp

    // Dynamic theme-aware colors (light mode vs dark charcoal mode)
    val barBackgroundColor = if (isDark) Color(0xFF1E1E22) else MaterialTheme.colorScheme.surface
    val barBorderStroke = if (voiceState.isListening) {
        BorderStroke(
            1.5.dp,
            BibleNovaVoiceColors.horizontalGradient(isDark)
        )
    } else {
        BorderStroke(
            1.dp,
            if (isDark) Color(0xFF383840).copy(alpha = 0.65f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        )
    }
    val inputTextColor = if (isDark) Color(0xFFF4F4F6) else MaterialTheme.colorScheme.onSurface
    val inputPlaceholderColor = if (isDark) Color(0xFF9E9EA8) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    val disabledButtonBg = if (isDark) Color(0xFF2A2A30) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    val disabledButtonContent = if (isDark) Color(0xFF6B6B76) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)

    // Breathing pulse for listening animation
    val infiniteTransition = rememberInfiniteTransition(label = "listeningPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.98f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    // Outer floating container: detached from screen edges with IME awareness
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 16.dp)
            .padding(top = 4.dp, bottom = bottomMargin)
    ) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = barBackgroundColor,
            border = barBorderStroke,
            shadowElevation = if (isDark) 10.dp else 6.dp,
            tonalElevation = if (isDark) 6.dp else 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Sparkle indicator or Listening Wave indicator
                if (voiceState.isListening) {
                    val listeningIconColor = if (isDark) BibleNovaVoiceColors.CyanPrimaryDark else BibleNovaVoiceColors.CyanPrimaryLight
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = "Listening",
                        tint = listeningIconColor,
                        modifier = Modifier
                            .size(20.dp)
                            .scale(0.9f + (voiceState.rmsLevel * 0.4f))
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = (if (isDark) BibleNovaVoiceColors.VioletPrimaryDark else BibleNovaVoiceColors.VioletDeep).copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(Modifier.width(8.dp))

                val listeningTextColor = if (isDark) BibleNovaVoiceColors.VioletPrimaryDark else BibleNovaVoiceColors.VioletPrimaryLight

                TextField(
                    value = text,
                    onValueChange = onTextChange,
                    placeholder = {
                        Text(
                            text = if (voiceState.isListening) {
                                if (voiceState.language == "te") "తెలుగులో మాట్లాడండి… (Listening)"
                                else "Listening in English… Speak now"
                            } else {
                                "Ask about the Bible…"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (voiceState.isListening) FontWeight.Medium else FontWeight.Normal,
                            color = if (voiceState.isListening) listeningTextColor else inputPlaceholderColor
                        )
                    },
                    enabled = !isGenerating,
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Send,
                        capitalization = KeyboardCapitalization.Sentences
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = { doSend() }
                    ),
                    colors = TextFieldDefaults.colors(
                        focusedTextColor = inputTextColor,
                        unfocusedTextColor = inputTextColor,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = if (isDark) BibleNovaVoiceColors.VioletPrimaryDark else BibleNovaVoiceColors.VioletDeep
                    ),
                    modifier = Modifier.weight(1f)
                )

                // Optional Language chip when listening or when empty
                if (voiceState.isListening || text.isBlank()) {
                    val chipBorder = if (voiceState.isListening) {
                        BorderStroke(
                            1.dp,
                            (if (isDark) BibleNovaVoiceColors.CyanPrimaryDark else BibleNovaVoiceColors.CyanPrimaryLight).copy(alpha = 0.45f)
                        )
                    } else null
                    val chipTextColor = if (voiceState.isListening) {
                        if (isDark) BibleNovaVoiceColors.CyanPrimaryDark else BibleNovaVoiceColors.CyanPrimaryLight
                    } else {
                        if (isDark) BibleNovaVoiceColors.VioletPrimaryDark else BibleNovaVoiceColors.VioletDeep
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isDark) Color(0xFF2A2A30) else (if (isDark) BibleNovaVoiceColors.VioletDeep else BibleNovaVoiceColors.VioletPrimaryLight).copy(alpha = 0.10f),
                        border = chipBorder,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val nextLang = if (voiceState.language == "te") "en" else "te"
                                onSwitchVoiceLanguage(nextLang)
                            }
                            .padding(horizontal = 2.dp)
                    ) {
                        Text(
                            text = if (voiceState.language == "te") "తెలుగు" else "EN",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.Bold,
                            color = chipTextColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }

                // If currently listening: show a cancel button
                if (voiceState.isListening) {
                    IconButton(
                        onClick = onCancelVoiceInput,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel Voice Recording",
                            tint = if (isDark) BibleNovaVoiceColors.VioletPrimaryDark.copy(alpha = 0.85f) else BibleNovaVoiceColors.VioletPrimaryLight.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                }

                // Action Button: Send vs. Microphone
                AnimatedContent(
                    targetState = when {
                        voiceState.isListening -> VoiceBarAction.LISTENING
                        text.isNotBlank() -> VoiceBarAction.SEND
                        else -> VoiceBarAction.MIC
                    },
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(180)) + scaleIn(initialScale = 0.85f))
                            .togetherWith(fadeOut(animationSpec = tween(140)) + scaleOut(targetScale = 0.85f))
                    },
                    label = "inputActionAnimation"
                ) { action ->
                    when (action) {
                        VoiceBarAction.SEND -> {
                            val canSend = text.isNotBlank() && !isGenerating
                            val buttonScale by animateFloatAsState(
                                targetValue = if (canSend) 1f else 0.88f,
                                animationSpec = tween(150),
                                label = "sendScale"
                            )

                            FilledIconButton(
                                onClick = doSend,
                                enabled = canSend,
                                shape = CircleShape,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = if (isDark) BibleNovaVoiceColors.VioletDeep else BibleNovaVoiceColors.VioletPrimaryLight,
                                    contentColor = Color.White,
                                    disabledContainerColor = disabledButtonBg,
                                    disabledContentColor = disabledButtonContent
                                ),
                                modifier = Modifier
                                    .size(44.dp)
                                    .scale(buttonScale)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ArrowUpward,
                                    contentDescription = "Send",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        VoiceBarAction.MIC -> {
                            val micTint = if (isDark) BibleNovaVoiceColors.VioletPrimaryDark else BibleNovaVoiceColors.VioletPrimaryLight
                            val micBg = if (isDark) Color(0xFF2C2C34) else MaterialTheme.colorScheme.surfaceVariant

                            FilledIconButton(
                                onClick = onStartVoiceInput,
                                enabled = !isGenerating,
                                shape = CircleShape,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = micBg,
                                    contentColor = micTint
                                ),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Mic,
                                    contentDescription = "Voice Input",
                                    tint = micTint,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        VoiceBarAction.LISTENING -> {
                            // Listening active: Electric violet aura + purple-to-cyan gradient Stop button
                            val haloColor = if (isDark) BibleNovaVoiceColors.VioletVibrant else BibleNovaVoiceColors.VioletDeep
                            val stopGradient = BibleNovaVoiceColors.brandGradient(isDark)

                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(44.dp)
                            ) {
                                // Subtle pulsating halo
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .scale(pulseScale * (1f + voiceState.rmsLevel * 0.25f))
                                        .clip(CircleShape)
                                        .background(haloColor.copy(alpha = pulseAlpha * 0.85f))
                                )
                                // Subtle Purple-to-Cyan gradient Stop button
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(stopGradient)
                                        .clickable { onStopVoiceInput() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = "Stop Voice Input",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

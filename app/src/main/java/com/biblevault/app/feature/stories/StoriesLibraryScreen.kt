package com.biblevault.app.feature.stories

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.core.privacy.AgePolicyState
import com.biblevault.app.core.stories.StoryEntry
import com.biblevault.app.core.stories.StoryOutputFormat
import com.biblevault.app.core.stories.StoryVoiceState
import com.biblevault.app.core.stories.rememberStoryIllustrationBitmap
import com.biblevault.app.feature.ask.AiInputBar
import com.biblevault.app.feature.ask.AiVoiceControlBar
import com.biblevault.app.feature.ask.voice.VoiceInputManager

/**
 * Conversational Bible Stories screen matching the original Ask AI UI.
 *
 * - Opens completely empty: NO story lists, cards, categories, tabs, or suggestions.
 * - Retrieves ONLY the requested story from the local 117 bilingual stories database.
 * - Shows one relevant locally stored cinematic illustration per matched story when available.
 * - ZERO external AI or image API calls at runtime.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoriesLibraryScreen(
    onNavigateBack: () -> Unit,
    onOpenStory: (String) -> Unit,
    onNavigateToUpgrade: () -> Unit,
    viewModel: StoriesViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val messages by viewModel.messages.collectAsState()
    val lang by viewModel.selectedLanguage.collectAsState()
    val quota by viewModel.quota.collectAsState()
    val conversations by viewModel.conversations.collectAsState()
    val unlockedIds by viewModel.unlockedIds.collectAsState()
    val bookmarkedIds by viewModel.bookmarkedIds.collectAsState()
    val isPro by viewModel.isProActive.collectAsState()
    val pendingUnlock by viewModel.pendingUnlockStory.collectAsState()
    val isVerifying by viewModel.isVerifyingReward.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val voiceState by viewModel.voiceState.collectAsState()

    var inputText by remember { mutableStateOf("") }
    var voiceLanguage by remember(lang) { mutableStateOf(lang) }
    var activeVoiceMessageId by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    var renameTargetId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTargetId by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }

    val voiceInputManager = remember {
        VoiceInputManager(
            context = context,
            onTextRecognized = { recognized, _ ->
                inputText = recognized
            }
        )
    }
    val voiceInputState by voiceInputManager.state.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            voiceInputManager.startListening(voiceLanguage, inputText)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            voiceInputManager.destroy()
            viewModel.voiceReader.stop()
        }
    }

    LaunchedEffect(voiceInputState.errorMessage) {
        voiceInputState.errorMessage?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Short)
            voiceInputManager.clearError()
        }
    }

    LaunchedEffect(voiceState.errorMessage) {
        voiceState.errorMessage?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Long)
        }
    }

    LaunchedEffect(statusMessage) {
        statusMessage?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Long)
            viewModel.clearStatusMessage()
        }
    }

    // Preload rewarded ad ONLY for eligible verified-adult Free accounts (never Pro or restricted)
    val currentAgeBand by AgePolicyState.ageBand.collectAsState()
    val currentPolicy = remember(currentAgeBand, isPro) { AgePolicyState.currentPolicy }
    LaunchedEffect(isPro, currentAgeBand, currentPolicy.allowAdsAtAll) {
        if (!isPro && currentPolicy.allowAdsAtAll) {
            AdManager.preloadRewardedAd(context)
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
        }
    }

    // Subtle breathing glow orb matching AskScreen top bar
    val infiniteTransition = rememberInfiniteTransition(label = "storiesOrbTransition")
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "storiesGlowAlpha"
    )

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                TopAppBar(
                    windowInsets = WindowInsets(0.dp),
                    navigationIcon = {
                        IconButton(onClick = {
                            viewModel.voiceReader.stop()
                            onNavigateBack()
                        }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(34.dp)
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
                                    imageVector = Icons.Rounded.MenuBook,
                                    contentDescription = "Bible Stories",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Bible Stories",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                                Text(
                                    text = "Story Assistant",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                    maxLines = 1
                                )
                            }
                        }
                    },
                    actions = {
                        Surface(
                            onClick = {
                                val next = if (lang == "en") "te" else "en"
                                viewModel.setLanguage(next)
                                voiceLanguage = next
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            ) {
                                Text(
                                    text = if (lang == "en") "తెలుగు" else "EN",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                viewModel.resetConversation()
                                activeVoiceMessageId = null
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddComment,
                                contentDescription = "New Story Chat",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = { showHistory = true },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = "Story Chat History",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
        ) {
            // Slim Story unlock quota strip matching Ask AI (only for Pro or ad-eligible Free adults)
            if (isPro || currentPolicy.allowAdsAtAll) {
                val isLimitReached = !isPro && !quota.unlimited && quota.remaining <= 0
                Surface(
                    color = if (isLimitReached) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val label = when {
                            isPro -> "Pro • Unlimited Bible Stories"
                            isLimitReached -> "Stories: 0/${quota.dailyLimit} • Resets ${quota.formattedResetTime()}"
                            else -> "Stories: ${quota.remaining}/${quota.dailyLimit} • Resets ${quota.formattedResetTime()}"
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isLimitReached) FontWeight.Bold else FontWeight.Medium,
                            color = if (isLimitReached) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (isLimitReached && viewModel.canUpgrade() && com.biblevault.app.core.config.FeatureFlags.NEW_PURCHASES_ENABLED) {
                            TextButton(
                                onClick = onNavigateToUpgrade,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text(
                                    text = "Upgrade",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            if (isVerifying) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Verifying your reward...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Empty Conversational State — NO story lists, cards, categories, or suggestions!
            if (messages.isEmpty()) {
                StoriesEmptyChatState(
                    language = lang,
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
                        val effectiveUnlocked = msg.story?.let {
                            msg.isUnlocked || unlockedIds.contains(it.id) || viewModel.isUnlocked(it.id)
                        } ?: false
                        val isBookmarked = msg.story?.let { it.id in bookmarkedIds } ?: false

                        StoryChatMessageRow(
                            message = msg.copy(isUnlocked = effectiveUnlocked),
                            isBookmarked = isBookmarked,
                            isVoiceActive = activeVoiceMessageId == msg.id,
                            voiceState = voiceState,
                            onUnlockClick = { story -> viewModel.requestStoryUnlock(story) },
                            onOpenFullReader = { story ->
                                viewModel.requestStoryOpen(story, onOpenStory)
                            },
                            onBookmarkToggle = { story -> viewModel.toggleBookmark(story.id) },
                            onPlayVoice = { story ->
                                activeVoiceMessageId = msg.id
                                viewModel.speakStory(story, msg.language, msg.format, msg.narratorCount)
                            },
                            onPauseVoice = { viewModel.voiceReader.pause() },
                            onResumeVoice = { viewModel.voiceReader.resume() },
                            onStopVoice = {
                                activeVoiceMessageId = null
                                viewModel.voiceReader.stop()
                            },
                            onSelectClarification = { story ->
                                viewModel.selectClarificationStory(story)
                            }
                        )
                    }
                }
            }

            // Floating Input Bar matching original AskScreen
            AiInputBar(
                text = inputText,
                onTextChange = { inputText = it },
                isGenerating = isVerifying,
                voiceState = voiceInputState,
                onStartVoiceInput = {
                    viewModel.voiceReader.stop()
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
                onStopVoiceInput = { voiceInputManager.stopListening() },
                onCancelVoiceInput = { voiceInputManager.cancelListening() },
                onSwitchVoiceLanguage = { newLang ->
                    voiceLanguage = newLang
                    viewModel.setLanguage(newLang)
                    if (voiceInputState.isListening) {
                        voiceInputManager.startListening(newLang, inputText)
                    }
                },
                onSend = {
                    voiceInputManager.stopListening()
                    val prompt = inputText.trim()
                    if (prompt.isNotBlank()) {
                        viewModel.sendStoryMessage(prompt)
                        inputText = ""
                    }
                }
            )
        }
    }

    // Voluntary Rewarded Ad Confirmation Dialog (never auto-launches ads)
    pendingUnlock?.let { story ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissUnlockDialog() },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.PlayCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = {
                Text("Unlock Bible Story", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            },
            text = {
                val remaining = quota.remaining.coerceAtLeast(0)
                Text(
                    text = "Watch one rewarded ad to unlock this complete Bible story, including narration, drama script, prayer and quiz. ($remaining of ${quota.dailyLimit} unlocks left today)",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    enabled = !isVerifying,
                    onClick = { viewModel.confirmWatchAdAndUnlock(activity, story) }
                ) {
                    Text("Watch Ad & Unlock")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissUnlockDialog() }) {
                    Text("Not Now")
                }
            }
        )
    }
    // Stories Chat History Sheet (separate from Ask AI History; supports open, rename, delete)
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
                    .padding(bottom = 32.dp)
            ) {
                Text(
                    text = "Stories History",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                if (conversations.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No story conversations saved yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(conversations, key = { it.id }) { conv ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showHistory = false
                                        viewModel.openConversation(conv.id)
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MenuBook,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = conv.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = if (conv.language == "te") "తెలుగు" else "English",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        renameTargetId = conv.id
                                        renameText = conv.title
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Rename chat",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { deleteTargetId = conv.id },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete chat",
                                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f))
                        }
                    }
                }
            }
        }
    }

    renameTargetId?.let { targetId ->
        AlertDialog(
            onDismissRequest = { renameTargetId = null },
            title = { Text("Rename Story Chat", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    placeholder = { Text("Conversation title") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        viewModel.renameConversation(targetId, renameText)
                        renameTargetId = null
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTargetId = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    deleteTargetId?.let { targetId ->
        AlertDialog(
            onDismissRequest = { deleteTargetId = null },
            title = { Text("Delete Story Chat?", fontWeight = FontWeight.Bold) },
            text = {
                Text("This removes the saved conversation from Stories History. Your unlocked stories remain safe.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteConversation(targetId)
                        deleteTargetId = null
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetId = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun StoriesEmptyChatState(
    language: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
            modifier = Modifier.size(64.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.MenuBook,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(30.dp)
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        Text(
            text = if (language == "te") "బైబిల్ కథలు" else "Bible Stories",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = if (language == "te") {
                "పెద్దల బైబిల్ అధ్యయనం, తల్లిదండ్రులు మరియు ఉపాధ్యాయుల కోసం ఏదైనా బైబిల్ కథను తెలుగు, ఇంగ్లీష్ లేదా రోమన్ తెలుగులో అడగండి."
            } else {
                "Ask for any Bible story for adult study, parents, and educators in English, Telugu, or Roman Telugu."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun StoryChatMessageRow(
    message: StoryChatMessage,
    isBookmarked: Boolean,
    isVoiceActive: Boolean,
    voiceState: StoryVoiceState,
    onUnlockClick: (StoryEntry) -> Unit,
    onOpenFullReader: (StoryEntry) -> Unit,
    onBookmarkToggle: (StoryEntry) -> Unit,
    onPlayVoice: (StoryEntry) -> Unit,
    onPauseVoice: () -> Unit,
    onResumeVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onSelectClarification: (StoryEntry) -> Unit
) {
    val isUser = message.role == "user"

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (!isUser) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
            ) {
                Text(
                    text = "✦ Bible Stories",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.tertiary,
                    letterSpacing = 0.5.sp
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                ) {
                    Text(
                        text = message.sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        val story = message.story
        Surface(
            shape = if (isUser) {
                RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
            } else {
                RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
            },
            color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            tonalElevation = if (isUser) 0.dp else 2.dp,
            modifier = Modifier.widthIn(max = 340.dp)
        ) {
            if (isUser || story == null) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        lineHeight = 22.sp
                    )
                    if (message.clarificationOptions.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            message.clarificationOptions.forEach { option ->
                                OutlinedButton(
                                    onClick = { onSelectClarification(option) },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = option.localized(message.language).title,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Single requested Bible Story bubble with optional local cinematic illustration
                val illustration = rememberStoryIllustrationBitmap(story.id)
                val content = story.localized(message.language)

                Column {
                    if (illustration != null) {
                        Image(
                            bitmap = illustration,
                            contentDescription = content.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp))
                        )
                    }

                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = content.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${story.referenceLabel(message.language)} • ${story.estimatedMinutes} min",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )

                        if (!message.isUnlocked) {
                            Text(
                                text = content.intro,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 21.sp
                            )
                            Spacer(Modifier.height(2.dp))
                            Button(
                                onClick = { onUnlockClick(story) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.LockOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (message.language == "te") "ఈ కథను అన్‌లాక్ చేయండి" else "Unlock Bible Story",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        } else {
                            StoryUnlockedBody(
                                story = story,
                                language = message.language,
                                format = message.format,
                                narratorCount = message.narratorCount
                            )
                        }
                    }
                }
            }
        }

        // Voice playback, bookmark, and Full Reader controls below unlocked story bubble
        if (!isUser && story != null && message.isUnlocked) {
            val isPlaying = isVoiceActive && voiceState.isSpeaking
            val isPaused = isVoiceActive && voiceState.isPaused

            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = 2.dp)
            ) {
                AiVoiceControlBar(
                    isPlaying = isPlaying,
                    isPaused = isPaused,
                    onPlay = { onPlayVoice(story) },
                    onPause = onPauseVoice,
                    onResume = onResumeVoice,
                    onStop = onStopVoice
                )
                Surface(
                    onClick = { onOpenFullReader(story) },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MenuBook,
                            contentDescription = "Full Reader",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (message.language == "te") "పూర్తి కథ" else "Full Reader",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                IconButton(
                    onClick = { onBookmarkToggle(story) },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        contentDescription = if (isBookmarked) "Remove bookmark" else "Bookmark story",
                        tint = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryUnlockedBody(
    story: StoryEntry,
    language: String,
    format: StoryOutputFormat,
    narratorCount: Int?
) {
    val content = story.localized(language)
    when (format) {
        StoryOutputFormat.SHORT -> {
            Text(
                text = content.shortStory,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 22.sp
            )
            StoryMiniReflection(label = if (language == "te") "నీతి" else "Moral", text = content.moral)
        }

        StoryOutputFormat.MORAL -> {
            StoryMiniReflection(label = if (language == "te") "నీతి" else "Moral of the Story", text = content.moral)
            StoryMiniReflection(label = if (language == "te") "జీవిత అన్వయం" else "Life Application", text = content.lifeApplication)
        }

        StoryOutputFormat.PRAYER -> {
            StoryMiniReflection(label = if (language == "te") "ప్రార్థన" else "Prayer", text = content.prayer)
        }

        StoryOutputFormat.NARRATOR -> {
            val count = narratorCount ?: 2
            val lines = story.distributeNarrators(language, count)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                lines.forEach { (num, paragraph) ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (language == "te") "వ్యాఖ్యాత $num" else "Narrator $num",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = paragraph,
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 21.sp
                        )
                    }
                }
            }
        }

        StoryOutputFormat.DRAMA -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${if (language == "te") "పాత్రలు" else "Characters"}: ${story.characters.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                content.scenes.forEach { scene ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "Scene ${scene.sceneNumber}: ${scene.title}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Narrator: ${scene.narration}",
                            style = MaterialTheme.typography.bodySmall,
                            lineHeight = 20.sp
                        )
                        scene.dialogues.forEach { d ->
                            Text(
                                text = "${d.speaker}: \"${d.line}\"",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 21.sp
                            )
                        }
                    }
                }
            }
        }

        StoryOutputFormat.QUIZ -> {
            val selected = remember(story.id, language) { mutableStateMapOf<Int, Int>() }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                content.quiz.forEachIndexed { qIdx, q ->
                    val picked = selected[qIdx]
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${qIdx + 1}. ${q.question}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        q.options.forEachIndexed { optIdx, opt ->
                            val isPicked = picked == optIdx
                            val isCorrect = optIdx == q.correctIndex
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = when {
                                    picked != null && isCorrect -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                    isPicked && !isCorrect -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selected[qIdx] = optIdx }
                            ) {
                                Text(
                                    text = "${'A' + optIdx}) $opt",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                        if (picked != null) {
                            Text(
                                text = q.explanation,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (selected.size == content.quiz.size && content.quiz.isNotEmpty()) {
                    val score = content.quiz.indices.count { selected[it] == content.quiz[it].correctIndex }
                    Text(
                        text = "Score: $score / ${content.quiz.size}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        StoryOutputFormat.LISTEN,
        StoryOutputFormat.FULL -> {
            Text(
                text = content.fullStory,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 22.sp
            )
            StoryMiniReflection(label = if (language == "te") "నీతి" else "Moral of the Story", text = content.moral)
            StoryMiniReflection(label = if (language == "te") "ప్రార్థన" else "Prayer", text = content.prayer)
        }
    }
}

@Composable
private fun StoryMiniReflection(label: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            lineHeight = 21.sp
        )
    }
}

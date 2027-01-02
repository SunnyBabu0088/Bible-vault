package com.biblevault.app.feature.stories

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.core.stories.StoryEntry
import com.biblevault.app.core.stories.StoryReadingMode
import com.biblevault.app.core.stories.rememberStoryIllustrationBitmap

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryReaderScreen(
    storyId: String,
    onNavigateBack: () -> Unit,
    viewModel: StoriesViewModel = hiltViewModel()
) {
    val allStories by viewModel.allStories.collectAsState()
    val lang by viewModel.selectedLanguage.collectAsState()
    val bookmarkedIds by viewModel.bookmarkedIds.collectAsState()
    val voiceState by viewModel.voiceState.collectAsState()

    val story = remember(allStories, storyId) { allStories.firstOrNull { it.id == storyId } }
    var mode by remember { mutableStateOf(StoryReadingMode.SIMPLE) }
    var fontSizeSp by remember { mutableStateOf(16f) }
    var narratorCount by remember { mutableStateOf(2) }
    val selectedAnswers = remember(storyId) { mutableStateMapOf<Int, Int>() }
    var quizFinished by remember(storyId) { mutableStateOf(false) }

    LaunchedEffect(story?.id, mode) {
        story?.let { viewModel.saveProgress(it.id, mode, 0, completed = false) }
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.voiceReader.stop() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = story?.localized(lang)?.title ?: "Bible Story",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        story?.let {
                            Text(
                                text = it.referenceLabel(lang),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        viewModel.voiceReader.stop()
                        onNavigateBack()
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    story?.let { s ->
                        val bm = s.id in bookmarkedIds
                        IconButton(onClick = { viewModel.toggleBookmark(s.id) }) {
                            Icon(
                                imageVector = if (bm) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                contentDescription = "Bookmark"
                            )
                        }
                    }
                    TextButton(onClick = {
                        viewModel.voiceReader.stop()
                        viewModel.setLanguage(if (lang == "en") "te" else "en")
                    }) {
                        Text(if (lang == "en") "తెలుగు" else "EN", fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
    ) { padding ->
        if (story == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        val content = story.localized(lang)
        val maxNarrators = story.maxSupportedNarrators(lang)
        val effectiveNarrators = narratorCount.coerceIn(1, maxNarrators)
        val voiceLines = remember(story.id, lang) {
            buildList {
                add(content.title)
                addAll(content.narratorParagraphs)
                add("Moral of the Story: ${content.moral}")
                add(content.prayer)
            }
        }

        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // 5 Reading Mode Chips (switching never charges quota or shows ads!)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(StoryReadingMode.entries) { m ->
                    FilterChip(
                        selected = mode == m,
                        onClick = { mode = m },
                        label = { Text(m.label) }
                    )
                }
            }

            // Main content per mode
            val headerIllustration = rememberStoryIllustrationBitmap(story.id)
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (headerIllustration != null) {
                    item(key = "story_hero_illustration") {
                        Image(
                            bitmap = headerIllustration,
                            contentDescription = content.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(16.dp))
                        )
                    }
                }
                when (mode) {
                    StoryReadingMode.SIMPLE -> {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Font", style = MaterialTheme.typography.labelMedium)
                                FilledTonalIconButton(onClick = { fontSizeSp = (fontSizeSp - 1.5f).coerceAtLeast(13f) }, modifier = Modifier.size(32.dp)) {
                                    Text("A-", style = MaterialTheme.typography.labelSmall)
                                }
                                FilledTonalIconButton(onClick = { fontSizeSp = (fontSizeSp + 1.5f).coerceAtMost(24f) }, modifier = Modifier.size(32.dp)) {
                                    Text("A+", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        itemsIndexed(content.narratorParagraphs) { _, para ->
                            Text(
                                text = para,
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp * 1.55f).sp,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        item { StoryReflectionCard(content.moral, content.lifeApplication, content.memoryVerseRef, content.memoryVerseText, content.prayer) }
                    }

                    StoryReadingMode.NARRATOR -> {
                        item {
                            Text(
                                text = "Choose narrators (max $maxNarrators available)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items((1..maxNarrators).toList()) { count ->
                                    FilterChip(
                                        selected = effectiveNarrators == count,
                                        onClick = { narratorCount = count },
                                        label = { Text("$count") }
                                    )
                                }
                            }
                        }
                        val assignments = story.distributeNarrators(lang, effectiveNarrators)
                        itemsIndexed(assignments) { _, (num, text) ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("Narrator $num", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(4.dp))
                                    Text(text, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp)
                                }
                            }
                        }
                        item { StoryReflectionCard(content.moral, content.lifeApplication, content.memoryVerseRef, content.memoryVerseText, content.prayer) }
                    }

                    StoryReadingMode.DRAMA -> {
                        item {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("Drama Script", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("Characters: ${story.characters.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                                    Text("Dramatized dialogue is marked separately from Scripture quotations.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        items(content.scenes) { scene ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Scene ${scene.sceneNumber}: ${scene.title}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    Text("[${scene.stageDirection}]", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Narrator: ${scene.narration}", fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.45f).sp)
                                    scene.dialogues.forEach { d ->
                                        Text(
                                            text = "${d.speaker}: \"${d.line}\"",
                                            fontSize = fontSizeSp.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                        item { StoryReflectionCard(content.moral, content.lifeApplication, content.memoryVerseRef, content.memoryVerseText, content.prayer) }
                    }

                    StoryReadingMode.LISTEN -> {
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(onClick = { viewModel.voiceReader.previous() }) {
                                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous paragraph")
                                        }
                                        FilledIconButton(
                                            onClick = {
                                                if (voiceState.isSpeaking) viewModel.voiceReader.pause()
                                                else if (voiceState.isPaused) viewModel.voiceReader.resume()
                                                else viewModel.voiceReader.play(voiceLines, lang)
                                            },
                                            modifier = Modifier.size(52.dp)
                                        ) {
                                            Icon(if (voiceState.isSpeaking) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause")
                                        }
                                        IconButton(onClick = { viewModel.voiceReader.next() }) {
                                            Icon(Icons.Rounded.SkipNext, contentDescription = "Next paragraph")
                                        }
                                        IconButton(onClick = { viewModel.voiceReader.stop() }) {
                                            Icon(Icons.Rounded.Stop, contentDescription = "Stop")
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(0.8f to "0.8×", 1.0f to "1×", 1.25f to "1.25×", 1.5f to "1.5×").forEach { (spd, lbl) ->
                                            FilterChip(selected = voiceState.speed == spd, onClick = { viewModel.voiceReader.setSpeed(spd) }, label = { Text(lbl) })
                                        }
                                    }
                                    voiceState.errorMessage?.let { err ->
                                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                        if (voiceState.voiceMissingForLanguage) {
                                            TextButton(onClick = { viewModel.voiceReader.openVoiceInstallSettings() }) {
                                                Text("Install Device Voice Data")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        itemsIndexed(voiceLines) { idx, line ->
                            val active = idx == voiceState.currentIndex
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else androidx.compose.ui.graphics.Color.Transparent,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(10.dp)
                            ) {
                                Text(line, fontSize = fontSizeSp.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }

                    StoryReadingMode.QUIZ -> {
                        itemsIndexed(content.quiz) { qIdx, q ->
                            val picked = selectedAnswers[qIdx]
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("${qIdx + 1}. ${q.question}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    q.options.forEachIndexed { optIdx, opt ->
                                        val isPicked = picked == optIdx
                                        val isCorrect = optIdx == q.correctIndex
                                        OutlinedButton(
                                            onClick = {
                                                selectedAnswers[qIdx] = optIdx
                                                if (selectedAnswers.size == content.quiz.size) quizFinished = true
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                containerColor = when {
                                                    picked != null && isCorrect -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                                    isPicked && !isCorrect -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                                                    else -> androidx.compose.ui.graphics.Color.Transparent
                                                }
                                            )
                                        ) {
                                            Text(opt, modifier = Modifier.weight(1f))
                                            if (picked != null && isCorrect) Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                            else if (isPicked && !isCorrect) Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    if (picked != null) {
                                        Text(q.explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        if (quizFinished) {
                            item {
                                val score = content.quiz.indices.count { selectedAnswers[it] == content.quiz[it].correctIndex }
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("Score: $score / ${content.quiz.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        TextButton(onClick = {
                                            selectedAnswers.clear()
                                            quizFinished = false
                                        }) {
                                            Text("Retry")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoryReflectionCard(
    moral: String,
    lifeApp: String,
    memoryRef: String,
    memoryText: String,
    prayer: String
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Moral of the Story", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(moral, style = MaterialTheme.typography.bodyMedium)
            Text("Life Application", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(lifeApp, style = MaterialTheme.typography.bodyMedium)
            Text("Scripture — $memoryRef", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text("\"$memoryText\"", style = MaterialTheme.typography.bodySmall)
            Text("Prayer", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(prayer, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

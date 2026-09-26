package com.biblevault.app.feature.admin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ValidationScreen(
    viewModel: ValidationViewModel = hiltViewModel()
) {
    val books by viewModel.bookCount.collectAsState()
    val chapters by viewModel.chapterCount.collectAsState()
    val kjvVerses by viewModel.kjvVerseCount.collectAsState()
    val teluguVerses by viewModel.teluguVerseCount.collectAsState()
    val bookDiagnostics by viewModel.bookDiagnostics.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Database Validation") },
                actions = {
                    Button(onClick = { viewModel.resetDatabase() }) {
                        Text("Reset Database")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (teluguVerses == 0) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Complete Telugu Bible dataset is not present in the project.",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(vertical = 16.dp)
            ) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("KING JAMES VERSION (KJV)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Books: $books / 66")
                            Text("Chapters: $chapters / 1189")
                            Text("Verses: $kjvVerses")
                            Spacer(modifier = Modifier.height(8.dp))
                            
                            val isKjvComplete = books == 66 && kjvVerses >= 31102
                            Text(
                                "Status: ${if (isKjvComplete) "COMPLETE" else "INCOMPLETE"}",
                                color = if (isKjvComplete) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("TELUGU BIBLE", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Books: $books / 66")
                            Text("Chapters: $chapters / 1189")
                            Text("Verses: $teluguVerses")
                            Spacer(modifier = Modifier.height(8.dp))
                            
                            val isTeluguComplete = teluguVerses >= 31102
                            Text(
                                "Status: ${if (isTeluguComplete) "COMPLETE" else "INCOMPLETE (PENDING DATASET)"}",
                                color = if (isTeluguComplete) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("PARALLEL BIBLE SYNCHRONIZATION", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            
                            val matching = minOf(kjvVerses, teluguVerses)
                            val missingTelugu = maxOf(0, kjvVerses - teluguVerses)
                            
                            Text("Matching verses: $matching")
                            Text("Missing Telugu: $missingTelugu", color = if (missingTelugu > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                            Text("Missing KJV: 0")
                        }
                    }
                }
                
                item {
                    Text("PER-BOOK DIAGNOSTICS", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
                }
                
                items(bookDiagnostics) { diag ->
                    val isBookMatching = diag.kjvVerses == diag.teluguVerses && diag.kjvVerses > 0
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(diag.bookName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("Telugu: ${diag.teluguVerses} | KJV: ${diag.kjvVerses} | Matching: ${minOf(diag.teluguVerses, diag.kjvVerses)}")
                            if (!isBookMatching) {
                                Text(
                                    "Missing Telugu: ${maxOf(0, diag.kjvVerses - diag.teluguVerses)}",
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

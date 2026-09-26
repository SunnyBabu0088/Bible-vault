package com.biblevault.app.feature.trace

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TraceVerseScreen(
    verseId: String = "GEN_1_1",
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Trace This Verse") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            val lineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerX = size.width / 2
                drawLine(
                    color = lineColor,
                    start = Offset(centerX, 100f),
                    end = Offset(centerX - 200f, 400f),
                    strokeWidth = 4f
                )
                drawLine(
                    color = lineColor,
                    start = Offset(centerX, 100f),
                    end = Offset(centerX + 200f, 400f),
                    strokeWidth = 4f
                )
            }

            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(32.dp))
                
                GraphNode(
                    title = "Genesis 1:1",
                    subtitle = "Current Verse",
                    color = MaterialTheme.colorScheme.primaryContainer,
                    onClick = { }
                )
                
                Spacer(modifier = Modifier.height(100.dp))
                
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    GraphNode(
                        title = "Creation",
                        subtitle = "Theme",
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        onClick = { }
                    )
                    
                    GraphNode(
                        title = "God",
                        subtitle = "Person",
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        onClick = { }
                    )
                }
            }
        }
    }
}

@Composable
fun GraphNode(
    title: String,
    subtitle: String,
    color: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = color,
        modifier = Modifier
            .clickable { onClick() }
            .padding(8.dp)
            .widthIn(min = 120.dp),
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
        }
    }
}

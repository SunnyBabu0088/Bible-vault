package com.biblevault.app.feature.bible.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.biblevault.app.domain.model.Verse

@Composable
fun VerseText(
    verse: Verse,
    fontSize: Float,
    isSpeaking: Boolean = false,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {}
) {
    val isEnglish = verse.translationId == "KJV" || verse.translationId.contains("KJV", ignoreCase = true)
    
    Text(
        text = buildAnnotatedString {
            // Verse number: small, elegant, slightly emphasized, visually distinct
            withStyle(
                style = SpanStyle(
                    color = if (isSpeaking) Color(0xFFFFB300) else MaterialTheme.colorScheme.secondary,
                    fontWeight = if (isSpeaking) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = (fontSize * 0.72f).sp,
                    letterSpacing = 0.5.sp
                )
            ) {
                append("${verse.verseNumber}  ")
            }
            // Scripture text
            withStyle(
                style = SpanStyle(
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = fontSize.sp,
                    fontFamily = if (isEnglish) FontFamily.Serif else FontFamily.Default,
                    fontWeight = FontWeight.Normal
                )
            ) {
                append(verse.text)
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        lineHeight = (fontSize * 1.6f).sp
    )
}

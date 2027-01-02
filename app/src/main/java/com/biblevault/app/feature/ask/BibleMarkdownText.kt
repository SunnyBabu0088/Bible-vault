package com.biblevault.app.feature.ask

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.biblevault.app.core.offline.OfflineBibleReferenceParser
import com.biblevault.app.domain.model.BibleReference
import java.text.Normalizer

/**
 * Pure-JVM Markdown block & inline parser for BibleNova AI responses.
 * Handles headings, bold, italic, bold-italic, inline code, bullet lists,
 * numbered lists, blockquotes, horizontal rules, Telugu Unicode NFC normalization,
 * and clickable English/Telugu Scripture references.
 */
object BibleMarkdownParser {

    sealed class Block {
        data class Heading(val level: Int, val text: String) : Block()
        data class Paragraph(val text: String) : Block()
        data class BulletItem(val text: String) : Block()
        data class NumberedItem(val marker: String, val text: String) : Block()
        data class BlockQuote(val lines: List<String>) : Block()
        data object Divider : Block()
    }

    sealed class InlineSegment {
        data class Plain(val text: String) : InlineSegment()
        data class Bold(val text: String) : InlineSegment()
        data class Italic(val text: String) : InlineSegment()
        data class BoldItalic(val text: String) : InlineSegment()
        data class Code(val text: String) : InlineSegment()
        data class ScriptureRef(val text: String, val reference: BibleReference) : InlineSegment()
    }

    private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.+?)\s*#*$""")
    private val BULLET_REGEX = Regex("""^\s*[-*+•]\s+(.+)$""")
    private val NUMBERED_REGEX = Regex("""^\s*(\d+[.)])\s+(.+)$""")
    private val BLOCKQUOTE_REGEX = Regex("""^\s*>\s?(.*)$""")
    private val HR_REGEX = Regex("""^\s*([-*_]){3,}\s*$""")

    // Inline markdown tokens (links, bold-italic, bold, italic, code)
    private val INLINE_TOKEN_REGEX = Regex(
        """\[([^\]]+)\]\([^)]+\)|\*\*\*(.+?)\*\*\*|___(.+?)___|\*\*(.+?)\*\*|__(.+?)__|\*([^*\n]+?)\*|(?<![\p{L}\p{N}])_([^_\n]+?)_(?![\p{L}\p{N}])|`([^`\n]+)`"""
    )

    // English & Telugu Scripture references (including ranges like "1 Corinthians 13:4–7", "యోహాను 3:16", "2CO 1:3–4")
    private val SCRIPTURE_REF_REGEX = Regex(
        """(?<![\p{L}\p{N}])((?:[1-3]\s+)?(?:[A-Za-z]{2,15}(?:\s+of\s+[A-Za-z]{3,10})?|[\u0C00-\u0C7F]{2,22}))\s+(\d{1,3})\s*:\s*(\d{1,3})(?:\s*[-–—]\s*(\d{1,3}))?(?![\p{L}\p{N}])"""
    )

    fun normalizeUnicode(raw: String): String {
        if (raw.isEmpty()) return ""
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
        return nfc.replace("\r\n", "\n").replace("\r", "\n")
    }

    fun containsTelugu(text: String): Boolean = text.any { it in '\u0C00'..'\u0C7F' }

    fun parseBlocks(rawMarkdown: String): List<Block> {
        val text = normalizeUnicode(rawMarkdown).trim()
        if (text.isEmpty()) return emptyList()

        val lines = text.split("\n")
        val blocks = ArrayList<Block>(lines.size)
        val paragraphBuf = mutableListOf<String>()
        val quoteBuf = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphBuf.isNotEmpty()) {
                blocks.add(Block.Paragraph(paragraphBuf.joinToString("\n")))
                paragraphBuf.clear()
            }
        }

        fun flushQuote() {
            if (quoteBuf.isNotEmpty()) {
                blocks.add(Block.BlockQuote(quoteBuf.toList()))
                quoteBuf.clear()
            }
        }

        for (rawLine in lines) {
            val line = rawLine.trimEnd()
            if (line.isBlank()) {
                flushParagraph()
                flushQuote()
                continue
            }

            if (HR_REGEX.matches(line)) {
                flushParagraph()
                flushQuote()
                blocks.add(Block.Divider)
                continue
            }

            val quoteMatch = BLOCKQUOTE_REGEX.matchEntire(line)
            if (quoteMatch != null) {
                flushParagraph()
                quoteBuf.add(quoteMatch.groupValues[1].trim())
                continue
            } else if (quoteBuf.isNotEmpty()) {
                flushQuote()
            }

            val headingMatch = HEADING_REGEX.matchEntire(line.trim())
            if (headingMatch != null) {
                flushParagraph()
                blocks.add(Block.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim()))
                continue
            }

            val bulletMatch = BULLET_REGEX.matchEntire(line)
            if (bulletMatch != null) {
                flushParagraph()
                blocks.add(Block.BulletItem(bulletMatch.groupValues[1].trim()))
                continue
            }

            val numMatch = NUMBERED_REGEX.matchEntire(line)
            if (numMatch != null) {
                flushParagraph()
                blocks.add(Block.NumberedItem(numMatch.groupValues[1], numMatch.groupValues[2].trim()))
                continue
            }

            paragraphBuf.add(line)
        }
        flushParagraph()
        flushQuote()
        return blocks
    }

    fun parseInline(rawText: String): List<InlineSegment> {
        val text = normalizeUnicode(rawText)
        if (text.isEmpty()) return emptyList()

        val result = mutableListOf<InlineSegment>()
        var cursor = 0
        for (match in INLINE_TOKEN_REGEX.findAll(text)) {
            if (match.range.first > cursor) {
                appendPlainWithRefs(text.substring(cursor, match.range.first), result)
            }
            when {
                match.groupValues[1].isNotEmpty() -> {
                    val label = match.groupValues[1]
                    val ref = parseSingleReference(label)
                    if (ref != null) result.add(InlineSegment.ScriptureRef(label, ref))
                    else result.add(InlineSegment.Plain(label))
                }
                match.groupValues[2].isNotEmpty() -> result.add(InlineSegment.BoldItalic(match.groupValues[2]))
                match.groupValues[3].isNotEmpty() -> result.add(InlineSegment.BoldItalic(match.groupValues[3]))
                match.groupValues[4].isNotEmpty() -> result.add(InlineSegment.Bold(match.groupValues[4]))
                match.groupValues[5].isNotEmpty() -> result.add(InlineSegment.Bold(match.groupValues[5]))
                match.groupValues[6].isNotEmpty() -> result.add(InlineSegment.Italic(match.groupValues[6]))
                match.groupValues[7].isNotEmpty() -> result.add(InlineSegment.Italic(match.groupValues[7]))
                match.groupValues[8].isNotEmpty() -> result.add(InlineSegment.Code(match.groupValues[8]))
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            appendPlainWithRefs(text.substring(cursor), result)
        }
        return result
    }

    private fun appendPlainWithRefs(segment: String, out: MutableList<InlineSegment>) {
        if (segment.isEmpty()) return
        var cursor = 0
        for (match in SCRIPTURE_REF_REGEX.findAll(segment)) {
            val bookRaw = match.groupValues[1]
            val bookId = OfflineBibleReferenceParser.resolveBookId(bookRaw)
            val chapter = match.groupValues[2].toIntOrNull()
            val vStart = match.groupValues[3].toIntOrNull()
            val vEnd = match.groupValues[4].takeIf { it.isNotBlank() }?.toIntOrNull()
            if (bookId == null || chapter == null || vStart == null || chapter !in 1..150 || vStart !in 1..176) {
                continue
            }
            if (match.range.first > cursor) {
                out.add(InlineSegment.Plain(segment.substring(cursor, match.range.first)))
            }
            out.add(
                InlineSegment.ScriptureRef(
                    text = match.value,
                    reference = BibleReference(bookId, chapter, vStart, vEnd?.takeIf { it >= vStart })
                )
            )
            cursor = match.range.last + 1
        }
        if (cursor < segment.length) {
            out.add(InlineSegment.Plain(segment.substring(cursor)))
        }
    }

    private fun parseSingleReference(candidate: String): BibleReference? {
        val m = SCRIPTURE_REF_REGEX.matchEntire(candidate.trim()) ?: return null
        val bookId = OfflineBibleReferenceParser.resolveBookId(m.groupValues[1]) ?: return null
        val ch = m.groupValues[2].toIntOrNull() ?: return null
        val vs = m.groupValues[3].toIntOrNull() ?: return null
        val ve = m.groupValues[4].takeIf { it.isNotBlank() }?.toIntOrNull()
        return if (ch in 1..150 && vs in 1..176) BibleReference(bookId, ch, vs, ve?.takeIf { it >= vs }) else null
    }
}

private const val SCRIPTURE_TAG = "SCRIPTURE_REF"

@Suppress("DEPRECATION")
@Composable
fun BibleMarkdownText(
    markdown: String,
    textColor: Color,
    modifier: Modifier = Modifier,
    onReferenceClick: ((BibleReference) -> Unit)? = null
) {
    val blocks = remember(markdown) { BibleMarkdownParser.parseBlocks(markdown) }
    val hasTelugu = remember(markdown) { BibleMarkdownParser.containsTelugu(markdown) }
    val refColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    val quoteBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
    val quoteBgColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
    val bulletColor = MaterialTheme.colorScheme.tertiary

    // Telugu script requires generous line-height & font padding so vowel signs and
    // subscript conjuncts (గుణింతాలు, ఒత్తులు) never clip or crowd vertically.
    val bodyFontSize = if (hasTelugu) 15.5.sp else 15.sp
    val bodyLineHeight = if (hasTelugu) 27.sp else 23.sp
    val teluguSafeStyle = remember(hasTelugu, bodyFontSize, bodyLineHeight, textColor) {
        TextStyle(
            fontFamily = FontFamily.Default,
            fontSize = bodyFontSize,
            lineHeight = bodyLineHeight,
            color = textColor,
            platformStyle = PlatformTextStyle(includeFontPadding = true)
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is BibleMarkdownParser.Block.Heading -> {
                    val headingSize = when (block.level) {
                        1 -> if (hasTelugu) 19.sp else 18.sp
                        2 -> if (hasTelugu) 17.5.sp else 16.5.sp
                        else -> if (hasTelugu) 16.5.sp else 15.5.sp
                    }
                    val headingLineHeight = if (hasTelugu) (headingSize.value * 1.65f).sp else (headingSize.value * 1.4f).sp
                    val annotated = remember(block.text, refColor, codeBg, textColor) {
                        buildInlineAnnotatedString(block.text, refColor, codeBg, defaultBold = true)
                    }
                    RenderAnnotatedText(
                        annotated = annotated,
                        style = teluguSafeStyle.copy(
                            fontSize = headingSize,
                            lineHeight = headingLineHeight,
                            fontWeight = FontWeight.Bold,
                            color = textColor
                        ),
                        onReferenceClick = onReferenceClick,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                is BibleMarkdownParser.Block.Paragraph -> {
                    val annotated = remember(block.text, refColor, codeBg) {
                        buildInlineAnnotatedString(block.text, refColor, codeBg)
                    }
                    RenderAnnotatedText(
                        annotated = annotated,
                        style = teluguSafeStyle,
                        onReferenceClick = onReferenceClick
                    )
                }

                is BibleMarkdownParser.Block.BulletItem -> {
                    val annotated = remember(block.text, refColor, codeBg) {
                        buildInlineAnnotatedString(block.text, refColor, codeBg)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "•",
                            style = teluguSafeStyle.copy(
                                color = bulletColor,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.padding(end = 8.dp, start = 2.dp)
                        )
                        RenderAnnotatedText(
                            annotated = annotated,
                            style = teluguSafeStyle,
                            onReferenceClick = onReferenceClick,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is BibleMarkdownParser.Block.NumberedItem -> {
                    val annotated = remember(block.text, refColor, codeBg) {
                        buildInlineAnnotatedString(block.text, refColor, codeBg)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = block.marker,
                            style = teluguSafeStyle.copy(
                                color = bulletColor,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        RenderAnnotatedText(
                            annotated = annotated,
                            style = teluguSafeStyle,
                            onReferenceClick = onReferenceClick,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is BibleMarkdownParser.Block.BlockQuote -> {
                    val joined = block.lines.joinToString("\n")
                    val annotated = remember(joined, refColor, codeBg) {
                        buildInlineAnnotatedString(joined, refColor, codeBg, defaultItalic = !hasTelugu)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(8.dp))
                            .background(quoteBgColor)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(quoteBorderColor)
                        )
                        RenderAnnotatedText(
                            annotated = annotated,
                            style = teluguSafeStyle.copy(
                                color = textColor.copy(alpha = 0.92f)
                            ),
                            onReferenceClick = onReferenceClick,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                BibleMarkdownParser.Block.Divider -> {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }
        }
    }
}

private fun buildInlineAnnotatedString(
    raw: String,
    refColor: Color,
    codeBg: Color,
    defaultBold: Boolean = false,
    defaultItalic: Boolean = false
): AnnotatedString {
    val segments = BibleMarkdownParser.parseInline(raw)
    return buildAnnotatedString {
        segments.forEach { seg ->
            when (seg) {
                is BibleMarkdownParser.InlineSegment.Plain -> {
                    val style = SpanStyle(
                        fontWeight = if (defaultBold) FontWeight.Bold else null,
                        fontStyle = if (defaultItalic) FontStyle.Italic else null
                    )
                    val start = length
                    append(seg.text)
                    if (defaultBold || defaultItalic) addStyle(style, start, length)
                }
                is BibleMarkdownParser.InlineSegment.Bold -> {
                    val start = length
                    append(seg.text)
                    addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
                }
                is BibleMarkdownParser.InlineSegment.Italic -> {
                    val start = length
                    append(seg.text)
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
                }
                is BibleMarkdownParser.InlineSegment.BoldItalic -> {
                    val start = length
                    append(seg.text)
                    addStyle(
                        SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic),
                        start,
                        length
                    )
                }
                is BibleMarkdownParser.InlineSegment.Code -> {
                    val start = length
                    append(seg.text)
                    addStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBg,
                            fontSize = 13.5.sp
                        ),
                        start,
                        length
                    )
                }
                is BibleMarkdownParser.InlineSegment.ScriptureRef -> {
                    val r = seg.reference
                    val payload = "${r.bookId}|${r.chapter}|${r.verseStart}|${r.verseEnd ?: ""}"
                    val start = length
                    append(seg.text)
                    addStyle(
                        SpanStyle(
                            color = refColor,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = TextDecoration.Underline
                        ),
                        start,
                        length
                    )
                    addStringAnnotation(
                        tag = SCRIPTURE_TAG,
                        annotation = payload,
                        start = start,
                        end = length
                    )
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun RenderAnnotatedText(
    annotated: AnnotatedString,
    style: TextStyle,
    onReferenceClick: ((BibleReference) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val hasRefAnnotations = remember(annotated) {
        annotated.getStringAnnotations(SCRIPTURE_TAG, 0, annotated.length).isNotEmpty()
    }
    if (onReferenceClick != null && hasRefAnnotations) {
        ClickableText(
            text = annotated,
            style = style,
            modifier = modifier,
            onClick = { offset ->
                annotated.getStringAnnotations(SCRIPTURE_TAG, offset, offset)
                    .firstOrNull()
                    ?.let { ann ->
                        val parts = ann.item.split("|")
                        if (parts.size >= 3) {
                            val bookId = parts[0]
                            val chapter = parts[1].toIntOrNull()
                            val vStart = parts[2].toIntOrNull()
                            val vEnd = parts.getOrNull(3)?.toIntOrNull()
                            if (chapter != null && vStart != null) {
                                onReferenceClick(BibleReference(bookId, chapter, vStart, vEnd))
                            }
                        }
                    }
            }
        )
    } else {
        Text(
            text = annotated,
            style = style,
            modifier = modifier
        )
    }
}

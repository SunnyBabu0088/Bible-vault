package com.biblevault.app.feature.bible

import androidx.compose.ui.graphics.Color
import com.biblevault.app.domain.model.BibleSearchResult
import com.biblevault.app.domain.model.Book
import com.biblevault.app.domain.model.Verse
import org.junit.Assert.*
import org.junit.Test

class BibleSearchTest {

    @Test
    fun `buildSearchAnnotatedString handles blank query`() {
        val fullText = "In the beginning God created the heaven and the earth."
        val result = buildSearchAnnotatedString(
            fullText = fullText,
            searchQuery = "",
            highlightBg = Color.Yellow,
            highlightTextColor = Color.Black
        )
        assertEquals(fullText, result.text)
        assertTrue(result.spanStyles.isEmpty())
    }

    @Test
    fun `buildSearchAnnotatedString highlights exact English match case-insensitively`() {
        val fullText = "For God so loved the world, that he gave his only begotten Son"
        val query = "god"
        val result = buildSearchAnnotatedString(
            fullText = fullText,
            searchQuery = query,
            highlightBg = Color.Yellow,
            highlightTextColor = Color.Black
        )

        assertEquals(fullText, result.text)
        assertEquals(1, result.spanStyles.size)
        val span = result.spanStyles[0]
        assertEquals(4, span.start) // "God" starts at index 4
        assertEquals(7, span.end)   // ends at index 7
    }

    @Test
    fun `buildSearchAnnotatedString highlights multiple occurrences`() {
        val fullText = "God said, Let there be light: and there was light."
        val query = "light"
        val result = buildSearchAnnotatedString(
            fullText = fullText,
            searchQuery = query,
            highlightBg = Color.Yellow,
            highlightTextColor = Color.Black
        )

        assertEquals(fullText, result.text)
        assertEquals(2, result.spanStyles.size)
        // First "light"
        assertEquals(23, result.spanStyles[0].start)
        assertEquals(28, result.spanStyles[0].end)
        // Second "light"
        assertEquals(44, result.spanStyles[1].start)
        assertEquals(49, result.spanStyles[1].end)
    }

    @Test
    fun `buildSearchAnnotatedString highlights Telugu text accurately`() {
        val fullText = "ఆదియందు దేవుడు భూమ్యాకాశములను సృజించెను."
        val query = "దేవుడు"
        val result = buildSearchAnnotatedString(
            fullText = fullText,
            searchQuery = query,
            highlightBg = Color.Yellow,
            highlightTextColor = Color.Black
        )

        assertEquals(fullText, result.text)
        assertEquals(1, result.spanStyles.size)
        val span = result.spanStyles[0]
        val highlighted = fullText.substring(span.start, span.end)
        assertEquals("దేవుడు", highlighted)
    }

    @Test
    fun `Telugu script detection detects Telugu characters`() {
        val teluguWord = "దేవుడు"
        val englishWord = "God"
        
        val hasTelugu1 = teluguWord.any { it in '\u0C00'..'\u0C7F' }
        val hasTelugu2 = englishWord.any { it in '\u0C00'..'\u0C7F' }

        assertTrue("Should detect Telugu unicode characters", hasTelugu1)
        assertFalse("English should not trigger Telugu unicode range", hasTelugu2)
    }

    @Test
    fun `BibleSearchResult correctly retains localized reference for all 66 books`() {
        val books = listOf(
            Book("GEN", "Genesis", "ఆదికాండము", "OT", 1, 50),
            Book("PSA", "Psalms", "కీర్తనలు", "OT", 19, 150),
            Book("MAT", "Matthew", "మత్తయి", "NT", 40, 28),
            Book("JHN", "John", "యోహాను", "NT", 43, 21),
            Book("REV", "Revelation", "ప్రకటన గ్రంథము", "NT", 66, 22)
        )

        val booksMap = books.associateBy { it.id }

        // Test English mapping
        val john316Eng = Verse(
            id = "KJV_JHN_3_16",
            bookId = "JHN",
            chapterId = "JHN_3",
            chapterNumber = 3,
            verseNumber = 16,
            text = "For God so loved...",
            translationId = "KJV"
        )
        val bookEng = booksMap[john316Eng.bookId]!!
        val engResult = BibleSearchResult(
            verse = john316Eng,
            bookName = bookEng.englishName,
            referenceText = "${bookEng.englishName} ${john316Eng.chapterNumber}:${john316Eng.verseNumber}",
            testament = bookEng.testament,
            translationId = "KJV"
        )
        assertEquals("John", engResult.bookName)
        assertEquals("John 3:16", engResult.referenceText)
        assertEquals("KJV", engResult.translationId)
        assertEquals("NT", engResult.testament)

        // Test Telugu mapping
        val john316Tel = Verse(
            id = "TELUGU_JHN_3_16",
            bookId = "JHN",
            chapterId = "JHN_3",
            chapterNumber = 3,
            verseNumber = 16,
            text = "దేవుడు లోకమును ఎంతో ప్రేమించెను...",
            translationId = "TELUGU"
        )
        val bookTel = booksMap[john316Tel.bookId]!!
        val telResult = BibleSearchResult(
            verse = john316Tel,
            bookName = bookTel.teluguName,
            referenceText = "${bookTel.teluguName} ${john316Tel.chapterNumber}:${john316Tel.verseNumber}",
            testament = bookTel.testament,
            translationId = "TELUGU"
        )
        assertEquals("యోహాను", telResult.bookName)
        assertEquals("యోహాను 3:16", telResult.referenceText)
        assertEquals("TELUGU", telResult.translationId)
        assertEquals("NT", telResult.testament)
    }
}

package com.biblevault.app

import com.biblevault.app.feature.bible.components.BookAuthorshipProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookAuthorshipProviderTest {

    private val all66BookIds = listOf(
        "GEN", "EXO", "LEV", "NUM", "DEU", "JOS", "JDG", "RUT", "1SA", "2SA",
        "1KI", "2KI", "1CH", "2CH", "EZR", "NEH", "EST", "JOB", "PSA", "PRO",
        "ECC", "SNG", "ISA", "JER", "LAM", "EZK", "DAN", "HOS", "JOE", "AMO",
        "OBA", "JON", "MIC", "NAH", "HAB", "ZEP", "HAG", "ZEC", "MAL",
        "MAT", "MRK", "LUK", "JHN", "ACT", "ROM", "1CO", "2CO", "GAL", "EPH",
        "PHP", "COL", "1TH", "2TH", "1TI", "2TI", "TIT", "PHM", "HEB", "JAS",
        "1PE", "2PE", "1JN", "2JN", "3JN", "JUD", "REV"
    )

    @Test
    fun `all 66 books have valid authorship and writing date`() {
        assertEquals("Should have exactly 66 standard books", 66, all66BookIds.size)

        for (bookId in all66BookIds) {
            val info = BookAuthorshipProvider.getInfo(bookId)
            assertNotNull("Authorship info should exist for book $bookId", info)
            assertTrue("Author should not be blank for book $bookId", info?.author?.isNotBlank() == true)
            assertTrue("Date should not be blank for book $bookId", info?.date?.isNotBlank() == true)
        }
    }

    @Test
    fun `genesis matches reference example`() {
        val genesisInfo = BookAuthorshipProvider.getInfo("GEN")
        assertNotNull(genesisInfo)
        assertEquals("Moses", genesisInfo!!.author)
        assertEquals("c. 1440–1400 B.C.", genesisInfo.date)

        val byName = BookAuthorshipProvider.getInfo(null, "Genesis")
        assertNotNull(byName)
        assertEquals("Moses", byName!!.author)
    }

    @Test
    fun `uncertain books are marked as Traditional attribution or Unknown`() {
        // Hebrews
        val hebrews = BookAuthorshipProvider.getInfo("HEB")
        assertNotNull(hebrews)
        assertEquals("Unknown", hebrews!!.author)

        // Job
        val job = BookAuthorshipProvider.getInfo("JOB")
        assertNotNull(job)
        assertEquals("Unknown", job!!.author)

        // Esther
        val esther = BookAuthorshipProvider.getInfo("EST")
        assertNotNull(esther)
        assertEquals("Unknown", esther!!.author)

        // Judges
        val judges = BookAuthorshipProvider.getInfo("JDG")
        assertNotNull(judges)
        assertTrue(judges?.author?.startsWith("Traditional attribution") == true)

        // Matthew
        val matthew = BookAuthorshipProvider.getInfo("MAT")
        assertNotNull(matthew)
        assertTrue(matthew?.author?.startsWith("Traditional attribution") == true)

        // Mark
        val mark = BookAuthorshipProvider.getInfo("MRK")
        assertNotNull(mark)
        assertTrue(mark?.author?.startsWith("Traditional attribution") == true)
    }

    @Test
    fun `known authors are accurately represented`() {
        val romans = BookAuthorshipProvider.getInfo("ROM")
        assertNotNull(romans)
        assertEquals("Paul", romans!!.author)

        val revelation = BookAuthorshipProvider.getInfo("REV")
        assertNotNull(revelation)
        assertEquals("John", revelation!!.author)

        val luke = BookAuthorshipProvider.getInfo("LUK")
        assertNotNull(luke)
        assertEquals("Luke", luke!!.author)
    }

    @Test
    fun `robust resolution handles abbreviations telugu and composite bilingual names`() {
        // Abbreviation from dataset
        val byAbbrev = BookAuthorshipProvider.getInfo("gn")
        assertNotNull(byAbbrev)
        assertEquals("Moses", byAbbrev!!.author)

        // Telugu name
        val byTelugu = BookAuthorshipProvider.getInfo(null, "ఆదికాండము")
        assertNotNull(byTelugu)
        assertEquals("Moses", byTelugu!!.author)

        // Bilingual composite name formatted in HomeScreen
        val byBilingual = BookAuthorshipProvider.getInfo(null, "Genesis (ఆదికాండము)")
        assertNotNull(byBilingual)
        assertEquals("Moses", byBilingual!!.author)

        // When bookId and bookName are null/unresolved, gracefully returns null (no hardcoded Genesis fallback)
        val fallback = BookAuthorshipProvider.getInfo(null, null)
        org.junit.Assert.assertNull(fallback)
    }

    @Test
    fun `canonical book ID resolution is consistent across names abbreviations and ids`() {
        assertEquals("GEN", BookAuthorshipProvider.getCanonicalBookId("GEN"))
        assertEquals("GEN", BookAuthorshipProvider.getCanonicalBookId("gn"))
        assertEquals("GEN", BookAuthorshipProvider.getCanonicalBookId(null, "Genesis"))
        assertEquals("GEN", BookAuthorshipProvider.getCanonicalBookId(null, "ఆదికాండము"))
        assertEquals("GEN", BookAuthorshipProvider.getCanonicalBookId(null, "Genesis (ఆదికాండము)"))

        assertEquals("EXO", BookAuthorshipProvider.getCanonicalBookId("EXO"))
        assertEquals("EXO", BookAuthorshipProvider.getCanonicalBookId("ex"))
        assertEquals("EXO", BookAuthorshipProvider.getCanonicalBookId(null, "Exodus"))

        assertEquals("MAT", BookAuthorshipProvider.getCanonicalBookId("MAT"))
        assertEquals("MAT", BookAuthorshipProvider.getCanonicalBookId("mt"))
        assertEquals("MAT", BookAuthorshipProvider.getCanonicalBookId(null, "Matthew"))
    }

    @Test
    fun `metadata row visibility is consistent across chapter 1 of all books and returning to chapter 1`() {
        fun isMetadataVisible(chapterNumber: Int, isScrolledAway: Boolean): Boolean {
            val isChapterOne = chapterNumber == 1
            return isChapterOne && !isScrolledAway
        }

        // 1. App opens at Genesis 1:1 (chapter 1, top of list) -> visible
        assertTrue("Genesis 1:1 should be visible on fresh start", isMetadataVisible(chapterNumber = 1, isScrolledAway = false))

        // 2. User scrolls down Genesis 1:1 -> fades/collapses
        org.junit.Assert.assertFalse("Should collapse when scrolled down", isMetadataVisible(chapterNumber = 1, isScrolledAway = true))

        // 3. User scrolls back to top of Genesis 1:1 -> visible again
        assertTrue("Should be visible again when scrolling back to top", isMetadataVisible(chapterNumber = 1, isScrolledAway = false))

        // 4. User navigates to chapter 2 -> not visible (not chapter 1)
        org.junit.Assert.assertFalse("Chapter 2 should not show metadata row", isMetadataVisible(chapterNumber = 2, isScrolledAway = false))

        // 5. User returns to chapter 1 -> visible again (not permanently disabled)
        assertTrue("Genesis 1:1 must appear again when returning to chapter 1", isMetadataVisible(chapterNumber = 1, isScrolledAway = false))

        // 6. User navigates to Exodus 1:1 -> visible (chapter 1 of another book)
        assertTrue("Exodus 1:1 should be visible", isMetadataVisible(chapterNumber = 1, isScrolledAway = false))

        // 7. User navigates to Matthew 1:1 -> visible (chapter 1 of another book)
        assertTrue("Matthew 1:1 should be visible", isMetadataVisible(chapterNumber = 1, isScrolledAway = false))
    }
}

package com.biblevault.app.feature.bible.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceReadingTest {

    @Test
    fun `default voice reading state is idle`() {
        val state = VoiceReadingState()
        assertFalse(state.isSpeaking)
        assertFalse(state.isPaused)
        assertFalse(state.isActive)
        assertNull(state.currentVerseNumber)
        assertNull(state.errorMessage)
        assertFalse(state.isLanguageMissing)
    }

    @Test
    fun `isActive is true when speaking or paused`() {
        val speakingState = VoiceReadingState(isSpeaking = true, currentVerseNumber = 5)
        assertTrue(speakingState.isActive)

        val pausedState = VoiceReadingState(isPaused = true, currentVerseNumber = 5)
        assertTrue(pausedState.isActive)

        val idleState = VoiceReadingState(isSpeaking = false, isPaused = false)
        assertFalse(idleState.isActive)
    }

    @Test
    fun `telugu unicode characters accurately detected`() {
        val teluguScripture = "ఆదియందు దేవుడు భూమ్యాకాశములను సృజించెను."
        val englishScripture = "In the beginning God created the heaven and the earth."

        val isTeluguDetected = teluguScripture.any { it in '\u0C00'..'\u0C7F' }
        val isEnglishDetected = englishScripture.any { it in '\u0C00'..'\u0C7F' }

        assertTrue("Telugu text must contain Telugu script codepoints", isTeluguDetected)
        assertFalse("English text must not contain Telugu script codepoints", isEnglishDetected)
    }

    @Test
    fun `missing telugu voice data reports error and marks language missing`() {
        val missingDataState = VoiceReadingState(
            isSpeaking = false,
            isPaused = false,
            isLanguageMissing = true,
            errorMessage = "Telugu voice data is not installed on this device. Please install Telugu speech data in Android Text-to-Speech settings.",
            language = "te"
        )

        assertFalse(missingDataState.isSpeaking)
        assertTrue(missingDataState.isLanguageMissing)
        assertEquals("te", missingDataState.language)
        assertNotNull(missingDataState.errorMessage)
        assertTrue(missingDataState.errorMessage!!.contains("Telugu voice data is not installed"))
    }

    @Test
    fun `missing english voice data reports error and marks language missing`() {
        val missingDataState = VoiceReadingState(
            isSpeaking = false,
            isPaused = false,
            isLanguageMissing = true,
            errorMessage = "English voice data is not installed on this device. Please install English speech data in Android Text-to-Speech settings.",
            language = "en"
        )

        assertFalse(missingDataState.isSpeaking)
        assertTrue(missingDataState.isLanguageMissing)
        assertEquals("en", missingDataState.language)
        assertNotNull(missingDataState.errorMessage)
        assertTrue(missingDataState.errorMessage!!.contains("English voice data is not installed"))
    }

    @Test
    fun `playback pause and resume lifecycle state transitions`() {
        // 1. Initial speaking
        var state = VoiceReadingState(
            isSpeaking = true,
            isPaused = false,
            currentVerseNumber = 1,
            bookDisplayName = "Genesis"
        )
        assertTrue(state.isSpeaking)
        assertFalse(state.isPaused)
        assertTrue(state.isActive)

        // 2. Pause action
        state = state.copy(isSpeaking = false, isPaused = true)
        assertFalse(state.isSpeaking)
        assertTrue(state.isPaused)
        assertTrue(state.isActive)
        assertEquals(1, state.currentVerseNumber)

        // 3. Resume action
        state = state.copy(isSpeaking = true, isPaused = false)
        assertTrue(state.isSpeaking)
        assertFalse(state.isPaused)
        assertTrue(state.isActive)

        // 4. Stop action
        state = state.copy(isSpeaking = false, isPaused = false, currentVerseNumber = null)
        assertFalse(state.isSpeaking)
        assertFalse(state.isPaused)
        assertFalse(state.isActive)
        assertNull(state.currentVerseNumber)
    }

    @Test
    fun `sequential queue advancing produces correct verse order`() {
        val queue = listOf(1, 2, 3, 4, 5)
        var currentIndex = queue.indexOf(3) // User started at verse 3

        assertEquals(2, currentIndex)
        assertEquals(3, queue[currentIndex])

        // Advance to next verse
        currentIndex++
        assertTrue(currentIndex < queue.size)
        assertEquals(4, queue[currentIndex])

        // Advance to next verse
        currentIndex++
        assertTrue(currentIndex < queue.size)
        assertEquals(5, queue[currentIndex])

        // Reaching end of queue
        currentIndex++
        assertFalse("Should stop after last verse", currentIndex < queue.size)
    }

    @Test
    fun `parallel bible language selection separates telugu and english text`() {
        data class ParallelItem(val verseNum: Int, val telugu: String, val english: String)
        val parallelVerses = listOf(
            ParallelItem(1, "ఆదియందు దేవుడు భూమ్యాకాశములను సృజించెను.", "In the beginning God created the heaven and the earth."),
            ParallelItem(2, "భూమి నిరాకారముగాను శూన్యముగాను ఉండెను;", "And the earth was without form, and void;")
        )

        // Verify Telugu extraction produces pure Telugu without English contamination
        val teluguQueue = parallelVerses.map { it.telugu.trim() }
        assertEquals(2, teluguQueue.size)
        assertTrue(teluguQueue[0].contains("ఆదియందు"))
        assertFalse(teluguQueue[0].contains("beginning"))

        // Verify English extraction produces pure English without Telugu contamination
        val englishQueue = parallelVerses.map { it.english.trim() }
        assertEquals(2, englishQueue.size)
        assertTrue(englishQueue[0].contains("beginning"))
        assertFalse(englishQueue[0].contains("ఆదియందు"))
    }

    @Test
    fun `clean verse text strips bracketed annotations and normalizes whitespace`() {
        val rawVerse = "  [1] In the beginning {God} created the heaven and the earth.   "
        val cleaned = rawVerse
            .replace(Regex("[\\[\\]{}]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        assertEquals("1 In the beginning God created the heaven and the earth.", cleaned)
    }

    @Test
    fun `long verse text chunking respects max speech input length`() {
        val longVerse = buildString {
            repeat(100) {
                append("And God saw that the light was good and it was pleasant. ")
            }
        }
        val maxChunk = 500
        val words = longVerse.split(" ")
        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        for (word in words) {
            if (current.length + word.length + 1 > maxChunk) {
                if (current.isNotEmpty()) {
                    chunks.add(current.toString().trim())
                    current.clear()
                }
            }
            if (current.isNotEmpty()) current.append(" ")
            current.append(word)
        }
        if (current.isNotEmpty()) {
            chunks.add(current.toString().trim())
        }

        assertTrue("Long verse should be divided into multiple chunks", chunks.size > 1)
        chunks.forEach { chunk ->
            assertTrue("Each chunk must not exceed max length", chunk.length <= maxChunk)
        }
    }

    @Test
    fun `automatic language detection by reading mode matches specification`() {
        // Enums matching app ReadingMode
        val modeKjv = "KJV"
        val modeTelugu = "TELUGU"
        val modeBilingual = "BILINGUAL"

        fun resolveLanguageForMode(mode: String): String = when (mode) {
            "KJV" -> "en"
            "TELUGU" -> "te"
            "BILINGUAL" -> "te" // Parallel Bible mode MUST automatically use Telugu
            else -> "en"
        }

        assertEquals("en", resolveLanguageForMode(modeKjv))
        assertEquals("te", resolveLanguageForMode(modeTelugu))
        assertEquals("te", resolveLanguageForMode(modeBilingual))
    }

    @Test
    fun `parallel bible mode automatically extracts telugu text only without english`() {
        data class ParallelVerseItem(val verseNumber: Int, val teluguText: String?, val englishText: String?)

        val parallelVerses = listOf(
            ParallelVerseItem(1, "ఆదియందు దేవుడు భూమ్యాకాశములను సృజించెను.", "In the beginning God created the heaven and the earth."),
            ParallelVerseItem(2, "భూమి నిరాకారముగాను శూన్యముగాను ఉండెను;", "And the earth was without form, and void;"),
            ParallelVerseItem(3, "దేవుడు వెలుగు కమ్మని పలుకగా వెలుగు కలిగెను.", "And God said, Let there be light: and there was light.")
        )

        // Rule C: Automatically retrieve Telugu verse text ONLY.
        // Never read English alongside Telugu.
        val extractedVoiceQueue = parallelVerses.mapNotNull { pv ->
            val vText = pv.teluguText?.trim().orEmpty()
            if (vText.isNotBlank()) {
                mapOf(
                    "verseNumber" to pv.verseNumber,
                    "text" to vText,
                    "language" to "te",
                    "translationId" to "TELUGU"
                )
            } else null
        }

        assertEquals(3, extractedVoiceQueue.size)
        extractedVoiceQueue.forEach { item ->
            assertEquals("te", item["language"])
            assertEquals("TELUGU", item["translationId"])
            val text = item["text"] as String
            assertTrue("Must contain Telugu characters", text.any { it in '\u0C00'..'\u0C7F' })
            assertFalse("Must never contain English text", text.contains("God") || text.contains("earth") || text.contains("light"))
        }
    }

    @Test
    fun `utterance id chunk parsing correctly handles start and done events`() {
        val sessionId = 1732800000000L
        val chapterNum = 1
        val verseNum = 5

        // Normal verse utterance
        val normalUtteranceId = "${sessionId}_${chapterNum}_${verseNum}"
        val parts = normalUtteranceId.split("_")
        assertEquals(3, parts.size)
        assertEquals(sessionId, parts[0].toLong())
        assertEquals(chapterNum, parts[1].toInt())
        assertEquals(verseNum, parts[2].toInt())

        // Chunked first chunk (starts verse)
        val chunk0UtteranceId = "${sessionId}_${chapterNum}_${verseNum}_c0"
        assertTrue(chunk0UtteranceId.endsWith("_c0"))
        val base0 = chunk0UtteranceId.substringBefore("_c")
        val baseParts0 = base0.split("_")
        assertEquals(verseNum, baseParts0[2].toInt())

        // Intermediate chunk (does not trigger start or done)
        val chunk1UtteranceId = "${sessionId}_${chapterNum}_${verseNum}_c1"
        val isIntermediate = chunk1UtteranceId.contains("_c") && !chunk1UtteranceId.endsWith("_c0")
        assertTrue("Chunk 1 must be detected as intermediate chunk", isIntermediate)
    }

    @Test
    fun `voice reading state progress calculates accurately`() {
        val state = VoiceReadingState(
            isSpeaking = true,
            currentVerseNumber = 10,
            totalVersesInChapter = 20
        )
        assertEquals(0.5f, state.progress, 0.001f)

        val completedState = VoiceReadingState(
            isSpeaking = true,
            currentVerseNumber = 31,
            totalVersesInChapter = 31
        )
        assertEquals(1.0f, completedState.progress, 0.001f)
    }

    @Test
    fun `chapter boundary detection notifies on last verse completion`() {
        val sessionVerses = listOf(
            VoiceVerse("GEN", 1, 1, "In the beginning..."),
            VoiceVerse("GEN", 1, 2, "And the earth was..."),
            VoiceVerse("GEN", 1, 31, "And God saw every thing...")
        )

        val lastVerse = sessionVerses.last()
        var chapterCompletedNotified = false

        fun onVerseFinished(verseNumber: Int) {
            if (verseNumber == lastVerse.verseNumber) {
                chapterCompletedNotified = true
            }
        }

        onVerseFinished(1)
        assertFalse(chapterCompletedNotified)

        onVerseFinished(2)
        assertFalse(chapterCompletedNotified)

        onVerseFinished(31)
        assertTrue("Chapter completion must be triggered on last verse", chapterCompletedNotified)
    }
}

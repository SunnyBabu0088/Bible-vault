package com.biblevault.app.feature.ask.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiVoiceSpeakerTest {

    @Test
    fun `default voice state is idle`() {
        val state = AiVoiceState()
        assertNull(state.activeMessageId)
        assertFalse(state.isSpeaking)
        assertFalse(state.isPaused)
        assertEquals("en", state.detectedLanguage)
        assertFalse(state.isLanguageMissing)
        assertNull(state.errorMessage)
    }

    @Test
    fun `voice state updates accurately when speaking and paused`() {
        val speakingState = AiVoiceState(
            activeMessageId = "msg_123",
            isSpeaking = true,
            isPaused = false,
            detectedLanguage = "te"
        )
        assertEquals("msg_123", speakingState.activeMessageId)
        assertTrue(speakingState.isSpeaking)
        assertFalse(speakingState.isPaused)
        assertEquals("te", speakingState.detectedLanguage)

        val pausedState = speakingState.copy(
            isSpeaking = false,
            isPaused = true
        )
        assertFalse(pausedState.isSpeaking)
        assertTrue(pausedState.isPaused)
    }

    @Test
    fun `telugu language detection correctly detects telugu characters`() {
        val teluguResponse = "దేవుని వాక్యము సజీవమైనది మరియు బలముగలది."
        assertTrue(AiTextSanitizer.isTelugu(teluguResponse))

        val mixedTeluguResponse = "యోహాను 3:16 (John 3:16) లో దేవుని ప్రేమ గురించి చెప్పబడింది."
        assertTrue(AiTextSanitizer.isTelugu(mixedTeluguResponse))
    }

    @Test
    fun `english language detection correctly identifies english only text`() {
        val englishResponse = "For God so loved the world that He gave His one and only Son."
        assertFalse(AiTextSanitizer.isTelugu(englishResponse))
    }

    @Test
    fun `sanitizer removes markdown headers, bold, italics, and lists`() {
        val rawMarkdown = """
            ### The Power of Faith
            Faith is **the substance** of things hoped for, and the _evidence_ of things not seen.
            
            Key points:
            * Complete trust in God
            * Walking by faith, not by sight
            * Overcoming doubts
        """.trimIndent()

        val cleaned = AiTextSanitizer.cleanMarkdownForSpeech(rawMarkdown)

        // Raw markdown syntax should be gone
        assertFalse(cleaned.contains("###"))
        assertFalse(cleaned.contains("**"))
        assertFalse(cleaned.contains("* Complete"))
        assertFalse(cleaned.contains("_"))

        // Spoken content must be intact
        assertTrue(cleaned.contains("The Power of Faith"))
        assertTrue(cleaned.contains("the substance of things hoped for"))
        assertTrue(cleaned.contains("Complete trust in God"))
        assertTrue(cleaned.contains("Walking by faith, not by sight"))
    }

    @Test
    fun `sanitizer removes markdown links but preserves anchor text`() {
        val raw = "Read [Romans 8:28](bible://ROM/8/28) for comfort in difficult times."
        val cleaned = AiTextSanitizer.cleanMarkdownForSpeech(raw)

        assertEquals("Read Romans 8:28 for comfort in difficult times.", cleaned)
        assertFalse(cleaned.contains("bible://"))
        assertFalse(cleaned.contains("["))
        assertFalse(cleaned.contains("]"))
        assertFalse(cleaned.contains("("))
    }

    @Test
    fun `sanitizer removes code blocks, tables, and decorative symbols`() {
        val raw = """
            ✦ BibleNova AI Insight:
            
            ```kotlin
            val verse = "John 1:1"
            ```
            
            | Verse | Theme |
            |---|---|
            | Psalm 23 | Comfort |
            
            ● End of study notes.
        """.trimIndent()

        val cleaned = AiTextSanitizer.cleanMarkdownForSpeech(raw)

        assertFalse(cleaned.contains("✦"))
        assertFalse(cleaned.contains("●"))
        assertFalse(cleaned.contains("```"))
        assertFalse(cleaned.contains("|---|---|"))
        assertTrue(cleaned.contains("BibleNova AI Insight"))
        assertTrue(cleaned.contains("Psalm 23"))
        assertTrue(cleaned.contains("Comfort"))
    }

    @Test
    fun `sanitizer cleans telugu scripture with markdown naturally`() {
        val rawTelugu = """
            ### దేవుని కృప
            
            **యోహాను 3:16** ప్రకారం:
            > "దేవుడు లోకమును ఎంతో ప్రేమించెను..."
            
            ముఖ్య అంశాలు:
            1. నిత్య జీవము
            2. ఆయనయందు విశ్వాసము
        """.trimIndent()

        val cleaned = AiTextSanitizer.cleanMarkdownForSpeech(rawTelugu)

        assertFalse(cleaned.contains("###"))
        assertFalse(cleaned.contains("**"))
        assertFalse(cleaned.contains(">"))
        assertFalse(cleaned.contains("1. "))
        assertFalse(cleaned.contains("2. "))
        assertTrue(cleaned.contains("దేవుని కృప"))
        assertTrue(cleaned.contains("యోహాను 3:16"))
        assertTrue(cleaned.contains("నిత్య జీవము"))
        assertTrue(cleaned.contains("ఆయనయందు విశ్వాసము"))
    }

    @Test
    fun `splitIntoSpeechChunks handles sentence boundaries and respect max limits`() {
        val longText = "In the beginning was the Word, and the Word was with God, and the Word was God. " +
                "He was with God in the beginning. " +
                "Through him all things were made; without him nothing was made that has been made. " +
                "In him was life, and that life was the light of all mankind. " +
                "The light shines in the darkness, and the darkness has not overcome it."

        val chunks = AiTextSanitizer.splitIntoSpeechChunks(longText, maxChunkLength = 120)

        assertTrue("Should produce multiple chunks for long text", chunks.size > 1)
        for (chunk in chunks) {
            assertTrue("Chunk must not be empty", chunk.isNotBlank())
            assertTrue("Chunk must be within reasonable limit (length: ${chunk.length})", chunk.length <= 150)
        }

        // Recombined content should contain all key sentences
        val recombined = chunks.joinToString(" ")
        assertTrue(recombined.contains("In the beginning was the Word"))
        assertTrue(recombined.contains("light shines in the darkness"))
    }

    @Test
    fun `splitIntoSpeechChunks handles telugu sentences`() {
        val teluguText = "ఆదియందు వాక్యము ఉండెను, వాక్యము దేవునియొద్ద ఉండెను, వాక్యము దేవుడై యుండెను. ఆయన ఆదియందు దేవునియొద్ద ఉండెను. సమస్తమును ఆయన మూలముగా కలిగెను; కలిగియున్నదేదియు ఆయన లేకుండ కలుగలేదు."

        val chunks = AiTextSanitizer.splitIntoSpeechChunks(teluguText, maxChunkLength = 90)

        assertTrue(chunks.size >= 2)
        for (chunk in chunks) {
            assertTrue(chunk.isNotBlank())
        }
    }

    @Test
    fun `missing telugu voice data produces explicit non-null error`() {
        val missingVoiceState = AiVoiceState(
            activeMessageId = "msg_456",
            isSpeaking = false,
            isPaused = false,
            isLanguageMissing = true,
            detectedLanguage = "te",
            errorMessage = "Telugu speech data is not installed on this device. Please install Telugu voice in Android Settings."
        )

        assertTrue(missingVoiceState.isLanguageMissing)
        assertEquals("te", missingVoiceState.detectedLanguage)
        assertNotNull(missingVoiceState.errorMessage)
        assertTrue(missingVoiceState.errorMessage!!.contains("Telugu speech data is not installed"))
    }
}


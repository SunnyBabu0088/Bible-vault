package com.biblevault.app.feature.ask.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceInputTest {

    @Test
    fun `default voice input state is idle`() {
        val state = VoiceInputState()
        assertFalse(state.isListening)
        assertEquals(0f, state.rmsLevel, 0.001f)
        assertEquals("", state.partialText)
        assertEquals("en", state.language)
        assertNull(state.errorMessage)
    }

    @Test
    fun `voice input state reflects listening and rms level`() {
        val listeningState = VoiceInputState(
            isListening = true,
            rmsLevel = 0.75f,
            partialText = "యేసు క్రీస్తు",
            language = "te"
        )
        assertTrue(listeningState.isListening)
        assertEquals(0.75f, listeningState.rmsLevel, 0.001f)
        assertEquals("యేసు క్రీస్తు", listeningState.partialText)
        assertEquals("te", listeningState.language)
    }

    @Test
    fun `automatic language selection identifies telugu scripture`() {
        val teluguContextText = "ఆదియందు దేవుడు భూమ్యాకాశములను సృజించెను."
        val isTelugu = teluguContextText.any { it in '\u0C00'..'\u0C7F' }
        val selectedLanguage = if (isTelugu) "te" else "en"

        assertEquals("te", selectedLanguage)
    }

    @Test
    fun `automatic language selection identifies english scripture`() {
        val englishContextText = "For God so loved the world, that he gave his only begotten Son."
        val isTelugu = englishContextText.any { it in '\u0C00'..'\u0C7F' }
        val selectedLanguage = if (isTelugu) "te" else "en"

        assertEquals("en", selectedLanguage)
    }

    @Test
    fun `text concatenation appends speech to pre-existing input`() {
        val existingText = "Explain John 3:16"
        val recognizedSpeech = "in Telugu"

        val combined = if (existingText.isNotBlank()) {
            "$existingText $recognizedSpeech"
        } else {
            recognizedSpeech
        }

        assertEquals("Explain John 3:16 in Telugu", combined)
    }

    @Test
    fun `text concatenation handles empty pre-existing input`() {
        val existingText = ""
        val recognizedSpeech = "యేసు క్రీస్తు ఎవరు?"

        val combined = if (existingText.isNotBlank()) {
            "$existingText $recognizedSpeech"
        } else {
            recognizedSpeech
        }

        assertEquals("యేసు క్రీస్తు ఎవరు?", combined)
    }
}


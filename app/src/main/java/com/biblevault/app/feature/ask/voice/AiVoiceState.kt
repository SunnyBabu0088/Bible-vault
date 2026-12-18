package com.biblevault.app.feature.ask.voice

/**
 * State representing Text-To-Speech playback of BibleNova AI responses.
 */
data class AiVoiceState(
    val activeMessageId: String? = null,
    val isSpeaking: Boolean = false,
    val isPaused: Boolean = false,
    val detectedLanguage: String = "en", // "te" for Telugu or "en" for English
    val isLanguageMissing: Boolean = false,
    val errorMessage: String? = null
)


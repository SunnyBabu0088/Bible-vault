package com.biblevault.app.core.stories

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class StoryVoiceState(
    val isSpeaking: Boolean = false,
    val isPaused: Boolean = false,
    val currentIndex: Int = -1,
    val totalLines: Int = 0,
    val speed: Float = 1.0f,
    val voiceMissingForLanguage: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Local-only Android TextToSpeech reader for Bible Stories.
 * Zero paid TTS APIs; matches EN/TE language, supports Play/Pause/Resume/Stop/Prev/Next,
 * speed adjustment, sentence highlight, and gracefully prompts for offline voice data.
 */
@Singleton
class StoryVoiceReader @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var lines: List<String> = emptyList()
    private var activeLanguage: String = "en"
    private var currentIdx = 0
    private var speed = 1.0f

    private val _state = MutableStateFlow(StoryVoiceState())
    val state: StateFlow<StoryVoiceState> = _state.asStateFlow()

    var onBeforeStart: (() -> Unit)? = null

    fun play(scriptLines: List<String>, language: String, startIndex: Int = 0) {
        if (scriptLines.isEmpty()) return
        onBeforeStart?.invoke()
        lines = scriptLines
        activeLanguage = language
        currentIdx = startIndex.coerceIn(0, scriptLines.lastIndex)
        ensureTts { ready ->
            if (!ready) {
                _state.value = _state.value.copy(errorMessage = "Text-to-Speech engine unavailable on this device.")
                return@ensureTts
            }
            val locale = if (language.equals("te", ignoreCase = true)) Locale("te", "IN") else Locale.US
            val avail = tts?.isLanguageAvailable(locale) ?: TextToSpeech.LANG_MISSING_DATA
            if (avail == TextToSpeech.LANG_MISSING_DATA || avail == TextToSpeech.LANG_NOT_SUPPORTED) {
                _state.value = StoryVoiceState(
                    voiceMissingForLanguage = true,
                    errorMessage = if (language == "te") "Telugu offline voice data is not installed on this device." else "English voice data is not installed."
                )
                return@ensureTts
            }
            // Prefer installed local voice (never silently require network)
            tts?.voices?.firstOrNull { v ->
                v.locale.language == locale.language && !v.isNetworkConnectionRequired
            }?.let { tts?.voice = it } ?: run { tts?.language = locale }
            tts?.setSpeechRate(speed)
            speakCurrent()
        }
    }

    fun pause() {
        tts?.stop()
        _state.value = _state.value.copy(isSpeaking = false, isPaused = true)
    }

    fun resume() {
        if (lines.isNotEmpty()) {
            onBeforeStart?.invoke()
            speakCurrent()
        }
    }

    fun next() {
        if (lines.isEmpty()) return
        currentIdx = (currentIdx + 1).coerceAtMost(lines.lastIndex)
        speakCurrent()
    }

    fun previous() {
        if (lines.isEmpty()) return
        currentIdx = (currentIdx - 1).coerceAtLeast(0)
        speakCurrent()
    }

    fun setSpeed(newSpeed: Float) {
        speed = newSpeed.coerceIn(0.6f, 1.6f)
        tts?.setSpeechRate(speed)
        _state.value = _state.value.copy(speed = speed)
    }

    fun stop() {
        tts?.stop()
        _state.value = StoryVoiceState(speed = speed)
    }

    fun clearError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    fun openVoiceInstallSettings() {
        try {
            val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {}
    }

    private fun speakCurrent() {
        val text = lines.getOrNull(currentIdx) ?: run {
            stop()
            return
        }
        _state.value = StoryVoiceState(
            isSpeaking = true,
            isPaused = false,
            currentIndex = currentIdx,
            totalLines = lines.size,
            speed = speed
        )
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "story_line_$currentIdx")
    }

    private fun ensureTts(onReady: (Boolean) -> Unit) {
        if (tts != null && ttsReady) {
            onReady(true)
            return
        }
        tts = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (!_state.value.isSpeaking) return
                        if (currentIdx < lines.lastIndex) {
                            currentIdx++
                            speakCurrent()
                        } else {
                            _state.value = StoryVoiceState(speed = speed)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _state.value = _state.value.copy(isSpeaking = false, errorMessage = "Unable to read this line aloud.")
                    }
                })
            }
            onReady(ttsReady)
        }
    }
}

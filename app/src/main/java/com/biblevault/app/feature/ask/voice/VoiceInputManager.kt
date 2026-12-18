package com.biblevault.app.feature.ask.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * State representing live voice speech recognition in BibleNova AI chat.
 */
data class VoiceInputState(
    val isListening: Boolean = false,
    val rmsLevel: Float = 0f, // 0f to 1f normalized sound energy for visual animation
    val partialText: String = "",
    val language: String = "en", // "te" or "en"
    val errorMessage: String? = null
)

/**
 * Production-grade Voice Input Manager using native Android SpeechRecognizer.
 * Supports real-time Telugu and English speech input with live streaming partial results.
 */
class VoiceInputManager(
    private val context: Context,
    private val onTextRecognized: (text: String, isFinal: Boolean) -> Unit,
    private val onError: (errorMsg: String) -> Unit = {}
) : RecognitionListener {

    private val tag = "VoiceInputManager"
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var isRecognizerBusy = false

    private val _state = MutableStateFlow(VoiceInputState())
    val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    private var baseTextPrefix: String = ""

    fun isAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(context)
    }

    /**
     * Start real-time speech recognition for the specified language.
     * @param language "te" for Telugu or "en" for English.
     * @param existingText Current text in the input box so speech appends smoothly.
     */
    fun startListening(language: String, existingText: String = "") {
        mainHandler.post {
            if (!isAvailable()) {
                val errorMsg = "Speech recognition is not available on this device."
                _state.update { it.copy(isListening = false, errorMessage = errorMsg) }
                onError(errorMsg)
                return@post
            }

            baseTextPrefix = existingText.trim()

            // Safely re-instantiate recognizer to prevent OEM state hangs
            cleanupRecognizer()
            try {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                    setRecognitionListener(this@VoiceInputManager)
                }
            } catch (e: Exception) {
                Log.e(tag, "Failed to create SpeechRecognizer", e)
                val errorMsg = "Could not initialize speech recognition."
                _state.update { it.copy(isListening = false, errorMessage = errorMsg) }
                onError(errorMsg)
                return@post
            }

            val isTelugu = language.equals("te", ignoreCase = true)
            val localeTag = if (isTelugu) "te-IN" else "en-US"

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf(localeTag))
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            }

            try {
                isRecognizerBusy = true
                speechRecognizer?.startListening(intent)
                _state.update {
                    it.copy(
                        isListening = true,
                        rmsLevel = 0f,
                        partialText = "",
                        language = language,
                        errorMessage = null
                    )
                }
                Log.d(tag, "Started listening in language: $localeTag")
            } catch (e: Exception) {
                Log.e(tag, "Error starting SpeechRecognizer", e)
                _state.update {
                    it.copy(
                        isListening = false,
                        errorMessage = "Failed to start listening."
                    )
                }
                isRecognizerBusy = false
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            if (isRecognizerBusy) {
                try {
                    speechRecognizer?.stopListening()
                } catch (e: Exception) {
                    Log.w(tag, "Error stopping recognizer", e)
                }
            }
            _state.update { it.copy(isListening = false, rmsLevel = 0f) }
            isRecognizerBusy = false
        }
    }

    fun cancelListening() {
        mainHandler.post {
            try {
                speechRecognizer?.cancel()
            } catch (e: Exception) {
                Log.w(tag, "Error canceling recognizer", e)
            }
            _state.update { it.copy(isListening = false, rmsLevel = 0f, partialText = "") }
            isRecognizerBusy = false
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun destroy() {
        mainHandler.post {
            cleanupRecognizer()
            _state.update { it.copy(isListening = false, rmsLevel = 0f) }
        }
    }

    private fun cleanupRecognizer() {
        try {
            speechRecognizer?.destroy()
        } catch (e: Exception) {
            Log.w(tag, "Error destroying speech recognizer", e)
        }
        speechRecognizer = null
        isRecognizerBusy = false
    }

    // ── RecognitionListener Callbacks ───────────────────────────────────────

    override fun onReadyForSpeech(params: Bundle?) {
        Log.d(tag, "onReadyForSpeech")
        _state.update { it.copy(isListening = true, errorMessage = null) }
    }

    override fun onBeginningOfSpeech() {
        Log.d(tag, "onBeginningOfSpeech")
    }

    override fun onRmsChanged(rmsdB: Float) {
        // Normalize rmsdB (-2dB to 10dB) into 0f..1f range for audio wave animation
        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        _state.update { it.copy(rmsLevel = normalized) }
    }

    override fun onBufferReceived(buffer: ByteArray?) {}

    override fun onEndOfSpeech() {
        Log.d(tag, "onEndOfSpeech")
        _state.update { it.copy(isListening = false, rmsLevel = 0f) }
        isRecognizerBusy = false
    }

    override fun onError(error: Int) {
        isRecognizerBusy = false
        _state.update { it.copy(isListening = false, rmsLevel = 0f) }

        val errorMsg = when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error. Check microphone."
            SpeechRecognizer.ERROR_CLIENT -> null // Ignored when canceled explicitly
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Internet connection needed for speech recognition."
            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Please speak again."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice recognizer is busy. Try again."
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Speech service disconnected."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected. Try again."
            else -> "Speech recognition error ($error)"
        }

        if (errorMsg != null) {
            Log.w(tag, "Speech recognition error: $errorMsg (code $error)")
            _state.update { it.copy(errorMessage = errorMsg) }
            onError(errorMsg)
        }
    }

    override fun onResults(results: Bundle?) {
        isRecognizerBusy = false
        _state.update { it.copy(isListening = false, rmsLevel = 0f) }

        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        val recognized = matches?.firstOrNull()?.trim()

        if (!recognized.isNullOrBlank()) {
            val combined = if (baseTextPrefix.isNotBlank()) {
                "$baseTextPrefix $recognized"
            } else {
                recognized
            }
            _state.update { it.copy(partialText = "") }
            onTextRecognized(combined, true)
        }
    }

    override fun onPartialResults(partialResults: Bundle?) {
        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        val partial = matches?.firstOrNull()?.trim()

        if (!partial.isNullOrBlank()) {
            val combined = if (baseTextPrefix.isNotBlank()) {
                "$baseTextPrefix $partial"
            } else {
                partial
            }
            _state.update { it.copy(partialText = partial) }
            onTextRecognized(combined, false)
        }
    }

    override fun onEvent(eventType: Int, params: Bundle?) {}
}


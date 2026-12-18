package com.biblevault.app.feature.bible.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single verse model for voice queuing.
 */
data class VoiceVerse(
    val bookId: String,
    val chapterNumber: Int,
    val verseNumber: Int,
    val text: String
)

/**
 * Production-grade Text-To-Speech Continuous Scripture Engine for BibleNova AI.
 *
 * Capabilities:
 * - Continuous, unbroken reading from verse to verse using native Android TTS QUEUE_ADD pipeline.
 * - Automatic chapter advancement when the last verse of a chapter finishes.
 * - Pure language enforcement (KJV -> English, Telugu -> Telugu, Parallel -> Telugu only).
 * - Full audio focus management & becoming-noisy (headphone disconnect) handling.
 * - Unique utterance ID per verse session to guarantee rock-solid synchronization.
 * - Thread-safe StateFlow for live player UI and reader verse highlighting.
 */
@Singleton
class BibleVoiceReader @Inject constructor(
    @ApplicationContext private val context: Context
) : TextToSpeech.OnInitListener {

    private val tag = "BibleVoiceReader"
    private val mainScope = CoroutineScope(Dispatchers.Main)

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null

    private var tts: TextToSpeech? = null
    private var isTtsInitialized = false
    private var isInitializing = false
    private var lastConfiguredLocale: Locale? = null

    private val _state = MutableStateFlow(VoiceReadingState())
    val state: StateFlow<VoiceReadingState> = _state.asStateFlow()

    // Active reading session holding verses and current index
    data class VoiceReadingSession(
        val sessionId: Long,
        val bookId: String,
        val chapterNumber: Int,
        val bookDisplayName: String,
        val language: String, // "te" or "en"
        val translationId: String,
        val verses: List<VoiceVerse>,
        var currentVerseIndex: Int = 0
    )

    private var activeSession: VoiceReadingSession? = null
    private var pendingStartRequest: PendingStartRequest? = null

    private data class PendingStartRequest(
        val bookId: String,
        val chapterNumber: Int,
        val bookDisplayName: String,
        val language: String,
        val translationId: String,
        val verses: List<VoiceVerse>,
        val startVerseNumber: Int
    )

    // Callbacks for ViewModel navigation and UI sync
    var onVerseStarted: ((verseNumber: Int) -> Unit)? = null
    var onVerseCompleted: ((verseNumber: Int) -> Unit)? = null
    var onChapterCompleted: ((bookId: String, finishedChapterNumber: Int) -> Unit)? = null
    var onErrorOccurred: ((errorMsg: String) -> Unit)? = null

    // Audio Becoming Noisy Receiver (Headphones / Bluetooth unplugged)
    private var isNoisyReceiverRegistered = false
    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                Log.d(tag, "Audio becoming noisy — pausing voice reading")
                pause()
            }
        }
    }

    init {
        initTts()
    }

    private fun initTts() {
        if (isInitializing || isTtsInitialized) return
        try {
            isInitializing = true
            tts = TextToSpeech(context, this)
        } catch (e: Exception) {
            isInitializing = false
            Log.e(tag, "Failed to instantiate TextToSpeech", e)
        }
    }

    override fun onInit(status: Int) {
        isInitializing = false
        if (status == TextToSpeech.SUCCESS) {
            isTtsInitialized = true
            setupUtteranceListener()
            Log.d(tag, "TextToSpeech engine initialized successfully")

            pendingStartRequest?.let { req ->
                pendingStartRequest = null
                startReading(
                    bookId = req.bookId,
                    chapterNumber = req.chapterNumber,
                    bookDisplayName = req.bookDisplayName,
                    language = req.language,
                    translationId = req.translationId,
                    verses = req.verses,
                    startVerseNumber = req.startVerseNumber
                )
            }
        } else {
            isTtsInitialized = false
            pendingStartRequest = null
            Log.e(tag, "TextToSpeech initialization failed with status: $status")
            _state.update {
                it.copy(
                    isSpeaking = false,
                    isPaused = false,
                    errorMessage = "Text-to-Speech engine could not be initialized."
                )
            }
        }
    }

    private fun setupUtteranceListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val parsed = parseUtteranceId(utteranceId) ?: return
                val session = activeSession ?: return
                if (parsed.sessionId != session.sessionId) return
                if (parsed.isIntermediateChunk) return

                val verseIdx = session.verses.indexOfFirst { it.verseNumber == parsed.verseNumber }
                if (verseIdx != -1) {
                    session.currentVerseIndex = verseIdx
                    val verse = session.verses[verseIdx]
                    mainScope.launch {
                        _state.update {
                            it.copy(
                                isSpeaking = true,
                                isPaused = false,
                                currentVerseNumber = parsed.verseNumber,
                                currentChapterNumber = parsed.chapterNumber,
                                currentVerseText = verse.text,
                                hasPreviousVerse = verseIdx > 0,
                                hasNextVerse = verseIdx < session.verses.size - 1
                            )
                        }
                        onVerseStarted?.invoke(parsed.verseNumber)
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                val parsed = parseUtteranceId(utteranceId) ?: return
                val session = activeSession ?: return
                if (parsed.sessionId != session.sessionId) return
                if (parsed.isIntermediateChunk) return

                mainScope.launch {
                    onVerseCompleted?.invoke(parsed.verseNumber)
                }

                // Check if the final verse of the chapter queue has finished
                val lastVerse = session.verses.lastOrNull()
                if (lastVerse != null && parsed.verseNumber == lastVerse.verseNumber) {
                    Log.d(tag, "Chapter ${session.chapterNumber} completed at verse ${parsed.verseNumber}. Notifying chapter completed.")
                    mainScope.launch {
                        onChapterCompleted?.invoke(session.bookId, session.chapterNumber)
                    }
                }
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                Log.d(tag, "Utterance stopped (interrupted: $interrupted) for $utteranceId")
            }

            override fun onError(utteranceId: String?) {
                Log.w(tag, "Utterance playback error for ID: $utteranceId")
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?, errorCode: Int) {
                Log.w(tag, "Utterance playback error code $errorCode for ID: $utteranceId")
            }
        })
    }

    private data class ParsedUtterance(
        val sessionId: Long,
        val chapterNumber: Int,
        val verseNumber: Int,
        val isIntermediateChunk: Boolean
    )

    private fun parseUtteranceId(utteranceId: String?): ParsedUtterance? {
        if (utteranceId == null) return null
        val isChunk = utteranceId.contains("_c")
        val base = if (isChunk) utteranceId.substringBefore("_c") else utteranceId
        val parts = base.split("_")
        if (parts.size != 3) return null
        val sessId = parts[0].toLongOrNull() ?: return null
        val chNum = parts[1].toIntOrNull() ?: return null
        val vNum = parts[2].toIntOrNull() ?: return null
        val isIntermediate = isChunk && !utteranceId.endsWith("_c0")
        return ParsedUtterance(sessId, chNum, vNum, isIntermediate)
    }

    /**
     * Start continuous scripture voice reading for the specified chapter, beginning at startVerseNumber.
     */
    fun startReading(
        bookId: String,
        chapterNumber: Int,
        bookDisplayName: String,
        language: String, // "te" or "en"
        translationId: String,
        verses: List<VoiceVerse>,
        startVerseNumber: Int
    ) {
        val validVerses = verses.filter { it.text.isNotBlank() }
        if (validVerses.isEmpty()) {
            Log.w(tag, "No valid verses provided for voice reading.")
            return
        }

        if (!isTtsInitialized || tts == null) {
            pendingStartRequest = PendingStartRequest(
                bookId = bookId,
                chapterNumber = chapterNumber,
                bookDisplayName = bookDisplayName,
                language = language,
                translationId = translationId,
                verses = validVerses,
                startVerseNumber = startVerseNumber
            )
            initTts()
            return
        }

        val ttsInstance = tts ?: return

        // 1. Language & Voice configuration
        val isTelugu = language.equals("te", ignoreCase = true)
        val targetLocale = if (isTelugu) {
            Locale("te", "IN")
        } else {
            val enIn = Locale("en", "IN")
            if (ttsInstance.isLanguageAvailable(enIn) >= TextToSpeech.LANG_AVAILABLE) {
                enIn
            } else if (ttsInstance.isLanguageAvailable(Locale.US) >= TextToSpeech.LANG_AVAILABLE) {
                Locale.US
            } else if (ttsInstance.isLanguageAvailable(Locale.UK) >= TextToSpeech.LANG_AVAILABLE) {
                Locale.UK
            } else {
                Locale.ENGLISH
            }
        }

        val availability = ttsInstance.isLanguageAvailable(targetLocale)
        val isSupported = availability >= TextToSpeech.LANG_AVAILABLE

        if (!isSupported) {
            val errorMsg = if (isTelugu) {
                "Telugu voice data is not installed on this device. Please install Telugu speech data in Android Text-to-Speech settings."
            } else {
                "English voice data is not installed on this device. Please install English speech data in Android Text-to-Speech settings."
            }
            Log.w(tag, "Language not available: ${targetLocale.displayName}")
            _state.update {
                it.copy(
                    isSpeaking = false,
                    isPaused = false,
                    isLanguageMissing = true,
                    errorMessage = errorMsg,
                    language = language
                )
            }
            onErrorOccurred?.invoke(errorMsg)
            return
        }

        // Only switch locale on TTS engine if it changed to prevent engine churn
        if (lastConfiguredLocale != targetLocale) {
            val setResult = ttsInstance.setLanguage(targetLocale)
            if (setResult == TextToSpeech.LANG_MISSING_DATA || setResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                val errorMsg = if (isTelugu) {
                    "Telugu voice data is missing. Please install Telugu speech data in Android Text-to-Speech settings."
                } else {
                    "English voice data is not supported on this engine."
                }
                _state.update {
                    it.copy(
                        isSpeaking = false,
                        isPaused = false,
                        isLanguageMissing = true,
                        errorMessage = errorMsg,
                        language = language
                    )
                }
                onErrorOccurred?.invoke(errorMsg)
                return
            }
            configureBestVoice(ttsInstance, targetLocale, isTelugu)
            lastConfiguredLocale = targetLocale
        }

        // 2. Request Audio Focus
        if (!requestAudioFocus()) {
            Log.w(tag, "Failed to obtain Audio Focus — aborting speech")
            return
        }

        // Register noisy receiver
        registerNoisyReceiver()

        // 3. Create fresh active reading session
        val startIndex = validVerses.indexOfFirst { it.verseNumber == startVerseNumber }.coerceAtLeast(0)
        val session = VoiceReadingSession(
            sessionId = System.currentTimeMillis(),
            bookId = bookId,
            chapterNumber = chapterNumber,
            bookDisplayName = bookDisplayName,
            language = language,
            translationId = translationId,
            verses = validVerses,
            currentVerseIndex = startIndex
        )
        activeSession = session

        // 4. Enqueue verses into native TTS engine queue
        playSessionFromIndex(session, startIndex)
    }

    /**
     * Enqueues session verses into the TTS engine:
     * - First utterance is queued with QUEUE_FLUSH to start immediately.
     * - All subsequent verses are queued with QUEUE_ADD for unbroken continuous reading.
     */
    private fun playSessionFromIndex(session: VoiceReadingSession, startIndex: Int) {
        val ttsInstance = tts ?: return
        if (session.verses.isEmpty()) return

        val clampedStart = startIndex.coerceIn(0, session.verses.size - 1)
        session.currentVerseIndex = clampedStart

        val startVerse = session.verses[clampedStart]
        _state.update {
            it.copy(
                isSpeaking = true,
                isPaused = false,
                currentVerseNumber = startVerse.verseNumber,
                currentBookId = session.bookId,
                currentChapterNumber = session.chapterNumber,
                bookDisplayName = session.bookDisplayName,
                currentVerseText = startVerse.text,
                language = session.language,
                translationId = session.translationId,
                totalVersesInChapter = session.verses.size,
                hasPreviousVerse = clampedStart > 0,
                hasNextVerse = clampedStart < session.verses.size - 1,
                isLanguageMissing = false,
                errorMessage = null
            )
        }

        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }

        val isTelugu = session.language.equals("te", ignoreCase = true)
        val maxInputLen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
            TextToSpeech.getMaxSpeechInputLength().coerceAtLeast(1000)
        } else 4000

        var firstUtterance = true
        for (i in clampedStart until session.verses.size) {
            val v = session.verses[i]
            val cleanedText = cleanVerseTextForSpeech(v.text, isTelugu)
            if (cleanedText.isBlank()) continue

            if (cleanedText.length <= maxInputLen) {
                val queueMode = if (firstUtterance) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                firstUtterance = false
                val utteranceId = "${session.sessionId}_${session.chapterNumber}_${v.verseNumber}"
                ttsInstance.speak(cleanedText, queueMode, params, utteranceId)
            } else {
                val chunks = splitTextIntoChunks(cleanedText, maxInputLen)
                chunks.forEachIndexed { index, chunk ->
                    val queueMode = if (firstUtterance) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                    firstUtterance = false
                    val isFinalChunk = index == chunks.lastIndex
                    val utteranceId = if (isFinalChunk) {
                        "${session.sessionId}_${session.chapterNumber}_${v.verseNumber}"
                    } else {
                        "${session.sessionId}_${session.chapterNumber}_${v.verseNumber}_c$index"
                    }
                    ttsInstance.speak(chunk, queueMode, params, utteranceId)
                }
            }
        }
    }

    private fun configureBestVoice(ttsInstance: TextToSpeech, locale: Locale, isTelugu: Boolean) {
        try {
            val voices = ttsInstance.voices
            if (!voices.isNullOrEmpty()) {
                val matchingVoices = voices.filter {
                    it.locale.language.equals(locale.language, ignoreCase = true)
                }

                val bestVoice = matchingVoices.firstOrNull { voice ->
                    val isHighQuality = voice.quality >= Voice.QUALITY_HIGH
                    val isInstalled = !voice.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                    isHighQuality && isInstalled
                } ?: matchingVoices.firstOrNull { !it.isNetworkConnectionRequired }
                  ?: matchingVoices.firstOrNull()

                if (bestVoice != null) {
                    ttsInstance.voice = bestVoice
                    Log.d(tag, "Selected TTS Voice: ${bestVoice.name}")
                }
            }
        } catch (e: Exception) {
            Log.w(tag, "Error selecting optimal voice", e)
        }

        if (isTelugu) {
            ttsInstance.setSpeechRate(0.92f)
            ttsInstance.setPitch(1.0f)
        } else {
            ttsInstance.setSpeechRate(0.96f)
            ttsInstance.setPitch(1.0f)
        }
    }

    private fun cleanVerseTextForSpeech(text: String, isTelugu: Boolean): String {
        return text
            .replace(Regex("[\\[\\]{}()]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun splitTextIntoChunks(text: String, maxChunkSize: Int): List<String> {
        if (text.length <= maxChunkSize) return listOf(text)
        val chunks = mutableListOf<String>()
        val words = text.split(" ")
        val currentChunk = StringBuilder()

        for (word in words) {
            if (currentChunk.length + word.length + 1 > maxChunkSize) {
                if (currentChunk.isNotEmpty()) {
                    chunks.add(currentChunk.toString().trim())
                    currentChunk.clear()
                }
            }
            if (currentChunk.isNotEmpty()) currentChunk.append(" ")
            currentChunk.append(word)
        }
        if (currentChunk.isNotEmpty()) {
            chunks.add(currentChunk.toString().trim())
        }
        return chunks.ifEmpty { listOf(text) }
    }

    fun pause() {
        if (_state.value.isSpeaking) {
            tts?.stop()
            _state.update {
                it.copy(
                    isSpeaking = false,
                    isPaused = true
                )
            }
        }
    }

    fun resume() {
        val session = activeSession ?: return
        if (_state.value.isPaused) {
            playSessionFromIndex(session, session.currentVerseIndex)
        }
    }

    fun stop() {
        tts?.stop()
        abandonAudioFocus()
        unregisterNoisyReceiver()
        activeSession = null
        pendingStartRequest = null
        _state.update {
            VoiceReadingState(
                language = it.language,
                translationId = it.translationId
            )
        }
    }

    fun next() {
        val session = activeSession ?: return
        if (session.currentVerseIndex + 1 < session.verses.size) {
            val nextIndex = session.currentVerseIndex + 1
            playSessionFromIndex(session, nextIndex)
        } else {
            // At the end of the chapter, notify chapter completion to advance chapter
            onChapterCompleted?.invoke(session.bookId, session.chapterNumber)
        }
    }

    fun previous() {
        val session = activeSession ?: return
        if (session.currentVerseIndex > 0) {
            val prevIndex = session.currentVerseIndex - 1
            playSessionFromIndex(session, prevIndex)
        } else {
            playSessionFromIndex(session, 0)
        }
    }

    fun seekToVerse(verseNumber: Int) {
        val session = activeSession ?: return
        val targetIdx = session.verses.indexOfFirst { it.verseNumber == verseNumber }
        if (targetIdx != -1) {
            playSessionFromIndex(session, targetIdx)
        }
    }

    fun clearError() {
        _state.update { it.copy(isLanguageMissing = false, errorMessage = null) }
    }

    fun isLanguageAvailable(language: String): Boolean {
        val ttsInstance = tts ?: return false
        val locale = if (language.equals("te", ignoreCase = true)) {
            Locale("te", "IN")
        } else {
            val enIn = Locale("en", "IN")
            if (ttsInstance.isLanguageAvailable(enIn) >= TextToSpeech.LANG_AVAILABLE) enIn else Locale.US
        }
        val avail = ttsInstance.isLanguageAvailable(locale)
        return avail >= TextToSpeech.LANG_AVAILABLE
    }

    fun openTtsSettings(context: Context) {
        try {
            val intent = Intent("com.android.settings.TTS_SETTINGS").apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            try {
                val intent = Intent(android.provider.Settings.ACTION_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
            } catch (e2: Exception) {
                Log.e(tag, "Could not open TTS settings", e2)
            }
        }
    }

    // ── Audio Focus Management ──────────────────────────────────────────────

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(audioAttributes)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { focusChange ->
                    handleAudioFocusChange(focusChange)
                }
                .build()

            audioFocusRequest = request
            am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                { focusChange -> handleAudioFocusChange(focusChange) },
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    private fun handleAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                Log.d(tag, "Audio focus lost permanently -> stop voice")
                stop()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                Log.d(tag, "Audio focus lost temporarily -> pause voice")
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                Log.d(tag, "Audio focus duck -> pause voice for clarity")
                pause()
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                Log.d(tag, "Audio focus gained -> resume voice if paused")
                if (_state.value.isPaused) {
                    resume()
                }
            }
        }
    }

    private fun registerNoisyReceiver() {
        if (!isNoisyReceiverRegistered) {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(becomingNoisyReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(becomingNoisyReceiver, filter)
            }
            isNoisyReceiverRegistered = true
        }
    }

    private fun unregisterNoisyReceiver() {
        if (isNoisyReceiverRegistered) {
            try {
                context.unregisterReceiver(becomingNoisyReceiver)
            } catch (e: Exception) {
                Log.w(tag, "Error unregistering becoming noisy receiver", e)
            }
            isNoisyReceiverRegistered = false
        }
    }

    fun release() {
        stop()
        tts?.shutdown()
        tts = null
        isTtsInitialized = false
    }
}

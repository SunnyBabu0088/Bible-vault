package com.biblevault.app.feature.ask

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.data.preferences.UserPreferencesRepository
import com.biblevault.app.data.remote.BibleContextDto
import com.biblevault.app.domain.model.AiAppCheckException
import com.biblevault.app.domain.model.AiAuthenticationException
import com.biblevault.app.domain.model.AiBackendDnsException
import com.biblevault.app.domain.model.AiBackendNotConfiguredException
import com.biblevault.app.domain.model.AiBackendUnreachableException
import com.biblevault.app.domain.model.AiConfigurationException
import com.biblevault.app.domain.model.AiConversation
import com.biblevault.app.domain.model.AiMessage
import com.biblevault.app.domain.model.AiModelException
import com.biblevault.app.domain.model.AiNetworkException
import com.biblevault.app.domain.model.AiOfflineException
import com.biblevault.app.domain.model.AiPermissionException
import com.biblevault.app.domain.model.AiProviderException
import com.biblevault.app.domain.model.AiRateLimitException
import com.biblevault.app.domain.model.AiResponseException
import com.biblevault.app.domain.model.AiSafetyBlockedException
import com.biblevault.app.domain.model.AiServerException
import com.biblevault.app.domain.model.AiServiceException
import com.biblevault.app.domain.model.AiTimeoutException
import com.biblevault.app.domain.model.AiTlsException
import com.biblevault.app.domain.repository.AiRepository
import com.biblevault.app.feature.ask.voice.AiVoiceSpeaker
import com.biblevault.app.feature.ask.voice.AiVoiceState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

sealed interface AiErrorState {
    val title: String
    val message: String

    data class Offline(
        override val title: String = "You're Offline",
        override val message: String = "Check your internet connection and try again."
    ) : AiErrorState

    data class BackendUnreachable(
        override val title: String = "Server Unreachable",
        override val message: String = "Unable to connect to the BibleNova AI server. Please check your connection or server status."
    ) : AiErrorState

    data class TlsError(
        override val title: String = "Secure Connection Failed",
        override val message: String = "Secure HTTPS connection could not be established. Please check your network or date/time settings."
    ) : AiErrorState

    data class AppCheckFailed(
        override val title: String = "App Verification Failed",
        override val message: String = "App integrity verification failed. Please try again."
    ) : AiErrorState

    data class ServerError(
        override val title: String = "Server Error",
        override val message: String = "BibleNova AI is temporarily unavailable."
    ) : AiErrorState

    data class Timeout(
        override val title: String = "Server Timeout",
        override val message: String = "The BibleNova AI server is taking too long to respond."
    ) : AiErrorState

    data class Authentication(
        override val title: String = "Authentication Required",
        override val message: String = "Please sign in again."
    ) : AiErrorState

    data class RateLimit(
        override val title: String = "Too Many Requests",
        override val message: String = "Please wait a moment and try again."
    ) : AiErrorState

    data class ProviderError(
        override val title: String = "AI Unavailable",
        override val message: String = "Bible AI is temporarily unavailable. Please try again."
    ) : AiErrorState

    data class Configuration(
        override val title: String = "Configuration Error",
        override val message: String = "Bible AI configuration is incomplete."
    ) : AiErrorState

    data class ResponseError(
        override val title: String = "Response Error",
        override val message: String = "Bible AI returned an unexpected response."
    ) : AiErrorState

    data class SafetyBlocked(
        override val title: String = "Content Filtered",
        override val message: String = "This question was filtered by safety policies. Please try rephrasing."
    ) : AiErrorState

    data class Unknown(
        override val title: String = "Something Went Wrong",
        override val message: String = "Something went wrong. Please try again."
    ) : AiErrorState
}

@HiltViewModel
class AskViewModel @Inject constructor(
    private val aiRepository: AiRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val aiVoiceSpeaker: AiVoiceSpeaker
) : ViewModel() {

    val aiVoiceState: StateFlow<AiVoiceState> = aiVoiceSpeaker.state

    val lastReadMode: StateFlow<String> = preferencesRepository.lastReadMode
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "BILINGUAL"
        )

    private val _conversations = MutableStateFlow<List<AiConversation>>(emptyList())
    val conversations: StateFlow<List<AiConversation>> = _conversations.asStateFlow()

    private val _currentConversation = MutableStateFlow<AiConversation?>(null)
    val currentConversation: StateFlow<AiConversation?> = _currentConversation.asStateFlow()

    private val _messages = MutableStateFlow<List<AiMessage>>(emptyList())
    val messages: StateFlow<List<AiMessage>> = _messages.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _responseCompletedEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val responseCompletedEvent: SharedFlow<Unit> = _responseCompletedEvent.asSharedFlow()

    private val _errorState = MutableStateFlow<AiErrorState?>(null)
    val errorState: StateFlow<AiErrorState?> = _errorState.asStateFlow()

    private val _activeVerseContext = MutableStateFlow<BibleContextDto?>(null)
    val activeVerseContext: StateFlow<BibleContextDto?> = _activeVerseContext.asStateFlow()

    // Strict submission guard to prevent double-sends from UI
    @Volatile
    private var isSubmitting = false

    init {
        loadConversations()
    }

    private fun loadConversations() {
        viewModelScope.launch {
            aiRepository.getConversations().collect {
                _conversations.value = it
            }
        }
    }

    fun setVerseContext(
        bookId: String?,
        chapter: Int?,
        verse: Int?,
        translation: String?,
        text: String?,
        language: String? = null,
        bookDisplayName: String? = null
    ) {
        if (bookId != null && chapter != null && verse != null) {
            _activeVerseContext.value = BibleContextDto(
                bookId = bookId,
                chapterNumber = chapter,
                verseNumber = verse,
                translation = translation,
                verseText = text,
                language = language,
                bookDisplayName = bookDisplayName
            )
        }
    }

    fun clearVerseContext() {
        _activeVerseContext.value = null
    }

    fun loadConversation(conversationId: String) {
        aiVoiceSpeaker.stop()
        viewModelScope.launch {
            _errorState.value = null
            val conv = _conversations.value.find { it.id == conversationId }
            _currentConversation.value = conv
            if (conv != null) {
                loadMessages(conv.id)
            }
        }
    }

    private fun loadMessages(conversationId: String) {
        viewModelScope.launch {
            aiRepository.getMessages(conversationId).collect {
                _messages.value = it
            }
        }
    }

    fun sendMessage(content: String) {
        val trimmed = content.trim()
        if (trimmed.isBlank() || _isGenerating.value || isSubmitting) return

        aiVoiceSpeaker.stop()
        isSubmitting = true
        val clientMessageId = UUID.randomUUID().toString()

        viewModelScope.launch {
            try {
                var convId = _currentConversation.value?.id
                if (convId == null) {
                    val newConv = aiRepository.createConversation(trimmed.take(30) + "...")
                    _currentConversation.value = newConv
                    convId = newConv.id
                    loadMessages(convId)
                }

                _isGenerating.value = true
                _errorState.value = null

                val ctx = _activeVerseContext.value

                aiRepository.sendMessage(
                    conversationId = convId,
                    content = trimmed,
                    clientMessageId = clientMessageId,
                    contextBookId = ctx?.bookId,
                    contextChapter = ctx?.chapterNumber,
                    contextVerse = ctx?.verseNumber,
                    contextTranslation = ctx?.translation,
                    contextVerseText = ctx?.verseText,
                    language = ctx?.language
                ).collect {
                    _errorState.value = null
                }
                _responseCompletedEvent.tryEmit(Unit)
            } catch (e: Exception) {
                mapAndSetError(e)
            } finally {
                _isGenerating.value = false
                isSubmitting = false
            }
        }
    }

    /**
     * Retry the failed request WITHOUT inserting another duplicate user message.
     */
    fun retryLast() {
        val convId = _currentConversation.value?.id ?: return
        if (_isGenerating.value || isSubmitting) return

        aiVoiceSpeaker.stop()
        isSubmitting = true
        viewModelScope.launch {
            _isGenerating.value = true
            _errorState.value = null

            try {
                aiRepository.retryMessage(convId).collect {
                    _errorState.value = null
                }
                _responseCompletedEvent.tryEmit(Unit)
            } catch (e: Exception) {
                mapAndSetError(e)
            } finally {
                _isGenerating.value = false
                isSubmitting = false
            }
        }
    }

    private fun mapAndSetError(e: Throwable) {
        _errorState.value = when (e) {
            is AiOfflineException ->
                AiErrorState.Offline(message = e.message ?: "No internet connection.")
            is AiTlsException ->
                AiErrorState.TlsError(message = e.message ?: "Secure HTTPS connection could not be established.")
            is AiBackendDnsException ->
                AiErrorState.BackendUnreachable(title = "DNS Error", message = e.message ?: "Can't resolve server hostname.")
            is AiBackendUnreachableException ->
                AiErrorState.BackendUnreachable(title = "Server Unreachable", message = e.message ?: "Unable to connect to the BibleNova AI server. Please tap Retry.")
            is AiNetworkException ->
                AiErrorState.BackendUnreachable(title = "Network Error", message = e.message ?: "Network request failed.")
            is AiServerException ->
                AiErrorState.ServerError(message = e.message ?: "Server error (HTTP 500).")
            is AiBackendNotConfiguredException ->
                AiErrorState.Configuration(message = e.message ?: "Production backend URL is not configured.")
            is AiConfigurationException ->
                AiErrorState.Configuration(message = e.message ?: "Bible AI configuration is incomplete.")
            is AiAppCheckException ->
                AiErrorState.AppCheckFailed(message = e.message ?: "App integrity verification failed. Please try again.")
            is AiTimeoutException ->
                AiErrorState.Timeout(message = e.message ?: "Server timeout.")
            is AiRateLimitException ->
                AiErrorState.RateLimit(message = e.message ?: "Rate limit hit. Wait a moment.")
            is AiAuthenticationException ->
                AiErrorState.Authentication(message = e.message ?: "Bible AI authentication needs attention.")
            is AiPermissionException ->
                AiErrorState.Authentication(message = e.message ?: "Bible AI service access is restricted.")
            is AiProviderException, is AiServiceException ->
                AiErrorState.ProviderError(message = e.message ?: "AI keys overloaded or provider down.")
            is AiModelException ->
                AiErrorState.ProviderError(message = e.message ?: "AI model unavailable.")
            is AiSafetyBlockedException ->
                AiErrorState.SafetyBlocked(message = e.message ?: "This question was filtered by safety policies.")
            is AiResponseException ->
                AiErrorState.ResponseError(message = e.message ?: "Bible AI returned an unexpected response.")
            else ->
                AiErrorState.Unknown(message = e.message ?: "Unknown error: ${e.javaClass.simpleName}")
        }
    }

    fun clearError() {
        _errorState.value = null
    }

    fun resetConversation() {
        aiVoiceSpeaker.stop()
        _currentConversation.value = null
        _messages.value = emptyList()
        _errorState.value = null
        _activeVerseContext.value = null
    }

    fun deleteCurrentConversation() {
        val convId = _currentConversation.value?.id
        if (convId != null) {
            viewModelScope.launch {
                aiRepository.deleteConversation(convId)
                resetConversation()
            }
        } else {
            resetConversation()
        }
    }

    fun speakAiResponse(messageId: String, content: String) {
        aiVoiceSpeaker.speakResponse(messageId, content)
    }

    fun pauseAiSpeech() {
        aiVoiceSpeaker.pause()
    }

    fun resumeAiSpeech() {
        aiVoiceSpeaker.resume()
    }

    fun stopAiSpeech() {
        aiVoiceSpeaker.stop()
    }

    fun clearVoiceError() {
        aiVoiceSpeaker.clearError()
    }

    override fun onCleared() {
        super.onCleared()
        aiVoiceSpeaker.release()
    }
}

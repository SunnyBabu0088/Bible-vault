package com.biblevault.app.feature.stories

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.core.auth.AuthState
import com.biblevault.app.core.billing.SubscriptionEntitlementManager
import com.biblevault.app.core.offline.OfflineBibleQueryNormalizer
import com.biblevault.app.core.privacy.AgePolicyState
import com.biblevault.app.core.stories.StoryEntry
import com.biblevault.app.core.stories.StoryIllustrations
import com.biblevault.app.core.stories.StoryMatcher
import com.biblevault.app.core.stories.StoryOutputFormat
import com.biblevault.app.core.stories.StoryProgress
import com.biblevault.app.core.stories.StoryQuotaStatus
import com.biblevault.app.core.stories.StoryReadingMode
import com.biblevault.app.core.stories.StoryRepository
import com.biblevault.app.core.stories.StoryRouteResult
import com.biblevault.app.core.stories.StoryVoiceReader
import com.biblevault.app.core.stories.StoryVoiceState
import com.biblevault.app.data.local.dao.StoryChatDao
import com.biblevault.app.data.local.entity.StoryChatMessageEntity
import com.biblevault.app.data.local.entity.StoryConversationEntity
import com.biblevault.app.feature.bible.voice.BibleVoiceReader
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class StoryChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val text: String = "",
    val story: StoryEntry? = null,
    val illustrationAsset: String? = null,
    val format: StoryOutputFormat = StoryOutputFormat.FULL,
    val language: String = "en",
    val narratorCount: Int? = null,
    val isUnlocked: Boolean = false,
    val clarificationOptions: List<StoryEntry> = emptyList(),
    val sourceLabel: String = "Bible Story",
    val createdAtMs: Long = System.currentTimeMillis()
)

@HiltViewModel
class StoriesViewModel @Inject constructor(
    private val repository: StoryRepository,
    val voiceReader: StoryVoiceReader,
    private val bibleVoiceReader: BibleVoiceReader,
    private val entitlementManager: SubscriptionEntitlementManager,
    private val storyChatDao: StoryChatDao,
    private val authRepository: AuthRepository,
    private val gson: Gson
) : ViewModel() {

    private val stringListType = object : TypeToken<List<String>>() {}.type

    private val _allStories = MutableStateFlow<List<StoryEntry>>(emptyList())
    val allStories: StateFlow<List<StoryEntry>> = _allStories.asStateFlow()

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _selectedLanguage = MutableStateFlow("en")
    val selectedLanguage: StateFlow<String> = _selectedLanguage.asStateFlow()

    private val _lastNarratorCount = MutableStateFlow(2)
    val lastNarratorCount: StateFlow<Int> = _lastNarratorCount.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    // Account-scoped persistent Stories conversations (separate from Ask AI!)
    private val _conversations = MutableStateFlow<List<StoryConversationEntity>>(emptyList())
    val conversations: StateFlow<List<StoryConversationEntity>> = _conversations.asStateFlow()

    private val _currentConversationId = MutableStateFlow<String?>(null)
    val currentConversationId: StateFlow<String?> = _currentConversationId.asStateFlow()

    // Conversational Bible Stories message stream — starts completely empty until user sends or opens history
    private val _messages = MutableStateFlow<List<StoryChatMessage>>(emptyList())
    val messages: StateFlow<List<StoryChatMessage>> = _messages.asStateFlow()

    private val _activeStoryId = MutableStateFlow<String?>(null)
    val activeStoryId: StateFlow<String?> = _activeStoryId.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _pendingUnlockStory = MutableStateFlow<StoryEntry?>(null)
    val pendingUnlockStory: StateFlow<StoryEntry?> = _pendingUnlockStory.asStateFlow()

    private val _isVerifyingReward = MutableStateFlow(false)
    val isVerifyingReward: StateFlow<Boolean> = _isVerifyingReward.asStateFlow()

    val quota: StateFlow<StoryQuotaStatus> = repository.quota
    val unlockedIds: StateFlow<Set<String>> = repository.unlockedIds
    val bookmarkedIds: StateFlow<Set<String>> = repository.bookmarkedIds
    val progressList: StateFlow<List<StoryProgress>> = repository.progressList
    val isProActive: StateFlow<Boolean> = entitlementManager.isProActive
    val voiceState: StateFlow<StoryVoiceState> = voiceReader.state

    private var conversationsJob: Job? = null
    private var observedUid: String? = null

    init {
        voiceReader.onBeforeStart = {
            try { bibleVoiceReader.stop() } catch (_: Exception) {}
        }
        viewModelScope.launch {
            _allStories.value = repository.loadAllStories()
            _isLoading.value = false
            observeAccountHistory(currentOwnerUid())
            repository.syncEntitlementsFromServer()
        }
        viewModelScope.launch {
            authRepository.authState.collect { state ->
                val nextUid = when (state) {
                    is AuthState.Authenticated -> state.user.uid
                    is AuthState.SignedOut -> GUEST_UID
                    is AuthState.Initializing -> return@collect
                }
                if (observedUid != null && observedUid != nextUid) {
                    voiceReader.stop()
                    _currentConversationId.value = null
                    _messages.value = emptyList()
                    _activeStoryId.value = null
                    _pendingUnlockStory.value = null
                }
                if (observedUid != nextUid) {
                    observeAccountHistory(nextUid)
                    repository.refreshLocalAccountState()
                    if (nextUid != GUEST_UID) {
                        repository.syncEntitlementsFromServer()
                    }
                }
            }
        }
    }

    private fun currentOwnerUid(): String = authRepository.currentUser?.uid ?: GUEST_UID

    private fun observeAccountHistory(uid: String) {
        observedUid = uid
        conversationsJob?.cancel()
        conversationsJob = viewModelScope.launch {
            storyChatDao.getConversationsForUser(uid).collect { list ->
                _conversations.value = list
            }
        }
    }

    fun setLanguage(lang: String) {
        val next = if (lang == "te") "te" else "en"
        _selectedLanguage.value = next
        val convId = _currentConversationId.value
        if (convId != null) {
            val uid = currentOwnerUid()
            viewModelScope.launch {
                storyChatDao.updateConversationMeta(
                    id = convId,
                    ownerUid = uid,
                    language = next,
                    narratorCount = _lastNarratorCount.value,
                    activeStoryId = _activeStoryId.value,
                    updatedAt = System.currentTimeMillis()
                )
            }
        }
    }

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun resetConversation() {
        voiceReader.stop()
        _currentConversationId.value = null
        _messages.value = emptyList()
        _activeStoryId.value = null
        _pendingUnlockStory.value = null
    }

    fun openConversation(conversationId: String) {
        val uid = currentOwnerUid()
        voiceReader.stop()
        viewModelScope.launch {
            val conv = storyChatDao.getConversationByIdForUser(conversationId, uid) ?: return@launch
            val rows = storyChatDao.getMessagesForConversationForUser(conversationId, uid)
            val storiesById = _allStories.value.associateBy { it.id }

            _currentConversationId.value = conv.id
            _selectedLanguage.value = conv.language
            _lastNarratorCount.value = conv.narratorCount.coerceIn(1, 10)
            _activeStoryId.value = conv.activeStoryId
            // Reopening history NEVER requires another ad — preserve unlocked state from DB OR active entitlement
            _messages.value = rows.map { row ->
                val story = row.storyId?.let { storiesById[it] }
                val clarIds: List<String> = try {
                    gson.fromJson(row.clarificationIdsJson, stringListType) ?: emptyList()
                } catch (_: Exception) {
                    emptyList()
                }
                val unlocked = row.isUnlocked || (row.storyId != null && repository.isStoryUnlockedForCurrentUser(row.storyId))
                StoryChatMessage(
                    id = row.id,
                    role = row.role,
                    text = row.text,
                    story = story,
                    illustrationAsset = row.illustrationAsset,
                    format = try { StoryOutputFormat.valueOf(row.format) } catch (_: Exception) { StoryOutputFormat.FULL },
                    language = row.language,
                    narratorCount = row.narratorCount,
                    isUnlocked = unlocked,
                    clarificationOptions = clarIds.mapNotNull { storiesById[it] },
                    sourceLabel = row.sourceLabel,
                    createdAtMs = row.createdAt
                )
            }
        }
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        val trimmed = newTitle.trim().take(60)
        if (trimmed.isBlank()) return
        val uid = currentOwnerUid()
        viewModelScope.launch {
            storyChatDao.renameConversation(conversationId, uid, trimmed, System.currentTimeMillis())
        }
    }

    fun deleteConversation(conversationId: String) {
        val uid = currentOwnerUid()
        viewModelScope.launch {
            storyChatDao.deleteMessagesForConversationForUser(conversationId, uid)
            storyChatDao.deleteConversationForUser(conversationId, uid)
            if (_currentConversationId.value == conversationId) {
                resetConversation()
            }
        }
    }

    private suspend fun ensureConversation(initialTitle: String): String {
        _currentConversationId.value?.let { return it }
        val uid = currentOwnerUid()
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val conv = StoryConversationEntity(
            id = id,
            ownerUid = uid,
            title = initialTitle.trim().take(48).ifBlank { "Bible Story" },
            language = _selectedLanguage.value,
            narratorCount = _lastNarratorCount.value,
            activeStoryId = _activeStoryId.value,
            createdAt = now,
            updatedAt = now
        )
        storyChatDao.insertConversation(conv)
        _currentConversationId.value = id
        return id
    }

    private fun persistMessage(initialTitle: String, msg: StoryChatMessage) {
        viewModelScope.launch {
            val uid = currentOwnerUid()
            val convId = ensureConversation(initialTitle)
            storyChatDao.insertMessage(
                StoryChatMessageEntity(
                    id = msg.id,
                    conversationId = convId,
                    role = msg.role,
                    text = msg.text,
                    storyId = msg.story?.id,
                    illustrationAsset = msg.illustrationAsset,
                    format = msg.format.name,
                    language = msg.language,
                    narratorCount = msg.narratorCount,
                    isUnlocked = msg.isUnlocked,
                    sourceLabel = msg.sourceLabel,
                    clarificationIdsJson = gson.toJson(msg.clarificationOptions.map { it.id }),
                    createdAt = msg.createdAtMs
                )
            )
            storyChatDao.updateConversationMeta(
                id = convId,
                ownerUid = uid,
                language = _selectedLanguage.value,
                narratorCount = _lastNarratorCount.value,
                activeStoryId = _activeStoryId.value,
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    fun isUnlocked(storyId: String): Boolean = repository.isStoryUnlockedForCurrentUser(storyId)

    fun canUpgrade(): Boolean = !entitlementManager.isProActive.value && AgePolicyState.currentPolicy.allowSubscriptionPurchases

    fun toggleBookmark(storyId: String) {
        viewModelScope.launch {
            repository.toggleBookmark(storyId)
        }
    }

    fun saveProgress(storyId: String, mode: StoryReadingMode, paragraphIndex: Int, completed: Boolean = false) {
        viewModelScope.launch {
            repository.saveProgress(
                StoryProgress(
                    storyId = storyId,
                    lastMode = mode.name,
                    paragraphIndex = paragraphIndex,
                    lastReadAtMs = System.currentTimeMillis(),
                    completed = completed
                )
            )
        }
    }

    /**
     * Retrieves ONLY the requested story from the local 117 bilingual stories database.
     * ZERO external AI API calls are ever made here.
     */
    fun sendStoryMessage(rawInput: String): Boolean {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return false

        val userMsg = StoryChatMessage(role = "user", text = trimmed)
        _messages.value = _messages.value + userMsg
        persistMessage(trimmed, userMsg)

        if (OfflineBibleQueryNormalizer.isCrisisQuery(trimmed)) {
            val supportMsg = StoryChatMessage(
                role = "assistant",
                text = "If you are going through a difficult time or feeling overwhelmed, please reach out to someone you trust or a local support helpline. You are not alone.",
                sourceLabel = "BibleNova Support"
            )
            _messages.value = _messages.value + supportMsg
            persistMessage(trimmed, supportMsg)
            return true
        }

        val currentStories = _allStories.value
        val fallbackLang = if (trimmed.any { it in '\u0C00'..'\u0C7F' }) "te" else _selectedLanguage.value

        var route = StoryMatcher.route(
            query = trimmed,
            stories = currentStories,
            activeStoryId = _activeStoryId.value,
            preferredLanguage = fallbackLang
        )

        // Inside the dedicated Stories chat, allow direct story names like "Noah's Ark" or "Prodigal Son"
        if (route is StoryRouteResult.NotAStoryRequest) {
            route = StoryMatcher.route(
                query = "$trimmed story",
                stories = currentStories,
                activeStoryId = _activeStoryId.value,
                preferredLanguage = fallbackLang
            )
        }

        when (route) {
            is StoryRouteResult.Matched -> {
                val story = route.story
                val spec = route.spec
                _activeStoryId.value = story.id
                _selectedLanguage.value = spec.language
                spec.narratorCount?.let { _lastNarratorCount.value = it.coerceIn(1, 10) }
                val unlocked = repository.isStoryUnlockedForCurrentUser(story.id)
                val assistantMsg = StoryChatMessage(
                    role = "assistant",
                    story = story,
                    illustrationAsset = StoryIllustrations.assetKeyFor(story.id),
                    format = spec.format,
                    language = spec.language,
                    narratorCount = spec.narratorCount ?: if (spec.format == StoryOutputFormat.NARRATOR) _lastNarratorCount.value else null,
                    isUnlocked = unlocked,
                    sourceLabel = "Bible Story"
                )
                _messages.value = _messages.value + assistantMsg
                persistMessage(story.localized(spec.language).title, assistantMsg)

                if (unlocked) {
                    val mode = when (spec.format) {
                        StoryOutputFormat.NARRATOR -> StoryReadingMode.NARRATOR
                        StoryOutputFormat.DRAMA -> StoryReadingMode.DRAMA
                        StoryOutputFormat.QUIZ -> StoryReadingMode.QUIZ
                        StoryOutputFormat.LISTEN -> StoryReadingMode.LISTEN
                        else -> StoryReadingMode.SIMPLE
                    }
                    saveProgress(story.id, mode, 0, completed = false)
                    if (spec.format == StoryOutputFormat.LISTEN) {
                        speakStory(story, spec.language, spec.format, assistantMsg.narratorCount)
                    }
                }
            }

            is StoryRouteResult.ClarificationNeeded -> {
                val lang = route.spec.language
                val msgText = if (lang == "te") {
                    "మీరు ఏ బైబిల్ కథను చదవాలనుకుంటున్నారు?"
                } else {
                    "Which Bible story did you mean?"
                }
                val clarMsg = StoryChatMessage(
                    role = "assistant",
                    text = msgText,
                    language = lang,
                    clarificationOptions = route.options.take(3),
                    sourceLabel = "Clarification"
                )
                _messages.value = _messages.value + clarMsg
                persistMessage(trimmed, clarMsg)
            }

            is StoryRouteResult.NoStoryFound, StoryRouteResult.NotAStoryRequest -> {
                val msgText = if (currentStories.isEmpty()) {
                    if (fallbackLang == "te") {
                        "బైబిల్ కథలు ప్రస్తుతం సమీక్షలో ఉన్నాయి. త్వరలో అందుబాటులోకి వస్తాయి."
                    } else {
                        "Bible Stories are currently being reviewed and will appear here soon."
                    }
                } else {
                    if (fallbackLang == "te") {
                        "ఆ కథ స్థానిక బైబిల్ కథల డేటాబేస్‌లో దొరకలేదు. దయచేసి కథ పేరు, పాత్ర లేదా ఘటన పేరుతో మళ్ళీ అడగండి."
                    } else {
                        "I couldn't find that story in the local Bible Stories database. Please ask using a story title, Bible character, or event name."
                    }
                }
                val missMsg = StoryChatMessage(
                    role = "assistant",
                    text = msgText,
                    language = fallbackLang,
                    sourceLabel = "Clarification"
                )
                _messages.value = _messages.value + missMsg
                persistMessage(trimmed, missMsg)
            }
        }
        return true
    }

    fun selectClarificationStory(story: StoryEntry) {
        val lang = _selectedLanguage.value
        _activeStoryId.value = story.id
        val unlocked = repository.isStoryUnlockedForCurrentUser(story.id)
        val msg = StoryChatMessage(
            role = "assistant",
            story = story,
            illustrationAsset = StoryIllustrations.assetKeyFor(story.id),
            format = StoryOutputFormat.FULL,
            language = lang,
            isUnlocked = unlocked,
            sourceLabel = "Bible Story"
        )
        _messages.value = _messages.value + msg
        persistMessage(story.localized(lang).title, msg)
    }

    fun speakStory(story: StoryEntry, language: String, format: StoryOutputFormat, narratorCount: Int?) {
        val content = story.localized(language)
        val lines = when (format) {
            StoryOutputFormat.SHORT -> listOf(content.title, content.shortStory, content.moral)
            StoryOutputFormat.MORAL -> listOf(content.title, content.moral, content.lifeApplication)
            StoryOutputFormat.PRAYER -> listOf(content.title, content.prayer)
            StoryOutputFormat.NARRATOR -> buildList {
                add(content.title)
                story.distributeNarrators(language, narratorCount ?: _lastNarratorCount.value).forEach { (num, para) ->
                    add("Narrator $num. $para")
                }
            }
            StoryOutputFormat.DRAMA -> buildList {
                add(content.title)
                content.scenes.forEach { sc ->
                    add(sc.title)
                    add(sc.narration)
                    sc.dialogues.forEach { d -> add("${d.speaker}. ${d.line}") }
                }
            }
            else -> buildList {
                add(content.title)
                addAll(content.narratorParagraphs)
                add(content.moral)
                add(content.prayer)
            }
        }.filter { it.isNotBlank() }
        voiceReader.play(lines, language)
    }

    fun requestStoryOpen(story: StoryEntry, onOpen: (String) -> Unit) {
        if (repository.isStoryUnlockedForCurrentUser(story.id)) {
            onOpen(story.id)
        } else if (repository.canRequestRewardedUnlock()) {
            _pendingUnlockStory.value = story
        } else {
            _statusMessage.value = "Please sign in with an eligible account to unlock this story."
        }
    }

    fun requestStoryUnlock(story: StoryEntry) {
        if (repository.isStoryUnlockedForCurrentUser(story.id)) {
            markStoryUnlockedInMessages(story.id)
        } else if (repository.canRequestRewardedUnlock()) {
            _pendingUnlockStory.value = story
        } else {
            _statusMessage.value = "Please sign in with an eligible account to unlock this story."
        }
    }

    fun dismissUnlockDialog() {
        _pendingUnlockStory.value = null
    }

    private fun markStoryUnlockedInMessages(storyId: String) {
        _messages.value = _messages.value.map { msg ->
            if (msg.story?.id == storyId) msg.copy(isUnlocked = true) else msg
        }
        val uid = currentOwnerUid()
        viewModelScope.launch {
            storyChatDao.markStoryUnlockedForUser(uid, storyId)
        }
    }

    fun confirmWatchAdAndUnlock(activity: Activity?, story: StoryEntry, onUnlocked: ((String) -> Unit)? = null) {
        _pendingUnlockStory.value = null
        if (activity == null) {
            _statusMessage.value = "Unable to show reward right now. Please try again."
            return
        }
        viewModelScope.launch {
            val intentRes = repository.createRewardIntent(story.id)
            if (!intentRes.ok) {
                _statusMessage.value = intentRes.message ?: "Unable to unlock story right now."
                return@launch
            }
            if (intentRes.alreadyUnlocked || !intentRes.adRequired) {
                markStoryUnlockedInMessages(story.id)
                onUnlocked?.invoke(story.id)
                return@launch
            }
            val nonce = intentRes.rewardNonce ?: return@launch
            val uid = intentRes.userId ?: return@launch

            AdManager.showRewardedAdForAiAnswer(
                activity = activity,
                onRewardEarned = {
                    viewModelScope.launch {
                        _isVerifyingReward.value = true
                        var verified = false
                        repeat(6) {
                            if (!verified) {
                                verified = repository.pollAndCommitRewardVerification(nonce, story.id)
                                if (!verified) delay(1500L)
                            }
                        }
                        _isVerifyingReward.value = false
                        if (verified) {
                            markStoryUnlockedInMessages(story.id)
                            onUnlocked?.invoke(story.id)
                        } else {
                            _statusMessage.value = "Reward verification is taking longer than expected. Please check back in a moment — no extra ad needed."
                        }
                    }
                },
                onAdUnavailable = {
                    viewModelScope.launch {
                        repository.releaseRewardIntent(nonce)
                        _statusMessage.value = "Ad unavailable right now. Please try again later."
                    }
                },
                onDismissedWithoutReward = {
                    viewModelScope.launch {
                        repository.releaseRewardIntent(nonce)
                        _statusMessage.value = "Story unlock cancelled. No daily unlock was used."
                    }
                },
                ssvUserId = uid,
                ssvCustomData = nonce
            )
        }
    }

    override fun onCleared() {
        voiceReader.stop()
        super.onCleared()
    }

    companion object {
        const val GUEST_UID = "guest_local"
    }
}

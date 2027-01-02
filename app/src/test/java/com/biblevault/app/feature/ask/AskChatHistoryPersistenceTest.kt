package com.biblevault.app.feature.ask

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.core.auth.AuthResult
import com.biblevault.app.core.auth.AuthState
import com.biblevault.app.core.auth.AuthUser
import com.biblevault.app.core.billing.SubscriptionEntitlementManager
import com.biblevault.app.core.network.ApiConfiguration
import com.biblevault.app.core.network.NetworkHelper
import com.biblevault.app.data.local.dao.AiDao
import com.biblevault.app.data.local.dao.BookmarkDao
import com.biblevault.app.data.local.dao.HighlightDao
import com.biblevault.app.data.local.dao.NoteDao
import com.biblevault.app.data.local.entity.AiConversationEntity
import com.biblevault.app.data.local.entity.AiMessageEntity
import com.biblevault.app.data.local.entity.BookmarkEntity
import com.biblevault.app.data.local.entity.HighlightEntity
import com.biblevault.app.data.local.entity.NoteEntity
import com.biblevault.app.data.preferences.UserPreferencesRepository
import com.biblevault.app.data.remote.AccountDeletionResponseDto
import com.biblevault.app.data.remote.AiApiService
import com.biblevault.app.data.remote.AiChatRequestDto
import com.biblevault.app.data.remote.AiChatResponseDto
import com.biblevault.app.data.remote.AiQuotaRequestDto
import com.biblevault.app.data.remote.AiQuotaResponseDto
import com.biblevault.app.data.remote.BillingVerificationRequestDto
import com.biblevault.app.data.remote.BillingVerificationResponseDto
import com.biblevault.app.data.remote.RewardIntentRequestDto
import com.biblevault.app.data.remote.RewardIntentResponseDto
import com.biblevault.app.data.remote.RewardStatusResponseDto
import com.biblevault.app.data.repository.RealAiRepositoryImpl
import com.biblevault.app.data.repository.UserDataRepository
import com.biblevault.app.domain.model.AiAuthenticationException
import com.biblevault.app.feature.ask.voice.AiVoiceSpeaker
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.Response

private class FakeHistoryAuthRepository(
    initialUser: AuthUser? = null
) : AuthRepository {
    private val _authState = MutableStateFlow<AuthState>(
        if (initialUser != null) AuthState.Authenticated(initialUser) else AuthState.SignedOut
    )
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()
    override val currentUser: AuthUser?
        get() = (_authState.value as? AuthState.Authenticated)?.user

    fun setUser(user: AuthUser) {
        _authState.value = AuthState.Authenticated(user)
    }

    override suspend fun signOut(): AuthResult<Unit> {
        _authState.value = AuthState.SignedOut
        return AuthResult.Success(Unit)
    }

    override suspend fun signInWithEmail(email: String, password: String) = error("unused")
    override suspend fun registerWithEmail(displayName: String, email: String, password: String) = error("unused")
    override suspend fun signInWithGoogleIdToken(idToken: String) = error("unused")
    override suspend fun linkGoogleIdToken(idToken: String) = error("unused")
    override suspend fun linkEmailPassword(email: String, password: String) = error("unused")
    override suspend fun linkEmailPasswordWithGoogleReauth(email: String, password: String, googleIdToken: String) = error("unused")
    override suspend fun sendEmailVerification() = error("unused")
    override suspend fun reloadUser() = error("unused")
    override suspend fun sendPasswordResetEmail(email: String) = error("unused")
    override suspend fun getIdToken(forceRefresh: Boolean): String? = currentUser?.uid
    override suspend fun deleteCurrentAccount() = error("unused")
    override suspend fun deleteAccountWithPassword(password: String) = error("unused")
    override suspend fun deleteAccountWithGoogleIdToken(idToken: String) = error("unused")
}

private class InMemoryAiDao : AiDao {
    private val conversationsFlow = MutableStateFlow<List<AiConversationEntity>>(emptyList())
    private val messagesFlow = MutableStateFlow<List<AiMessageEntity>>(emptyList())

    val rawConversations: List<AiConversationEntity> get() = conversationsFlow.value
    val rawMessages: List<AiMessageEntity> get() = messagesFlow.value

    override fun getAllConversations(): Flow<List<AiConversationEntity>> =
        conversationsFlow.map { list -> list.sortedByDescending { it.updatedAt } }

    override fun getConversationsForUser(ownerUid: String): Flow<List<AiConversationEntity>> =
        conversationsFlow.map { list ->
            list.filter { it.ownerUid == ownerUid }.sortedByDescending { it.updatedAt }
        }

    override suspend fun getConversationByIdForUser(id: String, ownerUid: String): AiConversationEntity? =
        conversationsFlow.value.firstOrNull { it.id == id && it.ownerUid == ownerUid }

    override suspend fun updateConversationUpdatedAt(id: String, ownerUid: String, updatedAt: Long) {
        conversationsFlow.value = conversationsFlow.value.map {
            if (it.id == id && it.ownerUid == ownerUid) it.copy(updatedAt = updatedAt) else it
        }
    }

    override suspend fun insertConversation(conversation: AiConversationEntity) {
        conversationsFlow.value = conversationsFlow.value.filterNot { it.id == conversation.id } + conversation
    }

    override suspend fun deleteConversation(id: String) {
        conversationsFlow.value = conversationsFlow.value.filterNot { it.id == id }
    }

    override suspend fun deleteConversationForUser(id: String, ownerUid: String) {
        conversationsFlow.value = conversationsFlow.value.filterNot {
            it.id == id && it.ownerUid == ownerUid
        }
    }

    override suspend fun deleteConversationsForUser(ownerUid: String) {
        conversationsFlow.value = conversationsFlow.value.filterNot { it.ownerUid == ownerUid }
    }

    override fun getMessagesForConversation(conversationId: String): Flow<List<AiMessageEntity>> =
        messagesFlow.map { list ->
            list.filter { it.conversationId == conversationId }.sortedBy { it.createdAt }
        }

    override fun getMessagesForConversationForUser(
        conversationId: String,
        ownerUid: String
    ): Flow<List<AiMessageEntity>> =
        messagesFlow.map { list ->
            val owned = conversationsFlow.value.any { it.id == conversationId && it.ownerUid == ownerUid }
            if (!owned) emptyList()
            else list.filter { it.conversationId == conversationId }.sortedBy { it.createdAt }
        }

    override suspend fun insertMessage(message: AiMessageEntity) {
        messagesFlow.value = messagesFlow.value.filterNot { it.id == message.id } + message
    }

    override suspend fun insertMessageIgnore(message: AiMessageEntity): Long {
        if (messagesFlow.value.any { it.id == message.id }) return -1L
        messagesFlow.value = messagesFlow.value + message
        return 1L
    }

    override suspend fun insertMessages(messages: List<AiMessageEntity>) {
        messages.forEach { insertMessage(it) }
    }

    override suspend fun getMessageById(id: String): AiMessageEntity? =
        messagesFlow.value.firstOrNull { it.id == id }

    override suspend fun getLastUserMessage(conversationId: String): AiMessageEntity? =
        messagesFlow.value.filter { it.conversationId == conversationId && it.role == "user" }
            .maxByOrNull { it.createdAt }

    override suspend fun getLastUserMessageForUser(conversationId: String, ownerUid: String): AiMessageEntity? {
        val owned = conversationsFlow.value.any { it.id == conversationId && it.ownerUid == ownerUid }
        if (!owned) return null
        return getLastUserMessage(conversationId)
    }

    override suspend fun getRecentMessages(conversationId: String, limit: Int): List<AiMessageEntity> =
        messagesFlow.value.filter { it.conversationId == conversationId }
            .sortedByDescending { it.createdAt }
            .take(limit)

    override suspend fun getRecentMessagesForUser(
        conversationId: String,
        ownerUid: String,
        limit: Int
    ): List<AiMessageEntity> {
        val owned = conversationsFlow.value.any { it.id == conversationId && it.ownerUid == ownerUid }
        if (!owned) return emptyList()
        return getRecentMessages(conversationId, limit)
    }

    override suspend fun deleteMessagesForConversation(conversationId: String) {
        messagesFlow.value = messagesFlow.value.filterNot { it.conversationId == conversationId }
    }

    override suspend fun deleteMessagesForConversationForUser(conversationId: String, ownerUid: String) {
        val owned = conversationsFlow.value.any { it.id == conversationId && it.ownerUid == ownerUid }
        if (owned) deleteMessagesForConversation(conversationId)
    }

    override suspend fun deleteMessagesForUser(ownerUid: String) {
        val ownedIds = conversationsFlow.value.filter { it.ownerUid == ownerUid }.map { it.id }.toSet()
        messagesFlow.value = messagesFlow.value.filterNot { it.conversationId in ownedIds }
    }

    override suspend fun deleteAllMessages() {
        messagesFlow.value = emptyList()
    }

    override suspend fun deleteAllConversations() {
        conversationsFlow.value = emptyList()
    }
}

private class InMemoryPreferencesDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state.asStateFlow()
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        val updated = transform(state.value)
        state.value = updated
        return updated
    }
}

private class UnusedAiApiService : AiApiService {
    override suspend fun checkHealth(): Response<Map<String, Any>> = error("unused")
    override suspend fun sendMessage(request: AiChatRequestDto): Response<AiChatResponseDto> = error("unused")
    override suspend fun fetchDailyQuota(request: AiQuotaRequestDto): Response<AiQuotaResponseDto> = error("unused")
    override suspend fun createRewardIntent(request: RewardIntentRequestDto): Response<RewardIntentResponseDto> = error("unused")
    override suspend fun getRewardStatus(nonce: String): Response<RewardStatusResponseDto> = error("unused")
    override suspend fun verifySubscription(request: BillingVerificationRequestDto): Response<BillingVerificationResponseDto> = error("unused")
    override suspend fun deleteAccount(): Response<AccountDeletionResponseDto> = error("unused")
    override suspend fun submitAiReport(request: com.biblevault.app.data.remote.AiReportRequestDto) = error("unused")
    override suspend fun fetchAgePolicy(): Response<com.biblevault.app.data.remote.AgePolicyResponseDto> = error("unused")
    override suspend fun declareAgeBand(request: com.biblevault.app.data.remote.AgePolicyDeclareRequestDto): Response<com.biblevault.app.data.remote.AgePolicyResponseDto> = error("unused")
    override suspend fun submitAgeCorrectionRequest(request: com.biblevault.app.data.remote.AgeCorrectionRequestDto): Response<com.biblevault.app.data.remote.AgeCorrectionResponseDto> = error("unused")
    override suspend fun fetchAgeVerificationProviders(): Response<com.biblevault.app.data.remote.AgePolicyProvidersResponseDto> = error("unused")
    override suspend fun createAgeKeyChallenge(request: Map<String, String>): Response<com.biblevault.app.data.remote.AgeKeyChallengeResponseDto> = error("unused")
    override suspend fun verifyAgeKeyAssertion(request: Map<String, String>): Response<com.biblevault.app.data.remote.AgeKeyVerifyResponseDto> = error("unused")
    override suspend fun fetchStoryQuota(): Response<com.biblevault.app.data.remote.StoryQuotaResponseDto> = error("unused")
    override suspend fun fetchStoryEntitlements(): Response<com.biblevault.app.data.remote.StoryEntitlementsResponseDto> = error("unused")
    override suspend fun createStoryRewardIntent(request: com.biblevault.app.data.remote.StoryRewardIntentRequestDto): Response<com.biblevault.app.data.remote.StoryRewardIntentResponseDto> = error("unused")
    override suspend fun releaseStoryRewardIntent(request: com.biblevault.app.data.remote.StoryReleaseIntentRequestDto): Response<Map<String, Any>> = error("unused")
    override suspend fun getStoryRewardStatus(nonce: String): Response<com.biblevault.app.data.remote.StoryRewardStatusResponseDto> = error("unused")
    override suspend fun fetchLocalAnswerEntitlements(): Response<com.biblevault.app.data.remote.LocalAnswerEntitlementsResponseDto> = error("unused")
    override suspend fun createLocalAnswerRewardIntent(request: com.biblevault.app.data.remote.LocalAnswerRewardIntentRequestDto): Response<com.biblevault.app.data.remote.LocalAnswerRewardIntentResponseDto> = error("unused")
    override suspend fun releaseLocalAnswerRewardIntent(request: com.biblevault.app.data.remote.LocalAnswerReleaseIntentRequestDto): Response<Map<String, Any>> = error("unused")
    override suspend fun getLocalAnswerRewardStatus(nonce: String): Response<com.biblevault.app.data.remote.LocalAnswerRewardStatusResponseDto> = error("unused")
}

private class NoOpBookmarkDao : BookmarkDao {
    override suspend fun insertBookmark(bookmark: BookmarkEntity) = Unit
    override suspend fun insertBookmarks(bookmarks: List<BookmarkEntity>) = Unit
    override suspend fun getAllBookmarksList(): List<BookmarkEntity> = emptyList()
    override suspend fun deleteBookmark(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String) = Unit
    override suspend fun deleteBookmarkById(id: Long) = Unit
    override fun getAllBookmarks(): Flow<List<BookmarkEntity>> = flowOf(emptyList())
    override suspend fun getBookmark(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String): BookmarkEntity? = null
    override fun getBookmarksForTranslation(translationId: String): Flow<List<BookmarkEntity>> = flowOf(emptyList())
    override suspend fun getBookmarksListForTranslation(translationId: String): List<BookmarkEntity> = emptyList()
    override suspend fun updateBookmarkReference(id: Long, chapterNumber: Int, verseNumber: Int) = Unit
    override suspend fun deleteAllBookmarks() = Unit
}

private class NoOpNoteDao : NoteDao {
    override suspend fun insertNote(note: NoteEntity) = Unit
    override suspend fun insertNotes(notes: List<NoteEntity>) = Unit
    override suspend fun getAllNotesList(): List<NoteEntity> = emptyList()
    override suspend fun getNotesListForTranslation(translationId: String): List<NoteEntity> = emptyList()
    override suspend fun updateNoteReference(id: Long, chapterNumber: Int, verseNumber: Int) = Unit
    override suspend fun updateNote(note: NoteEntity) = Unit
    override suspend fun deleteNoteById(id: Long) = Unit
    override fun getAllNotes(): Flow<List<NoteEntity>> = flowOf(emptyList())
    override fun getNotesForVerse(bookId: String, chapterNumber: Int, verseNumber: Int, translationId: String): Flow<List<NoteEntity>> = flowOf(emptyList())
    override fun getNotesForVerseAllTranslations(bookId: String, chapterNumber: Int, verseNumber: Int): Flow<List<NoteEntity>> = flowOf(emptyList())
    override suspend fun deleteAllNotes() = Unit
}

private class NoOpHighlightDao : HighlightDao {
    override fun getAllHighlights(): Flow<List<HighlightEntity>> = flowOf(emptyList())
    override suspend fun getHighlight(bookId: String, chapter: Int, verse: Int): HighlightEntity? = null
    override suspend fun insertHighlight(highlight: HighlightEntity) = Unit
    override suspend fun insertHighlights(highlights: List<HighlightEntity>) = Unit
    override suspend fun getAllHighlightsList(): List<HighlightEntity> = emptyList()
    override suspend fun deleteHighlight(bookId: String, chapter: Int, verse: Int) = Unit
    override suspend fun deleteHighlightById(id: Long) = Unit
    override suspend fun deleteAllHighlights() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
class AskChatHistoryPersistenceTest {

    private val testDispatcher = StandardTestDispatcher()
    private val userA = AuthUser(uid = "uid-a", email = "a@example.com", displayName = "User A", photoUrl = null, isEmailVerified = true, providerIds = setOf("password"))
    private val userB = AuthUser(uid = "uid-b", email = "b@example.com", displayName = "User B", photoUrl = null, isEmailVerified = true, providerIds = setOf("password"))

    private lateinit var aiDao: InMemoryAiDao
    private lateinit var authRepo: FakeHistoryAuthRepository
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var entitlementManager: SubscriptionEntitlementManager
    private lateinit var aiRepo: RealAiRepositoryImpl

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        aiDao = InMemoryAiDao()
        authRepo = FakeHistoryAuthRepository(userA)
        prefsRepo = UserPreferencesRepository(InMemoryPreferencesDataStore())
        entitlementManager = SubscriptionEntitlementManager()
        aiRepo = RealAiRepositoryImpl(
            aiApiService = UnusedAiApiService(),
            aiDao = aiDao,
            networkHelper = NetworkHelper(ContextWrapper(null)),
            apiConfiguration = ApiConfiguration(),
            gson = Gson(),
            entitlementManager = entitlementManager,
            authRepository = authRepo
        )
    }

    @After
    fun tearDown() {
        com.biblevault.app.core.privacy.AgePolicyState.resetToUnknown()
        Dispatchers.resetMain()
    }

    private fun createViewModel(): AskViewModel = AskViewModel(
        aiRepository = aiRepo,
        preferencesRepository = prefsRepo,
        aiVoiceSpeaker = AiVoiceSpeaker(ContextWrapper(null)),
        entitlementManager = entitlementManager,
        authRepository = authRepo
    )

    @Test
    fun createConversation_stampsFirebaseUidAndPersists() = runTest(testDispatcher) {
        val conv = aiRepo.createConversation("Grace in Romans")
        assertEquals("uid-a", conv.ownerUid)
        assertEquals(1, aiDao.rawConversations.size)
        assertEquals("uid-a", aiDao.rawConversations.first().ownerUid)
    }

    @Test
    fun signOutAndSwitchAccounts_preservesAndIsolatesHistoryThenRestoresOriginalUser() = runTest(testDispatcher) {
        val convA = aiRepo.createConversation("User A Chat")
        aiDao.insertMessage(
            AiMessageEntity("m-a1", convA.id, "user", "Explain John 3:16", "[]", 100L)
        )

        val vm = createViewModel()
        advanceUntilIdle()
        assertEquals(listOf(convA.id), vm.conversations.value.map { it.id })

        vm.loadConversation(convA.id)
        advanceUntilIdle()
        assertEquals(listOf("Explain John 3:16"), vm.messages.value.map { it.content })

        // Normal sign-out clears in-memory UI state but preserves saved DB rows
        authRepo.signOut()
        advanceUntilIdle()
        assertTrue(vm.conversations.value.isEmpty())
        assertTrue(vm.messages.value.isEmpty())
        assertNull(vm.currentConversation.value)
        assertEquals(1, aiDao.rawConversations.size)
        assertEquals(1, aiDao.rawMessages.size)

        // Different account cannot see User A's conversations or messages
        authRepo.setUser(userB)
        advanceUntilIdle()
        assertTrue(vm.conversations.value.isEmpty())
        vm.loadConversation(convA.id)
        advanceUntilIdle()
        assertNull(vm.currentConversation.value)
        assertTrue(vm.messages.value.isEmpty())
        assertTrue(aiRepo.getMessages(convA.id).first().isEmpty())

        // User B creates their own conversation
        val convB = aiRepo.createConversation("User B Chat")
        advanceUntilIdle()
        assertEquals(listOf(convB.id), vm.conversations.value.map { it.id })

        // Signing back into User A restores User A's history and hides User B's
        authRepo.setUser(userA)
        advanceUntilIdle()
        assertEquals(listOf(convA.id), vm.conversations.value.map { it.id })
        vm.loadConversation(convA.id)
        advanceUntilIdle()
        assertEquals(listOf("Explain John 3:16"), vm.messages.value.map { it.content })
    }

    @Test
    fun appRestart_restoresAuthenticatedUsersSavedConversationsAndMessages() = runTest(testDispatcher) {
        val convA = aiRepo.createConversation("Saved Before Restart")
        aiDao.insertMessage(
            AiMessageEntity("m-r1", convA.id, "user", "What is faith?", "[]", 200L)
        )

        // Simulate new ViewModel after app restart / APK update with same persisted DAO
        val restartedVm = createViewModel()
        advanceUntilIdle()
        assertEquals(listOf(convA.id), restartedVm.conversations.value.map { it.id })

        restartedVm.loadConversation(convA.id)
        advanceUntilIdle()
        assertEquals(listOf("What is faith?"), restartedVm.messages.value.map { it.content })
    }

    @Test
    fun crossAccountDeleteSendAndRetry_areBlocked() = runTest(testDispatcher) {
        val convA = aiRepo.createConversation("Private Chat A")
        aiDao.insertMessage(
            AiMessageEntity("m-p1", convA.id, "user", "Private question", "[]", 100L)
        )

        // Switch to User B
        authRepo.setUser(userB)
        aiRepo.deleteConversation(convA.id)
        assertEquals(1, aiDao.rawConversations.size)
        assertEquals(1, aiDao.rawMessages.size)

        // Simulate verified adult for User B so cross-account authorization check runs
        com.biblevault.app.core.privacy.AgePolicyState.updateFromServer(
            com.biblevault.app.core.privacy.ServerAgePolicy(
                declaredAgeBand = com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS,
                effectiveEligibilityBand = com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS,
                verificationStatus = com.biblevault.app.core.privacy.AgeVerificationStatus.VERIFIED,
                verificationSource = "ADMIN_MANUAL_REVIEW",
                isAgeVerified = true,
                requiresAgeVerification = false
            )
        )

        com.biblevault.app.core.config.FeatureFlags.setLiveAiEnabledForTesting(true)
        try {
            try {
                aiRepo.sendMessage(convA.id, "Hijack").first()
                fail("Expected AiAuthenticationException for cross-account sendMessage")
            } catch (_: AiAuthenticationException) {
                // Expected
            }

            try {
                aiRepo.retryMessage(convA.id).first()
                fail("Expected AiAuthenticationException for cross-account retryMessage")
            } catch (_: AiAuthenticationException) {
                // Expected
            }
        } finally {
            com.biblevault.app.core.config.FeatureFlags.setLiveAiEnabledForTesting(null)
        }
    }

    @Test
    fun explicitDeleteAndClearAiHistory_onlyDeleteActiveUsersHistory() = runTest(testDispatcher) {
        val convA = aiRepo.createConversation("User A Chat 1")
        aiDao.insertMessage(AiMessageEntity("m-a1", convA.id, "user", "Hello A", "[]", 100L))

        authRepo.setUser(userB)
        val convB = aiRepo.createConversation("User B Chat 1")
        aiDao.insertMessage(AiMessageEntity("m-b1", convB.id, "user", "Hello B", "[]", 100L))

        // Delete User B's conversation explicitly
        aiRepo.deleteConversation(convB.id)
        assertEquals(listOf(convA.id), aiDao.rawConversations.map { it.id })
        assertEquals(listOf("m-a1"), aiDao.rawMessages.map { it.id })

        // Re-create a User B conversation, then test clearAiHistory()
        val convB2 = aiRepo.createConversation("User B Chat 2")
        aiDao.insertMessage(AiMessageEntity("m-b2", convB2.id, "user", "Hello B2", "[]", 200L))

        val userDataRepo = UserDataRepository(
            bookmarkDao = NoOpBookmarkDao(),
            noteDao = NoOpNoteDao(),
            highlightDao = NoOpHighlightDao(),
            aiDao = aiDao,
            preferencesRepository = prefsRepo,
            authRepository = authRepo
        )

        val clearB = userDataRepo.clearAiHistory()
        assertTrue(clearB.isSuccess)
        assertEquals(listOf(convA.id), aiDao.rawConversations.map { it.id })
        assertEquals(listOf("m-a1"), aiDao.rawMessages.map { it.id })

        // Signed-out clearAiHistory fails closed and deletes nothing
        authRepo.signOut()
        val clearSignedOut = userDataRepo.clearAiHistory()
        assertTrue(clearSignedOut.isFailure)
        assertEquals(listOf(convA.id), aiDao.rawConversations.map { it.id })
    }
}

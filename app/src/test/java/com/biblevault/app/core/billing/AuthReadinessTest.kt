package com.biblevault.app.core.billing

import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.core.auth.AuthResult
import com.biblevault.app.core.auth.AuthState
import com.biblevault.app.core.auth.AuthUser
import com.biblevault.app.domain.model.AiAuthenticationException
import com.biblevault.app.domain.model.AiConversation
import com.biblevault.app.domain.model.AiMessage
import com.biblevault.app.domain.repository.AiRepository
import com.biblevault.app.domain.repository.RewardIntent
import com.biblevault.app.domain.repository.RewardVerificationStatus
import com.biblevault.app.feature.ask.AskViewModel
import com.biblevault.app.feature.ask.DailyQuotaStatus
import com.biblevault.app.feature.ask.voice.AiVoiceSpeaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class StubAuthRepository(
    initialUser: AuthUser? = null
) : AuthRepository {
    private val _authState = MutableStateFlow<AuthState>(
        if (initialUser != null) AuthState.Authenticated(initialUser) else AuthState.SignedOut
    )
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()
    override val currentUser: AuthUser?
        get() = (_authState.value as? AuthState.Authenticated)?.user

    fun setAuthenticated(user: AuthUser) {
        _authState.value = AuthState.Authenticated(user)
    }

    fun setSignedOut() {
        _authState.value = AuthState.SignedOut
    }

    override suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthUser> = error("unused")
    override suspend fun registerWithEmail(displayName: String, email: String, password: String): AuthResult<AuthUser> = error("unused")
    override suspend fun signInWithGoogleIdToken(idToken: String): AuthResult<AuthUser> = error("unused")
    override suspend fun linkGoogleIdToken(idToken: String): AuthResult<AuthUser> = error("unused")
    override suspend fun linkEmailPassword(email: String, password: String): AuthResult<AuthUser> = error("unused")
    override suspend fun linkEmailPasswordWithGoogleReauth(email: String, password: String, googleIdToken: String): AuthResult<AuthUser> = error("unused")
    override suspend fun sendEmailVerification(): AuthResult<Unit> = error("unused")
    override suspend fun reloadUser(): AuthResult<AuthUser> = error("unused")
    override suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit> = error("unused")
    override suspend fun getIdToken(forceRefresh: Boolean): String? = currentUser?.let { "token-${it.uid}" }
    override suspend fun signOut(): AuthResult<Unit> {
        setSignedOut()
        return AuthResult.Success(Unit)
    }
    override suspend fun deleteCurrentAccount(): AuthResult<Unit> = error("unused")
    override suspend fun deleteAccountWithPassword(password: String): AuthResult<Unit> = error("unused")
    override suspend fun deleteAccountWithGoogleIdToken(idToken: String): AuthResult<Unit> = error("unused")
}

private class StubAiRepository : AiRepository {
    private val _dailyQuota = MutableStateFlow<DailyQuotaStatus?>(null)
    override val dailyQuota: StateFlow<DailyQuotaStatus?> = _dailyQuota.asStateFlow()

    var fetchQuotaCalls = 0
    var createIntentCalls = 0
    var sendMessageCalls = 0
    var throwAuthOnIntent = false

    override fun getConversations(): Flow<List<AiConversation>> = flowOf(emptyList())
    override fun getMessages(conversationId: String): Flow<List<AiMessage>> = flowOf(emptyList())
    override suspend fun createConversation(title: String): AiConversation =
        AiConversation("conv-1", title, 0L, 0L)
    override suspend fun deleteConversation(conversationId: String) = Unit
    override suspend fun fetchDailyQuota(): DailyQuotaStatus? {
        fetchQuotaCalls++
        return _dailyQuota.value
    }
    override suspend fun createRewardIntent(clientMessageId: String, message: String): RewardIntent {
        createIntentCalls++
        if (throwAuthOnIntent) {
            throw AiAuthenticationException("Session expired. Please sign in again.")
        }
        return RewardIntent("rwd_test_nonce", "uid-1", clientMessageId, System.currentTimeMillis() + 60_000L)
    }
    override suspend fun getRewardVerificationStatus(rewardNonce: String): RewardVerificationStatus =
        RewardVerificationStatus(found = true, status = "pending", verified = false)
    override suspend fun sendMessage(
        conversationId: String,
        content: String,
        clientMessageId: String?,
        contextBookId: String?,
        contextChapter: Int?,
        contextVerse: Int?,
        contextTranslation: String?,
        contextVerseText: String?,
        language: String?,
        rewardNonce: String?
    ): Flow<AiMessage> {
        sendMessageCalls++
        return flowOf(AiMessage("m1", conversationId, "assistant", "Answer", emptyList(), 0L))
    }
    override suspend fun retryMessage(conversationId: String, rewardNonce: String?): Flow<AiMessage> =
        flowOf(AiMessage("m2", conversationId, "assistant", "Retry answer", emptyList(), 0L))
    override suspend fun submitAiReport(
        messageId: String,
        reason: String,
        details: String,
        query: String,
        responseSnippet: String
    ): Result<String> = Result.success("flag-test")
}

@OptIn(ExperimentalCoroutinesApi::class)
class AuthReadinessTest {

    private val testDispatcher = StandardTestDispatcher()
    private val now = System.currentTimeMillis()
    private val oneMonthLater = now + 30L * 24 * 60 * 60 * 1000

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        AdManager.resetForTesting()
        com.biblevault.app.core.privacy.AgePolicyState.updateFromServer(
            com.biblevault.app.core.privacy.ServerAgePolicy(
                declaredAgeBand = com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS,
                verifiedAgeBand = com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS,
                effectiveEligibilityBand = com.biblevault.app.core.privacy.AgeBand.ADULT_18_PLUS,
                verificationStatus = com.biblevault.app.core.privacy.AgeVerificationStatus.VERIFIED,
                verificationSource = "ADMIN_MANUAL_REVIEW",
                isAgeVerified = true,
                requiresAgeVerification = false,
                aiAgeEligible = true,
                adAgeEligible = true,
                analyticsAgeEligible = false,
                personalizationAllowed = false
            )
        )
    }

    @After
    fun tearDown() {
        com.biblevault.app.core.privacy.AgePolicyState.resetToUnknown()
        Dispatchers.resetMain()
    }

    @Test
    fun billingHttp401_neverMarksValidSubscriptionRevokedAndWithholdsProAccess() {
        val entitlementManager = SubscriptionEntitlementManager()
        entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_1_MONTH,
            purchaseToken = "tok-valid-pro-123456",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertTrue(entitlementManager.isProActive.value)

        // HTTP 401 (expired/missing auth token) MUST withhold Pro without branding subscription REVOKED
        val after401 = entitlementManager.handleVerificationHttpFailure(401, nowMillis = now + 1_000L)
        assertFalse("Must prevent unauthorized Pro access on 401", after401.isPro)
        assertNotEquals("Must NEVER mark valid subscription REVOKED on 401", SubscriptionStatus.REVOKED, after401.status)
        assertEquals(SubscriptionStatus.ACTIVE, after401.status)
        assertFalse(AdManager.isProUser)

        // HTTP 503 fails closed to FREE (never Pro)
        val after503 = entitlementManager.handleVerificationHttpFailure(503, nowMillis = now + 2_000L)
        assertFalse(after503.isPro)
        assertEquals(SubscriptionStatus.FREE, after503.status)

        // HTTP 403 (genuine decline) marks REVOKED
        val after403 = entitlementManager.handleVerificationHttpFailure(403, nowMillis = now + 3_000L)
        assertFalse(after403.isPro)
        assertEquals(SubscriptionStatus.REVOKED, after403.status)
    }

    @Test
    fun signOut_clearsRuntimeProWithoutMarkingSubscriptionRevoked() {
        val entitlementManager = SubscriptionEntitlementManager()
        entitlementManager.applyVerifiedEntitlement(
            productId = BillingConstants.PRODUCT_ID_12_MONTHS,
            purchaseToken = "tok-signout-pro-123456",
            isVerified = true,
            backendIsPro = true,
            subscriptionState = "SUBSCRIPTION_STATE_ACTIVE",
            expiryTimeMillis = oneMonthLater,
            autoRenewing = true,
            isGracePeriod = false,
            isAccountHold = false,
            isCanceled = false,
            isExpired = false,
            isAcknowledged = true,
            infrastructureStatus = "LIVE_PLAY_API",
            nowMillis = now
        )
        assertTrue(AdManager.isProUser)

        val cleared = entitlementManager.clearForSignedOutSession(nowMillis = now + 1_000L)
        assertFalse(cleared.isPro)
        assertFalse(AdManager.isProUser)
        assertNotEquals(SubscriptionStatus.REVOKED, cleared.status)
        assertEquals(SubscriptionStatus.FREE, cleared.status)
        // Offline fallback cannot resurrect Pro after sign-out because current status is FREE
        val offlineAttempt = entitlementManager.applyOfflinePlayPurchaseFallback(
            productId = BillingConstants.PRODUCT_ID_12_MONTHS,
            purchaseToken = "tok-signout-pro-123456",
            autoRenewing = true,
            isAcknowledged = true,
            nowMillis = now + 2_000L
        )
        assertFalse(offlineAttempt.isPro)
    }

    @Test
    fun signedOutAskAi_redirectsToSignInPreservesDraftAndNeverOpensAdConsent() = runTest {
        com.biblevault.app.core.config.FeatureFlags.setLiveAiEnabledForTesting(true)
        try {
        val authRepo = StubAuthRepository(initialUser = null)
        val aiRepo = StubAiRepository()
        val entitlementManager = SubscriptionEntitlementManager()
        val prefs = ioDataStoreStub()
        val voiceSpeaker = AiVoiceSpeaker(android.content.ContextWrapper(null))
        val vm = AskViewModel(aiRepo, prefs, voiceSpeaker, entitlementManager, authRepo)

        var authNavigationTriggered = false
        val job = launch { vm.navigateToAuthEvent.collect { authNavigationTriggered = true } }
        advanceUntilIdle()

        val sent = vm.sendMessage("What does Psalm 23 mean?")
        advanceUntilIdle()

        assertFalse("Signed-out user must NOT submit directly", sent)
        assertTrue("Must emit navigateToAuthEvent", authNavigationTriggered)
        assertNull("Must NOT open rewarded ad consent while signed out", vm.pendingRewardedQuestion.value)
        assertEquals("What does Psalm 23 mean?", vm.pendingDraftQuestion.value)
        assertEquals(0, aiRepo.sendMessageCalls)
        assertEquals(0, aiRepo.createIntentCalls)

        // After signing in, drafted question can be restored and quota refreshes automatically
        val beforeFetches = aiRepo.fetchQuotaCalls
        authRepo.setAuthenticated(
            AuthUser("uid-1", "test@example.com", "Test", null, true, setOf(AuthUser.PROVIDER_PASSWORD))
        )
        advanceUntilIdle()
        assertTrue(aiRepo.fetchQuotaCalls > beforeFetches)
        assertEquals("What does Psalm 23 mean?", vm.consumePendingDraft())
        assertNull(vm.pendingDraftQuestion.value)

        // Now signed in as Free user -> opens rewarded ad consent dialog cleanly
        val sentSignedIn = vm.sendMessage("What does Psalm 23 mean?")
        advanceUntilIdle()
        assertFalse(sentSignedIn)
        assertEquals("What does Psalm 23 mean?", vm.pendingRewardedQuestion.value)

        job.cancel()
        voiceSpeaker.release()
        } finally {
            com.biblevault.app.core.config.FeatureFlags.setLiveAiEnabledForTesting(null)
        }
    }

    @Test
    fun expiredSessionDuringRewardIntent_savesDraftClearsConsentAndRedirectsToSignIn() = runTest {
        com.biblevault.app.core.config.FeatureFlags.setLiveAiEnabledForTesting(true)
        try {
        val user = AuthUser("uid-1", "test@example.com", "Test", null, true, setOf(AuthUser.PROVIDER_PASSWORD))
        val authRepo = StubAuthRepository(initialUser = user)
        val aiRepo = StubAiRepository().apply { throwAuthOnIntent = true }
        val entitlementManager = SubscriptionEntitlementManager()
        val prefs = ioDataStoreStub()
        val voiceSpeaker = AiVoiceSpeaker(android.content.ContextWrapper(null))
        val vm = AskViewModel(aiRepo, prefs, voiceSpeaker, entitlementManager, authRepo)

        var redirected = false
        val job = launch { vm.navigateToAuthEvent.collect { redirected = true } }
        advanceUntilIdle()

        vm.sendMessage("Explain Romans 8:28")
        advanceUntilIdle()
        assertEquals("Explain Romans 8:28", vm.pendingRewardedQuestion.value)

        vm.prepareRewardedUnlock { error("Must not open ad when reward-intent returns 401") }
        advanceUntilIdle()

        assertTrue("Expired token must trigger sign-in redirect", redirected)
        assertNull("Must clear stale consent dialog", vm.pendingRewardedQuestion.value)
        assertEquals("Explain Romans 8:28", vm.pendingDraftQuestion.value)

        job.cancel()
        voiceSpeaker.release()
        } finally {
            com.biblevault.app.core.config.FeatureFlags.setLiveAiEnabledForTesting(null)
        }
    }

    private fun ioDataStoreStub(): com.biblevault.app.data.preferences.UserPreferencesRepository {
        val fakeDataStore = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            private val state = MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
            override val data: Flow<androidx.datastore.preferences.core.Preferences> = state
            override suspend fun updateData(
                transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences
            ): androidx.datastore.preferences.core.Preferences {
                val updated = transform(state.value)
                state.value = updated
                return updated
            }
        }
        return com.biblevault.app.data.preferences.UserPreferencesRepository(fakeDataStore)
    }
}

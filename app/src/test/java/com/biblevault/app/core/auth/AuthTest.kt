package com.biblevault.app.core.auth

import com.biblevault.app.feature.auth.AuthMode
import com.biblevault.app.feature.auth.AuthViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeAuthRepository(
    initialUser: AuthUser? = null
) : AuthRepository {

    private val _authState = MutableStateFlow<AuthState>(
        if (initialUser != null) AuthState.Authenticated(initialUser) else AuthState.SignedOut
    )
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    override val currentUser: AuthUser?
        get() = (_authState.value as? AuthState.Authenticated)?.user

    val accountsByEmail = mutableMapOf<String, Pair<AuthUser, String>>()
    val googleTokens = mutableMapOf<String, AuthUser>()
    var requireReauthOnDelete = false
    var requireReauthOnLinkPassword = false
    var linkPasswordErrorCode: String? = null
    var resetEmailsSent = mutableListOf<String>()
    var verificationEmailsSent = 0
    var tokenRefreshCount = 0

    override suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthUser> {
        val entry = accountsByEmail[email.trim().lowercase()]
            ?: return AuthResult.Error(AuthValidator.mapErrorCode("ERROR_INVALID_CREDENTIAL"), "ERROR_INVALID_CREDENTIAL")
        if (entry.second != password) {
            return AuthResult.Error(AuthValidator.mapErrorCode("ERROR_WRONG_PASSWORD"), "ERROR_WRONG_PASSWORD")
        }
        _authState.value = AuthState.Authenticated(entry.first)
        return AuthResult.Success(entry.first)
    }

    override suspend fun registerWithEmail(
        displayName: String,
        email: String,
        password: String
    ): AuthResult<AuthUser> {
        val key = email.trim().lowercase()
        if (accountsByEmail.containsKey(key)) {
            return AuthResult.Error(AuthValidator.mapErrorCode("ERROR_EMAIL_ALREADY_IN_USE"), "ERROR_EMAIL_ALREADY_IN_USE")
        }
        val user = AuthUser(
            uid = "uid-${accountsByEmail.size + 1}",
            email = key,
            displayName = displayName.trim().ifBlank { null },
            photoUrl = null,
            isEmailVerified = false,
            providerIds = setOf(AuthUser.PROVIDER_PASSWORD)
        )
        accountsByEmail[key] = user to password
        verificationEmailsSent++
        _authState.value = AuthState.Authenticated(user)
        return AuthResult.Success(user)
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): AuthResult<AuthUser> {
        val googleUser = googleTokens[idToken]
            ?: return AuthResult.Error(AuthValidator.mapErrorCode("ERROR_INVALID_CREDENTIAL"), "ERROR_INVALID_CREDENTIAL")
        val existing = googleUser.email?.let { accountsByEmail[it.lowercase()]?.first }
        if (existing != null && !existing.hasGoogleProvider) {
            return AuthResult.Error(
                message = AuthValidator.mapErrorCode("ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL"),
                errorCode = "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL",
                needsAccountLinking = true,
                pendingEmail = existing.email
            )
        }
        _authState.value = AuthState.Authenticated(googleUser)
        return AuthResult.Success(googleUser)
    }

    override suspend fun linkGoogleIdToken(idToken: String): AuthResult<AuthUser> {
        val active = currentUser ?: return AuthResult.Error("Not signed in")
        val updated = active.copy(providerIds = active.providerIds + AuthUser.PROVIDER_GOOGLE)
        active.email?.let { email ->
            accountsByEmail[email.lowercase()]?.let { (_, pwd) ->
                accountsByEmail[email.lowercase()] = updated to pwd
            }
        }
        _authState.value = AuthState.Authenticated(updated)
        return AuthResult.Success(updated)
    }

    override suspend fun linkEmailPassword(email: String, password: String): AuthResult<AuthUser> {
        val active = currentUser ?: return AuthResult.Error("Not signed in")
        linkPasswordErrorCode?.let { code ->
            return AuthResult.Error(AuthValidator.mapErrorCode(code), errorCode = code)
        }
        if (requireReauthOnLinkPassword) {
            return AuthResult.Error(
                message = "For your security, please verify your Google sign-in again before adding a password.",
                errorCode = "ERROR_REQUIRES_RECENT_LOGIN",
                requiresReauth = true
            )
        }
        val updated = active.copy(providerIds = active.providerIds + AuthUser.PROVIDER_PASSWORD)
        accountsByEmail[email.trim().lowercase()] = updated to password
        _authState.value = AuthState.Authenticated(updated)
        return AuthResult.Success(updated)
    }

    override suspend fun linkEmailPasswordWithGoogleReauth(
        email: String,
        password: String,
        googleIdToken: String
    ): AuthResult<AuthUser> {
        val active = currentUser ?: return AuthResult.Error("Not signed in")
        if (!googleTokens.containsKey(googleIdToken)) {
            return AuthResult.Error(AuthValidator.mapErrorCode("ERROR_INVALID_CREDENTIAL"), "ERROR_INVALID_CREDENTIAL")
        }
        requireReauthOnLinkPassword = false
        val updated = active.copy(providerIds = active.providerIds + AuthUser.PROVIDER_PASSWORD)
        accountsByEmail[email.trim().lowercase()] = updated to password
        _authState.value = AuthState.Authenticated(updated)
        return AuthResult.Success(updated)
    }

    override suspend fun sendEmailVerification(): AuthResult<Unit> {
        if (currentUser == null) return AuthResult.Error("Not signed in")
        verificationEmailsSent++
        return AuthResult.Success(Unit)
    }

    override suspend fun reloadUser(): AuthResult<AuthUser> {
        val active = currentUser ?: return AuthResult.Error("Not signed in")
        val verified = active.copy(isEmailVerified = true)
        _authState.value = AuthState.Authenticated(verified)
        return AuthResult.Success(verified)
    }

    override suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit> {
        resetEmailsSent.add(email.trim().lowercase())
        return AuthResult.Success(Unit)
    }

    override suspend fun getIdToken(forceRefresh: Boolean): String? {
        if (currentUser == null) return null
        if (forceRefresh) tokenRefreshCount++
        return if (forceRefresh) "refreshed-token" else "cached-token"
    }

    override suspend fun signOut(): AuthResult<Unit> {
        _authState.value = AuthState.SignedOut
        return AuthResult.Success(Unit)
    }

    override suspend fun deleteCurrentAccount(): AuthResult<Unit> {
        if (currentUser == null) return AuthResult.Error("Not signed in")
        if (requireReauthOnDelete) {
            return AuthResult.Error(
                message = AuthValidator.mapErrorCode("ERROR_REQUIRES_RECENT_LOGIN"),
                errorCode = "ERROR_REQUIRES_RECENT_LOGIN",
                requiresReauth = true
            )
        }
        val email = currentUser?.email?.lowercase()
        if (email != null) accountsByEmail.remove(email)
        _authState.value = AuthState.SignedOut
        return AuthResult.Success(Unit)
    }

    override suspend fun deleteAccountWithPassword(password: String): AuthResult<Unit> {
        val active = currentUser ?: return AuthResult.Error("Not signed in")
        val email = active.email?.lowercase() ?: return AuthResult.Error("No email")
        val stored = accountsByEmail[email] ?: return AuthResult.Error("Not found")
        if (stored.second != password) {
            return AuthResult.Error(AuthValidator.mapErrorCode("ERROR_WRONG_PASSWORD"), "ERROR_WRONG_PASSWORD")
        }
        accountsByEmail.remove(email)
        _authState.value = AuthState.SignedOut
        return AuthResult.Success(Unit)
    }

    override suspend fun deleteAccountWithGoogleIdToken(idToken: String): AuthResult<Unit> {
        if (currentUser == null) return AuthResult.Error("Not signed in")
        _authState.value = AuthState.SignedOut
        return AuthResult.Success(Unit)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AuthTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun validator_validatesEmailPasswordAndConfirmPassword() {
        assertNotNull(AuthValidator.validateEmail(""))
        assertNotNull(AuthValidator.validateEmail("not-an-email"))
        assertNull(AuthValidator.validateEmail("believer@biblenovaai.website"))

        assertNotNull(AuthValidator.validatePassword("", isRegistration = true))
        assertNotNull(AuthValidator.validatePassword("12345", isRegistration = true))
        assertNull(AuthValidator.validatePassword("123456", isRegistration = true))

        assertNotNull(AuthValidator.validateConfirmPassword("secret12", "different"))
        assertNull(AuthValidator.validateConfirmPassword("secret12", "secret12"))

        assertEquals(
            DuplicateAccountAction.LINK_GOOGLE_TO_EXISTING_PASSWORD,
            AuthValidator.decideDuplicateAccountAction(setOf(AuthUser.PROVIDER_PASSWORD), AuthUser.PROVIDER_GOOGLE)
        )
        assertEquals(
            DuplicateAccountAction.LINK_PASSWORD_TO_EXISTING_GOOGLE,
            AuthValidator.decideDuplicateAccountAction(setOf(AuthUser.PROVIDER_GOOGLE), AuthUser.PROVIDER_PASSWORD)
        )
    }

    @Test
    fun errorMapping_returnsSafeFriendlyMessages() {
        val msg = AuthValidator.mapErrorCode("ERROR_WRONG_PASSWORD")
        assertTrue(msg.contains("Incorrect email or password"))
        assertFalse(msg.contains("ERROR_WRONG_PASSWORD"))

        val unknown = AuthValidator.mapErrorCode("SOME_INTERNAL_CODE")
        assertEquals("Authentication failed. Please try again.", unknown)
    }

    @Test
    fun registerVerifyAndReload_updatesAuthenticatedStateAndSendsVerificationEmail() = runTest {
        val repo = FakeAuthRepository()
        val vm = AuthViewModel(repo)

        vm.setMode(AuthMode.REGISTER)
        vm.onDisplayNameChanged("John")
        vm.onEmailChanged("john@example.com")
        vm.onPasswordChanged("strongPass1")
        vm.onConfirmPasswordChanged("strongPass1")
        vm.submitEmailForm()
        advanceUntilIdle()

        val stateAfterReg = vm.authState.value as AuthState.Authenticated
        assertEquals("john@example.com", stateAfterReg.user.email)
        assertEquals("John", stateAfterReg.user.displayName)
        assertFalse(stateAfterReg.user.isEmailVerified)
        assertEquals(1, repo.verificationEmailsSent)
        assertEquals("", vm.uiState.value.password)

        vm.refreshUserStatus()
        advanceUntilIdle()
        assertTrue((vm.authState.value as AuthState.Authenticated).user.isEmailVerified)
    }

    @Test
    fun loginAndLogout_preservesSafeMessageAndClearsSession() = runTest {
        val repo = FakeAuthRepository()
        repo.registerWithEmail("Grace", "grace@example.com", "password123")
        repo.signOut()

        val vm = AuthViewModel(repo)
        vm.onEmailChanged("grace@example.com")
        vm.onPasswordChanged("wrongpass")
        vm.submitEmailForm()
        advanceUntilIdle()
        assertEquals(AuthState.SignedOut, vm.authState.value)
        assertNotNull(vm.uiState.value.errorMessage)

        vm.onPasswordChanged("password123")
        vm.submitEmailForm()
        advanceUntilIdle()
        assertTrue(vm.authState.value is AuthState.Authenticated)

        vm.signOut()
        advanceUntilIdle()
        assertEquals(AuthState.SignedOut, vm.authState.value)
        assertTrue(vm.uiState.value.infoMessage!!.contains("preserved"))
    }

    @Test
    fun googleCollisionWithExistingPassword_linksSameAccountWithoutDuplicateUid() = runTest {
        val repo = FakeAuthRepository()
        val regResult = repo.registerWithEmail("Luke", "luke@example.com", "password123") as AuthResult.Success
        val originalUid = regResult.data.uid
        repo.signOut()

        repo.googleTokens["valid-google-token"] = AuthUser(
            uid = "would-be-duplicate-uid",
            email = "luke@example.com",
            displayName = "Luke",
            photoUrl = null,
            isEmailVerified = true,
            providerIds = setOf(AuthUser.PROVIDER_GOOGLE)
        )

        val vm = AuthViewModel(repo)
        vm.handleGoogleIdToken("valid-google-token")
        advanceUntilIdle()

        assertEquals(AuthState.SignedOut, vm.authState.value)
        assertEquals("luke@example.com", vm.uiState.value.pendingLinkEmail)

        // Complete password sign-in -> automatically links Google to the SAME UID
        vm.onPasswordChanged("password123")
        vm.submitEmailForm()
        advanceUntilIdle()

        val linked = (vm.authState.value as AuthState.Authenticated).user
        assertEquals("Must preserve original UID with zero duplicate account", originalUid, linked.uid)
        assertTrue(linked.hasPasswordProvider)
        assertTrue(linked.hasGoogleProvider)
        assertNull(vm.uiState.value.pendingLinkEmail)
    }

    @Test
    fun forgotPassword_sendsResetEmailAndReturnsToSignInMode() = runTest {
        val repo = FakeAuthRepository()
        val vm = AuthViewModel(repo)

        vm.setMode(AuthMode.FORGOT_PASSWORD)
        vm.onEmailChanged("paul@example.com")
        vm.submitEmailForm()
        advanceUntilIdle()

        assertEquals(listOf("paul@example.com"), repo.resetEmailsSent)
        assertEquals(AuthMode.SIGN_IN, vm.uiState.value.mode)
        assertTrue(vm.uiState.value.infoMessage!!.contains("password reset link", ignoreCase = true))
    }

    @Test
    fun accountDeletion_requiresReauthWhenNeededAndDeletesAfterPasswordConfirmation() = runTest {
        val repo = FakeAuthRepository()
        repo.registerWithEmail("Mary", "mary@example.com", "mySecret9")
        repo.requireReauthOnDelete = true

        val vm = AuthViewModel(repo)
        vm.confirmDeleteAccount()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.showReauthDialog)
        assertTrue(vm.authState.value is AuthState.Authenticated)

        vm.onReauthPasswordChanged("wrong")
        vm.confirmDeleteWithPassword()
        advanceUntilIdle()
        assertTrue(vm.authState.value is AuthState.Authenticated)
        assertNotNull(vm.uiState.value.errorMessage)

        vm.onReauthPasswordChanged("mySecret9")
        vm.confirmDeleteWithPassword()
        advanceUntilIdle()
        assertEquals(AuthState.SignedOut, vm.authState.value)
        assertFalse(vm.uiState.value.showReauthDialog)
    }

    @Test
    fun sessionRestoration_preservesAuthenticatedUserAcrossFreshViewModel() = runTest {
        val existingUser = AuthUser(
            uid = "persisted-uid-42",
            email = "peter@example.com",
            displayName = "Peter",
            photoUrl = null,
            isEmailVerified = true,
            providerIds = setOf(AuthUser.PROVIDER_PASSWORD)
        )
        val repo = FakeAuthRepository(initialUser = existingUser)
        val restoredVm = AuthViewModel(repo)

        val state = restoredVm.authState.value as AuthState.Authenticated
        assertEquals("persisted-uid-42", state.user.uid)
        assertEquals("cached-token", repo.getIdToken(false))
        assertEquals("refreshed-token", repo.getIdToken(true))
        assertEquals(1, repo.tokenRefreshCount)
    }

    @Test
    fun googleUser_linkPassword_preservesUidVerifiedStatusAndGoogleProvider() = runTest {
        val googleOnlyUser = AuthUser(
            uid = "reviewer-uid-77",
            email = "reviewer@example.com",
            displayName = "Reviewer",
            photoUrl = null,
            isEmailVerified = true,
            providerIds = setOf(AuthUser.PROVIDER_GOOGLE)
        )
        val repo = FakeAuthRepository(initialUser = googleOnlyUser)
        val vm = AuthViewModel(repo)

        vm.openLinkPasswordDialog()
        vm.onLinkPasswordChanged("AppPass123")
        vm.onLinkPasswordConfirmChanged("Mismatch999")
        vm.confirmLinkEmailPassword()
        advanceUntilIdle()
        assertEquals("Passwords do not match.", vm.uiState.value.linkPasswordError)
        assertTrue(vm.uiState.value.showLinkPasswordDialog)

        vm.onLinkPasswordConfirmChanged("AppPass123")
        vm.confirmLinkEmailPassword()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.showLinkPasswordDialog)
        assertNull(vm.uiState.value.linkPasswordError)
        val updated = (vm.authState.value as AuthState.Authenticated).user
        assertEquals("reviewer-uid-77", updated.uid)
        assertTrue(updated.isEmailVerified)
        assertTrue(updated.hasGoogleProvider)
        assertTrue(updated.hasPasswordProvider)

        // Manual email/password login now succeeds with the exact same account
        repo.signOut()
        val loginRes = repo.signInWithEmail("reviewer@example.com", "AppPass123")
        assertTrue(loginRes is AuthResult.Success)
        assertEquals("reviewer-uid-77", (loginRes as AuthResult.Success).data.uid)
    }

    @Test
    fun googleUser_linkPassword_handlesRecentLoginReauthFlow() = runTest {
        val googleOnlyUser = AuthUser(
            uid = "reviewer-uid-88",
            email = "reviewer@example.com",
            displayName = "Reviewer",
            photoUrl = null,
            isEmailVerified = true,
            providerIds = setOf(AuthUser.PROVIDER_GOOGLE)
        )
        val repo = FakeAuthRepository(initialUser = googleOnlyUser)
        repo.requireReauthOnLinkPassword = true
        repo.googleTokens["fresh-google-token"] = googleOnlyUser
        val vm = AuthViewModel(repo)

        vm.openLinkPasswordDialog()
        vm.onLinkPasswordChanged("AppPass123")
        vm.onLinkPasswordConfirmChanged("AppPass123")
        vm.confirmLinkEmailPassword()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.showLinkPasswordDialog)
        assertTrue(vm.uiState.value.linkPasswordRequiresReauth)
        assertNotNull(vm.uiState.value.linkPasswordError)

        vm.handleLinkPasswordWithGoogleToken("reviewer@example.com", "AppPass123", "fresh-google-token")
        advanceUntilIdle()

        assertFalse(vm.uiState.value.showLinkPasswordDialog)
        assertFalse(vm.uiState.value.linkPasswordRequiresReauth)
        val updated = (vm.authState.value as AuthState.Authenticated).user
        assertEquals("reviewer-uid-88", updated.uid)
        assertTrue(updated.hasGoogleProvider)
        assertTrue(updated.hasPasswordProvider)
    }

    @Test
    fun googleUser_linkPassword_handlesAlreadyLinkedErrorSafely() = runTest {
        val googleOnlyUser = AuthUser(
            uid = "reviewer-uid-99",
            email = "reviewer@example.com",
            displayName = "Reviewer",
            photoUrl = null,
            isEmailVerified = true,
            providerIds = setOf(AuthUser.PROVIDER_GOOGLE)
        )
        val repo = FakeAuthRepository(initialUser = googleOnlyUser)
        repo.linkPasswordErrorCode = "ERROR_PROVIDER_ALREADY_LINKED"
        val vm = AuthViewModel(repo)

        vm.openLinkPasswordDialog()
        vm.onLinkPasswordChanged("AppPass123")
        vm.onLinkPasswordConfirmChanged("AppPass123")
        vm.confirmLinkEmailPassword()
        advanceUntilIdle()

        assertTrue(vm.authState.value is AuthState.Authenticated)
        assertTrue(vm.uiState.value.showLinkPasswordDialog)
        assertEquals(AuthValidator.mapErrorCode("ERROR_PROVIDER_ALREADY_LINKED"), vm.uiState.value.linkPasswordError)
    }

    @Test
    fun passwordReset_guidanceExplainsGoogleOnlyLinkingBehavior() = runTest {
        val repo = FakeAuthRepository()
        val vm = AuthViewModel(repo)

        vm.setMode(AuthMode.FORGOT_PASSWORD)
        vm.onEmailChanged("reviewer@example.com")
        vm.submitEmailForm()
        advanceUntilIdle()

        assertEquals(listOf("reviewer@example.com"), repo.resetEmailsSent)
        val info = vm.uiState.value.infoMessage.orEmpty()
        assertTrue(info.contains("Add Password Sign-In"))
        assertTrue(info.contains("If an email/password account exists"))
    }
}

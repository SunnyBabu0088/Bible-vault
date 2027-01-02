package com.biblevault.app.feature.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.core.auth.AuthResult
import com.biblevault.app.core.auth.AuthState
import com.biblevault.app.core.auth.AuthUser
import com.biblevault.app.core.auth.AuthValidator
import com.biblevault.app.core.auth.GoogleCredentialHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class AuthMode {
    SIGN_IN,
    REGISTER,
    FORGOT_PASSWORD
}

data class AuthUiState(
    val mode: AuthMode = AuthMode.SIGN_IN,
    val displayName: String = "",
    val email: String = "",
    val password: String = "",
    val confirmPassword: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val pendingLinkEmail: String? = null,
    val showDeleteConfirmDialog: Boolean = false,
    val showReauthDialog: Boolean = false,
    val reauthPassword: String = "",
    val showLinkPasswordDialog: Boolean = false,
    val linkPassword: String = "",
    val linkPasswordConfirm: String = "",
    val linkPasswordRequiresReauth: Boolean = false,
    val linkPasswordError: String? = null
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository
) : ViewModel() {

    val authState: StateFlow<AuthState> = authRepository.authState

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    // Held strictly in memory only while the user completes password sign-in to link a colliding Google account.
    // Never persisted to disk or logged.
    @Volatile
    private var pendingGoogleIdTokenForLinking: String? = null

    fun setMode(mode: AuthMode) {
        _uiState.update {
            it.copy(
                mode = mode,
                errorMessage = null,
                infoMessage = null,
                password = "",
                confirmPassword = ""
            )
        }
    }

    fun onDisplayNameChanged(value: String) {
        _uiState.update { it.copy(displayName = value, errorMessage = null) }
    }

    fun onEmailChanged(value: String) {
        _uiState.update { it.copy(email = value, errorMessage = null) }
    }

    fun onPasswordChanged(value: String) {
        _uiState.update { it.copy(password = value, errorMessage = null) }
    }

    fun onConfirmPasswordChanged(value: String) {
        _uiState.update { it.copy(confirmPassword = value, errorMessage = null) }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
    }

    fun submitEmailForm() {
        val current = _uiState.value
        if (current.isLoading) return

        when (current.mode) {
            AuthMode.SIGN_IN -> performEmailSignIn(current.email, current.password)
            AuthMode.REGISTER -> performEmailRegistration(
                displayName = current.displayName,
                email = current.email,
                password = current.password,
                confirmPassword = current.confirmPassword
            )
            AuthMode.FORGOT_PASSWORD -> performPasswordReset(current.email)
        }
    }

    private fun performEmailSignIn(email: String, password: String) {
        val emailErr = AuthValidator.validateEmail(email)
        if (emailErr != null) {
            _uiState.update { it.copy(errorMessage = emailErr) }
            return
        }
        val pwdErr = AuthValidator.validatePassword(password, isRegistration = false)
        if (pwdErr != null) {
            _uiState.update { it.copy(errorMessage = pwdErr) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            when (val result = authRepository.signInWithEmail(email, password)) {
                is AuthResult.Success -> {
                    val tokenToLink = pendingGoogleIdTokenForLinking
                    if (!tokenToLink.isNullOrBlank()) {
                        pendingGoogleIdTokenForLinking = null
                        when (val linkRes = authRepository.linkGoogleIdToken(tokenToLink)) {
                            is AuthResult.Success -> {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        password = "",
                                        pendingLinkEmail = null,
                                        infoMessage = "Signed in and linked your Google account. No duplicate account was created."
                                    )
                                }
                            }
                            is AuthResult.Error -> {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        password = "",
                                        pendingLinkEmail = null,
                                        infoMessage = "Signed in with Email. Google linking could not be completed: ${linkRes.message}"
                                    )
                                }
                            }
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                password = "",
                                infoMessage = "Welcome back! Your local Bible data remains safe on this device."
                            )
                        }
                    }
                }
                is AuthResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = result.message) }
                }
            }
        }
    }

    private fun performEmailRegistration(
        displayName: String,
        email: String,
        password: String,
        confirmPassword: String
    ) {
        val nameErr = AuthValidator.validateDisplayName(displayName)
        if (nameErr != null) {
            _uiState.update { it.copy(errorMessage = nameErr) }
            return
        }
        val emailErr = AuthValidator.validateEmail(email)
        if (emailErr != null) {
            _uiState.update { it.copy(errorMessage = emailErr) }
            return
        }
        val pwdErr = AuthValidator.validatePassword(password, isRegistration = true)
        if (pwdErr != null) {
            _uiState.update { it.copy(errorMessage = pwdErr) }
            return
        }
        val confirmErr = AuthValidator.validateConfirmPassword(password, confirmPassword)
        if (confirmErr != null) {
            _uiState.update { it.copy(errorMessage = confirmErr) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            when (val result = authRepository.registerWithEmail(displayName, email, password)) {
                is AuthResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            password = "",
                            confirmPassword = "",
                            infoMessage = "Account created! A verification email has been sent to ${result.data.email ?: email.trim()}."
                        )
                    }
                }
                is AuthResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = result.message) }
                }
            }
        }
    }

    private fun performPasswordReset(email: String) {
        val emailErr = AuthValidator.validateEmail(email)
        if (emailErr != null) {
            _uiState.update { it.copy(errorMessage = emailErr) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            when (val result = authRepository.sendPasswordResetEmail(email)) {
                is AuthResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            mode = AuthMode.SIGN_IN,
                            infoMessage = "If an email/password account exists for ${email.trim()}, a password reset link has been sent (check inbox and spam). If you originally signed in with Google, sign in with Google and use \"Add Password Sign-In\" to link an app password."
                        )
                    }
                }
                is AuthResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = result.message) }
                }
            }
        }
    }

    fun startGoogleSignIn(activityContext: Context) {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            when (val credResult = GoogleCredentialHelper.requestGoogleIdToken(activityContext)) {
                is AuthResult.Success -> {
                    handleGoogleIdToken(credResult.data)
                }
                is AuthResult.Error -> {
                    val isCancel = credResult.errorCode == "GOOGLE_SIGN_IN_CANCELLED"
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = if (isCancel) null else credResult.message
                        )
                    }
                }
            }
        }
    }

    /**
     * Exposed directly for deterministic JVM unit testing of Google sign-in + collision linking.
     */
    fun handleGoogleIdToken(idToken: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            when (val result = authRepository.signInWithGoogleIdToken(idToken)) {
                is AuthResult.Success -> {
                    pendingGoogleIdTokenForLinking = null
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            pendingLinkEmail = null,
                            infoMessage = "Signed in with Google. Your local Bible data remains safe on this device."
                        )
                    }
                }
                is AuthResult.Error -> {
                    if (result.needsAccountLinking) {
                        pendingGoogleIdTokenForLinking = idToken
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                mode = AuthMode.SIGN_IN,
                                email = result.pendingEmail ?: it.email,
                                pendingLinkEmail = result.pendingEmail ?: it.email,
                                errorMessage = result.message
                            )
                        }
                    } else {
                        _uiState.update { it.copy(isLoading = false, errorMessage = result.message) }
                    }
                }
            }
        }
    }

    fun linkGoogleAccount(activityContext: Context) {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            when (val credResult = GoogleCredentialHelper.requestGoogleIdToken(activityContext)) {
                is AuthResult.Success -> {
                    when (val linkRes = authRepository.linkGoogleIdToken(credResult.data)) {
                        is AuthResult.Success -> {
                            _uiState.update {
                                it.copy(isLoading = false, infoMessage = "Google account linked successfully.")
                            }
                        }
                        is AuthResult.Error -> {
                            _uiState.update { it.copy(isLoading = false, errorMessage = linkRes.message) }
                        }
                    }
                }
                is AuthResult.Error -> {
                    val isCancel = credResult.errorCode == "GOOGLE_SIGN_IN_CANCELLED"
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = if (isCancel) null else credResult.message)
                    }
                }
            }
        }
    }

    fun openLinkPasswordDialog() {
        _uiState.update {
            it.copy(
                showLinkPasswordDialog = true,
                linkPassword = "",
                linkPasswordConfirm = "",
                linkPasswordRequiresReauth = false,
                linkPasswordError = null,
                errorMessage = null
            )
        }
    }

    fun dismissLinkPasswordDialog() {
        _uiState.update {
            it.copy(
                showLinkPasswordDialog = false,
                linkPassword = "",
                linkPasswordConfirm = "",
                linkPasswordRequiresReauth = false,
                linkPasswordError = null
            )
        }
    }

    fun onLinkPasswordChanged(value: String) {
        _uiState.update { it.copy(linkPassword = value, linkPasswordError = null, errorMessage = null) }
    }

    fun onLinkPasswordConfirmChanged(value: String) {
        _uiState.update { it.copy(linkPasswordConfirm = value, linkPasswordError = null, errorMessage = null) }
    }

    fun confirmLinkEmailPassword() {
        val user = (authState.value as? AuthState.Authenticated)?.user ?: return
        val email = user.email ?: run {
            _uiState.update { it.copy(linkPasswordError = "No email address found on this account.") }
            return
        }
        val pwd = _uiState.value.linkPassword
        val confirmPwd = _uiState.value.linkPasswordConfirm
        val err = AuthValidator.validatePassword(pwd, isRegistration = true)
            ?: AuthValidator.validateConfirmPassword(pwd, confirmPwd)
        if (err != null) {
            _uiState.update { it.copy(linkPasswordError = err) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, linkPasswordError = null, errorMessage = null, infoMessage = null) }
            when (val res = authRepository.linkEmailPassword(email, pwd)) {
                is AuthResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            showLinkPasswordDialog = false,
                            linkPassword = "",
                            linkPasswordConfirm = "",
                            linkPasswordRequiresReauth = false,
                            linkPasswordError = null,
                            infoMessage = "Password sign-in linked to your account. You can now sign in with Google or Email & Password using the same account."
                        )
                    }
                }
                is AuthResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            linkPasswordRequiresReauth = res.requiresReauth,
                            linkPasswordError = res.message
                        )
                    }
                }
            }
        }
    }

    fun confirmLinkPasswordWithGoogleReauth(activityContext: Context) {
        val user = (authState.value as? AuthState.Authenticated)?.user ?: return
        val email = user.email ?: run {
            _uiState.update { it.copy(linkPasswordError = "No email address found on this account.") }
            return
        }
        val pwd = _uiState.value.linkPassword
        val confirmPwd = _uiState.value.linkPasswordConfirm
        val err = AuthValidator.validatePassword(pwd, isRegistration = true)
            ?: AuthValidator.validateConfirmPassword(pwd, confirmPwd)
        if (err != null) {
            _uiState.update { it.copy(linkPasswordError = err) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, linkPasswordError = null, errorMessage = null, infoMessage = null) }
            when (val cred = GoogleCredentialHelper.requestGoogleIdToken(activityContext)) {
                is AuthResult.Success -> {
                    handleLinkPasswordWithGoogleToken(email, pwd, cred.data)
                }
                is AuthResult.Error -> {
                    val isCancel = cred.errorCode == "GOOGLE_SIGN_IN_CANCELLED"
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            linkPasswordError = if (isCancel) null else cred.message
                        )
                    }
                }
            }
        }
    }

    /**
     * Exposed directly for deterministic JVM unit testing of Google reauth + password linking.
     */
    fun handleLinkPasswordWithGoogleToken(email: String, password: String, googleIdToken: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, linkPasswordError = null, errorMessage = null, infoMessage = null) }
            when (val res = authRepository.linkEmailPasswordWithGoogleReauth(email, password, googleIdToken)) {
                is AuthResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            showLinkPasswordDialog = false,
                            linkPassword = "",
                            linkPasswordConfirm = "",
                            linkPasswordRequiresReauth = false,
                            linkPasswordError = null,
                            infoMessage = "Password sign-in linked to your account. You can now sign in with Google or Email & Password using the same account."
                        )
                    }
                }
                is AuthResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            linkPasswordRequiresReauth = res.requiresReauth,
                            linkPasswordError = res.message
                        )
                    }
                }
            }
        }
    }

    fun resendVerificationEmail() {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            when (val res = authRepository.sendEmailVerification()) {
                is AuthResult.Success -> {
                    _uiState.update {
                        it.copy(isLoading = false, infoMessage = "Verification email sent. Please check your inbox.")
                    }
                }
                is AuthResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                }
            }
        }
    }

    fun refreshUserStatus() {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            when (val res = authRepository.reloadUser()) {
                is AuthResult.Success -> {
                    val msg = if (res.data.isEmailVerified) {
                        "Your email address is verified."
                    } else {
                        "Email is still unverified. Click the link in your inbox, then refresh again."
                    }
                    _uiState.update { it.copy(isLoading = false, infoMessage = msg) }
                }
                is AuthResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                }
            }
        }
    }

    fun signOut(context: Context? = null) {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            pendingGoogleIdTokenForLinking = null
            if (context != null) {
                GoogleCredentialHelper.clearCredentialState(context)
            }
            when (val res = authRepository.signOut()) {
                is AuthResult.Success -> {
                    _uiState.update {
                        AuthUiState(
                            infoMessage = "Signed out safely. Your local notes, bookmarks, highlights, and reading history are preserved."
                        )
                    }
                }
                is AuthResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                }
            }
        }
    }

    fun requestAccountDeletion() {
        _uiState.update { it.copy(showDeleteConfirmDialog = true, errorMessage = null) }
    }

    fun dismissDeleteConfirmDialog() {
        _uiState.update { it.copy(showDeleteConfirmDialog = false) }
    }

    fun confirmDeleteAccount() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(isLoading = true, showDeleteConfirmDialog = false, errorMessage = null, infoMessage = null)
            }
            when (val res = authRepository.deleteCurrentAccount()) {
                is AuthResult.Success -> {
                    _uiState.update {
                        AuthUiState(
                            infoMessage = "Your BibleNova AI account has been deleted. Local device data can be cleared separately in Settings."
                        )
                    }
                }
                is AuthResult.Error -> {
                    if (res.requiresReauth) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                showReauthDialog = true,
                                reauthPassword = "",
                                errorMessage = res.message
                            )
                        }
                    } else {
                        _uiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                    }
                }
            }
        }
    }

    fun dismissReauthDialog() {
        _uiState.update { it.copy(showReauthDialog = false, reauthPassword = "") }
    }

    fun onReauthPasswordChanged(value: String) {
        _uiState.update { it.copy(reauthPassword = value, errorMessage = null) }
    }

    fun confirmDeleteWithPassword() {
        val pwd = _uiState.value.reauthPassword
        val err = AuthValidator.validatePassword(pwd, isRegistration = false)
        if (err != null) {
            _uiState.update { it.copy(errorMessage = err) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            when (val res = authRepository.deleteAccountWithPassword(pwd)) {
                is AuthResult.Success -> {
                    _uiState.update {
                        AuthUiState(
                            infoMessage = "Your BibleNova AI account has been permanently deleted."
                        )
                    }
                }
                is AuthResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                }
            }
        }
    }

    fun confirmDeleteWithGoogle(activityContext: Context) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            when (val cred = GoogleCredentialHelper.requestGoogleIdToken(activityContext)) {
                is AuthResult.Success -> {
                    when (val res = authRepository.deleteAccountWithGoogleIdToken(cred.data)) {
                        is AuthResult.Success -> {
                            _uiState.update {
                                AuthUiState(
                                    infoMessage = "Your BibleNova AI account has been permanently deleted."
                                )
                            }
                        }
                        is AuthResult.Error -> {
                            _uiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                        }
                    }
                }
                is AuthResult.Error -> {
                    val isCancel = cred.errorCode == "GOOGLE_SIGN_IN_CANCELLED"
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = if (isCancel) null else cred.message)
                    }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        pendingGoogleIdTokenForLinking = null
    }
}

package com.biblevault.app.core.auth

import android.content.Context
import com.biblevault.app.data.local.dao.AiDao
import com.biblevault.app.data.remote.AiApiService
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

private const val RECENT_AUTH_MAX_AGE_SECONDS = 5 * 60L

/**
 * Production Firebase Authentication repository.
 *
 * Security & Data Guarantees:
 * - Never logs passwords, ID tokens, or credentials.
 * - Never creates silent or anonymous accounts automatically.
 * - Preserves all local Room/DataStore Bible notes, bookmarks, highlights, and history on sign-in/sign-out.
 * - Handles account linking explicitly to avoid accidental duplicate accounts.
 * - Enforces recent authentication before calling backend POST /api/v1/user/delete, avoids duplicate
 *   Firebase Auth deletion calls, and clears local account-scoped AI history ONLY after confirmed
 *   server-side deletion.
 */
@Singleton
class FirebaseAuthRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val aiApiServiceProvider: Provider<AiApiService>,
    private val aiDao: AiDao
) : AuthRepository {

    private val _authState = MutableStateFlow<AuthState>(AuthState.Initializing)
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    override val currentUser: AuthUser?
        get() = (_authState.value as? AuthState.Authenticated)?.user

    private val firebaseAuth: FirebaseAuth? by lazy {
        try {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                FirebaseAuth.getInstance()
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        val user = auth.currentUser
        _authState.value = if (user != null) {
            AuthState.Authenticated(user.toAuthUser())
        } else {
            AuthState.SignedOut
        }
    }

    init {
        val auth = firebaseAuth
        if (auth != null) {
            val initial = auth.currentUser
            _authState.value = if (initial != null) {
                AuthState.Authenticated(initial.toAuthUser())
            } else {
                AuthState.SignedOut
            }
            auth.addAuthStateListener(authStateListener)
        } else {
            _authState.value = AuthState.SignedOut
        }
    }

    override suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthUser> {
        val auth = firebaseAuth ?: return notInitializedError()
        return try {
            val result = auth.signInWithEmailAndPassword(email.trim(), password).await()
            val user = result.user ?: return AuthResult.Error(AuthValidator.mapErrorCode(null))
            val mapped = user.toAuthUser()
            _authState.value = AuthState.Authenticated(mapped)
            AuthResult.Success(mapped)
        } catch (e: Exception) {
            mapException(e, email.trim())
        }
    }

    override suspend fun registerWithEmail(
        displayName: String,
        email: String,
        password: String
    ): AuthResult<AuthUser> {
        val auth = firebaseAuth ?: return notInitializedError()
        val trimmedEmail = email.trim()
        val trimmedName = displayName.trim()
        return try {
            val result = auth.createUserWithEmailAndPassword(trimmedEmail, password).await()
            val user = result.user ?: return AuthResult.Error(AuthValidator.mapErrorCode(null))

            if (trimmedName.isNotBlank()) {
                try {
                    val profileUpdates = UserProfileChangeRequest.Builder()
                        .setDisplayName(trimmedName)
                        .build()
                    user.updateProfile(profileUpdates).await()
                } catch (_: Exception) {
                    // Non-fatal: account creation already succeeded
                }
            }

            try {
                user.sendEmailVerification().await()
            } catch (_: Exception) {
                // Non-fatal: user can resend verification email from Account screen
            }

            val mapped = user.toAuthUser()
            _authState.value = AuthState.Authenticated(mapped)
            AuthResult.Success(mapped)
        } catch (e: Exception) {
            mapException(e, trimmedEmail)
        }
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): AuthResult<AuthUser> {
        val auth = firebaseAuth ?: return notInitializedError()
        return try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            val result = auth.signInWithCredential(credential).await()
            val user = result.user ?: return AuthResult.Error(AuthValidator.mapErrorCode(null))
            val mapped = user.toAuthUser()
            _authState.value = AuthState.Authenticated(mapped)
            AuthResult.Success(mapped)
        } catch (e: Exception) {
            mapException(e)
        }
    }

    override suspend fun linkGoogleIdToken(idToken: String): AuthResult<AuthUser> {
        val auth = firebaseAuth ?: return notInitializedError()
        val current = auth.currentUser ?: return AuthResult.Error("Please sign in first to link Google.")
        return try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            val result = current.linkWithCredential(credential).await()
            val user = result.user ?: current
            val mapped = user.toAuthUser()
            _authState.value = AuthState.Authenticated(mapped)
            AuthResult.Success(mapped)
        } catch (e: Exception) {
            mapException(e, current.email)
        }
    }

    override suspend fun linkEmailPassword(email: String, password: String): AuthResult<AuthUser> {
        val auth = firebaseAuth ?: return notInitializedError()
        val current = auth.currentUser ?: return AuthResult.Error("Please sign in first to add a password.")
        val normalizedEmail = email.trim()
        val currentEmail = current.email?.trim()
        if (currentEmail.isNullOrBlank() || !currentEmail.equals(normalizedEmail, ignoreCase = true)) {
            return AuthResult.Error(
                message = "Password sign-in must use the same email address as your signed-in account.",
                errorCode = "ERROR_EMAIL_MISMATCH"
            )
        }
        if (current.providerData.any { it.providerId == AuthUser.PROVIDER_PASSWORD }) {
            return AuthResult.Error(
                message = "Password sign-in is already linked to this account.",
                errorCode = "ERROR_PROVIDER_ALREADY_LINKED"
            )
        }
        return try {
            val tokenResult = current.getIdToken(false).await()
            val authAgeSeconds = (System.currentTimeMillis() / 1000L) - tokenResult.authTimestamp
            if (tokenResult.authTimestamp <= 0L || authAgeSeconds > RECENT_AUTH_MAX_AGE_SECONDS) {
                return AuthResult.Error(
                    message = "For your security, please verify your Google sign-in again before adding a password.",
                    errorCode = "ERROR_REQUIRES_RECENT_LOGIN",
                    requiresReauth = true,
                    pendingEmail = currentEmail
                )
            }
            val credential = EmailAuthProvider.getCredential(currentEmail, password)
            val result = current.linkWithCredential(credential).await()
            val user = result.user ?: current
            try {
                user.reload().await()
                user.getIdToken(true).await()
            } catch (_: Exception) {
                // Non-fatal: linkWithCredential already succeeded preserving the same UID
            }
            val mapped = (auth.currentUser ?: user).toAuthUser()
            _authState.value = AuthState.Authenticated(mapped)
            AuthResult.Success(mapped)
        } catch (e: Exception) {
            mapException(e, currentEmail)
        }
    }

    override suspend fun linkEmailPasswordWithGoogleReauth(
        email: String,
        password: String,
        googleIdToken: String
    ): AuthResult<AuthUser> {
        val auth = firebaseAuth ?: return notInitializedError()
        val current = auth.currentUser ?: return AuthResult.Error("Please sign in first to add a password.")
        val normalizedEmail = email.trim()
        val currentEmail = current.email?.trim()
        if (currentEmail.isNullOrBlank() || !currentEmail.equals(normalizedEmail, ignoreCase = true)) {
            return AuthResult.Error(
                message = "Password sign-in must use the same email address as your signed-in account.",
                errorCode = "ERROR_EMAIL_MISMATCH"
            )
        }
        if (current.providerData.any { it.providerId == AuthUser.PROVIDER_PASSWORD }) {
            return AuthResult.Error(
                message = "Password sign-in is already linked to this account.",
                errorCode = "ERROR_PROVIDER_ALREADY_LINKED"
            )
        }
        return try {
            val googleCredential = GoogleAuthProvider.getCredential(googleIdToken, null)
            current.reauthenticate(googleCredential).await()
            val emailCredential = EmailAuthProvider.getCredential(currentEmail, password)
            val result = current.linkWithCredential(emailCredential).await()
            val user = result.user ?: current
            try {
                user.reload().await()
                user.getIdToken(true).await()
            } catch (_: Exception) {
                // Non-fatal: reauth + linkWithCredential already succeeded preserving the same UID
            }
            val mapped = (auth.currentUser ?: user).toAuthUser()
            _authState.value = AuthState.Authenticated(mapped)
            AuthResult.Success(mapped)
        } catch (e: Exception) {
            mapException(e, currentEmail)
        }
    }

    override suspend fun sendEmailVerification(): AuthResult<Unit> {
        val auth = firebaseAuth ?: return notInitializedError()
        val user = auth.currentUser ?: return AuthResult.Error("Please sign in first.")
        return try {
            user.sendEmailVerification().await()
            AuthResult.Success(Unit)
        } catch (e: Exception) {
            mapException(e, user.email)
        }
    }

    override suspend fun reloadUser(): AuthResult<AuthUser> {
        val auth = firebaseAuth ?: return notInitializedError()
        val user = auth.currentUser ?: return AuthResult.Error("Please sign in first.")
        return try {
            user.reload().await()
            val refreshed = auth.currentUser ?: return AuthResult.Error("Session expired. Please sign in again.")
            val mapped = refreshed.toAuthUser()
            _authState.value = AuthState.Authenticated(mapped)
            AuthResult.Success(mapped)
        } catch (e: Exception) {
            mapException(e, user.email)
        }
    }

    override suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit> {
        val auth = firebaseAuth ?: return notInitializedError()
        val trimmedEmail = email.trim()
        val validationError = AuthValidator.validateEmail(trimmedEmail)
        if (validationError != null) {
            return AuthResult.Error(validationError, errorCode = "ERROR_INVALID_EMAIL")
        }
        return try {
            auth.sendPasswordResetEmail(trimmedEmail).await()
            AuthResult.Success(Unit)
        } catch (e: Exception) {
            mapException(e, trimmedEmail)
        }
    }

    override suspend fun getIdToken(forceRefresh: Boolean): String? {
        val user = firebaseAuth?.currentUser ?: return null
        return try {
            user.getIdToken(forceRefresh).await()?.token
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun signOut(): AuthResult<Unit> {
        return try {
            firebaseAuth?.signOut()
            _authState.value = AuthState.SignedOut
            AuthResult.Success(Unit)
        } catch (e: Exception) {
            mapException(e)
        }
    }

    override suspend fun deleteCurrentAccount(): AuthResult<Unit> {
        val auth = firebaseAuth ?: return notInitializedError()
        val user = auth.currentUser ?: return AuthResult.Error("No signed-in account found.")
        return try {
            val tokenResult = user.getIdToken(false).await()
            val authAgeSeconds = (System.currentTimeMillis() / 1000L) - tokenResult.authTimestamp
            if (tokenResult.authTimestamp <= 0L || authAgeSeconds > RECENT_AUTH_MAX_AGE_SECONDS) {
                return AuthResult.Error(
                    message = AuthValidator.mapErrorCode("ERROR_REQUIRES_RECENT_LOGIN"),
                    errorCode = "ERROR_REQUIRES_RECENT_LOGIN",
                    requiresReauth = true,
                    pendingEmail = user.email
                )
            }
            executeConfirmedServerDeletion(auth, user)
        } catch (e: Exception) {
            mapException(e, user.email)
        }
    }

    override suspend fun deleteAccountWithPassword(password: String): AuthResult<Unit> {
        val auth = firebaseAuth ?: return notInitializedError()
        val user = auth.currentUser ?: return AuthResult.Error("No signed-in account found.")
        val email = user.email ?: return AuthResult.Error("No email address associated with this account.")
        return try {
            val credential = EmailAuthProvider.getCredential(email, password)
            user.reauthenticate(credential).await()
            user.getIdToken(true).await()
            executeConfirmedServerDeletion(auth, user)
        } catch (e: Exception) {
            mapException(e, email)
        }
    }

    override suspend fun deleteAccountWithGoogleIdToken(idToken: String): AuthResult<Unit> {
        val auth = firebaseAuth ?: return notInitializedError()
        val user = auth.currentUser ?: return AuthResult.Error("No signed-in account found.")
        return try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            user.reauthenticate(credential).await()
            user.getIdToken(true).await()
            executeConfirmedServerDeletion(auth, user)
        } catch (e: Exception) {
            mapException(e, user.email)
        }
    }

    /**
     * Calls the authenticated backend POST /api/v1/user/delete endpoint as the single owner
     * of Firebase Auth + server-side Firestore deletion (no duplicate client user.delete() call).
     * Clears local account-scoped AI history ONLY after confirmed server-side deletion.
     */
    private suspend fun executeConfirmedServerDeletion(
        auth: FirebaseAuth,
        user: FirebaseUser
    ): AuthResult<Unit> {
        val uid = user.uid
        val response = try {
            aiApiServiceProvider.get().deleteAccount()
        } catch (_: Exception) {
            return AuthResult.Error(
                message = "Unable to reach the server to complete account deletion. Your local data was preserved — please try again when online.",
                errorCode = "DELETION_NETWORK_ERROR"
            )
        }

        if (response.code() == 401) {
            return AuthResult.Error(
                message = AuthValidator.mapErrorCode("ERROR_REQUIRES_RECENT_LOGIN"),
                errorCode = "ERROR_REQUIRES_RECENT_LOGIN",
                requiresReauth = true,
                pendingEmail = user.email
            )
        }

        val body = response.body()
        if (!response.isSuccessful || body == null || !body.success || body.deleted?.firebaseAuthDeleted != true) {
            val errJson = try {
                response.errorBody()?.string()?.let { JSONObject(it) }
            } catch (_: Exception) {
                null
            }
            val errCode = body?.errorCode ?: errJson?.optString("errorCode").orEmpty().ifBlank { "DELETION_FAILED" }
            val errMsg = body?.message
                ?: errJson?.optString("message").orEmpty().ifBlank {
                    if (errCode == "DELETION_PARTIAL_FAILURE") {
                        "Your server data was removed, but account deletion could not finish. Please retry safely."
                    } else {
                        "Account deletion could not be confirmed by the server. Please try again."
                    }
                }
            return AuthResult.Error(
                message = errMsg,
                errorCode = errCode
            )
        }

        // Confirmed server-side deletion succeeded: clear only this user's local account-scoped AI history.
        // Shared offline Bible, bookmarks, notes, highlights, and other accounts' chats remain intact.
        try {
            aiDao.deleteMessagesForUser(uid)
            aiDao.deleteConversationsForUser(uid)
        } catch (_: Exception) {
            // Best-effort local cleanup after confirmed remote deletion; do not fail account deletion status.
        }
        try {
            auth.signOut()
        } catch (_: Exception) {
            // Remote auth record is already deleted; local session state will still transition to SignedOut.
        }
        _authState.value = AuthState.SignedOut
        return AuthResult.Success(Unit)
    }

    private fun notInitializedError(): AuthResult.Error {
        return AuthResult.Error(
            message = AuthValidator.mapErrorCode("AUTH_NOT_INITIALIZED"),
            errorCode = "AUTH_NOT_INITIALIZED"
        )
    }

    private fun mapException(e: Exception, fallbackEmail: String? = null): AuthResult.Error {
        return when (e) {
            is FirebaseAuthUserCollisionException -> {
                val code = e.errorCode
                AuthResult.Error(
                    message = AuthValidator.mapErrorCode(code),
                    errorCode = code,
                    needsAccountLinking = code == "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL",
                    pendingEmail = e.email ?: fallbackEmail
                )
            }
            is FirebaseAuthException -> {
                val code = e.errorCode
                AuthResult.Error(
                    message = AuthValidator.mapErrorCode(code),
                    errorCode = code,
                    requiresReauth = code == "ERROR_REQUIRES_RECENT_LOGIN",
                    needsAccountLinking = code == "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL",
                    pendingEmail = fallbackEmail
                )
            }
            is FirebaseTooManyRequestsException -> AuthResult.Error(
                message = AuthValidator.mapErrorCode("ERROR_TOO_MANY_REQUESTS"),
                errorCode = "ERROR_TOO_MANY_REQUESTS"
            )
            is FirebaseNetworkException -> AuthResult.Error(
                message = AuthValidator.mapErrorCode("ERROR_NETWORK_REQUEST_FAILED"),
                errorCode = "ERROR_NETWORK_REQUEST_FAILED"
            )
            else -> AuthResult.Error(
                message = AuthValidator.mapErrorCode(null),
                errorCode = "UNKNOWN"
            )
        }
    }

    private fun FirebaseUser.toAuthUser(): AuthUser {
        val providers = providerData
            .map { it.providerId }
            .filter { it == AuthUser.PROVIDER_GOOGLE || it == AuthUser.PROVIDER_PASSWORD }
            .toSet()
        return AuthUser(
            uid = uid,
            email = email,
            displayName = displayName,
            photoUrl = photoUrl?.toString(),
            isEmailVerified = isEmailVerified,
            providerIds = providers
        )
    }
}

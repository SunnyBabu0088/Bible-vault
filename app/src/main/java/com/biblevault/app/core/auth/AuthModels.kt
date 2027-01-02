package com.biblevault.app.core.auth

/**
 * Sanitized authenticated user representation exposed to UI and ViewModels.
 * Never holds passwords, refresh tokens, or raw ID tokens.
 */
data class AuthUser(
    val uid: String,
    val email: String?,
    val displayName: String?,
    val photoUrl: String?,
    val isEmailVerified: Boolean,
    val providerIds: Set<String>
) {
    val hasGoogleProvider: Boolean
        get() = PROVIDER_GOOGLE in providerIds

    val hasPasswordProvider: Boolean
        get() = PROVIDER_PASSWORD in providerIds

    val displayLabel: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "BibleNova AI Reader"

    companion object {
        const val PROVIDER_GOOGLE = "google.com"
        const val PROVIDER_PASSWORD = "password"
    }
}

sealed interface AuthState {
    object Initializing : AuthState
    object SignedOut : AuthState
    data class Authenticated(val user: AuthUser) : AuthState
}

sealed class AuthResult<out T> {
    data class Success<out T>(val data: T) : AuthResult<T>()
    data class Error(
        val message: String,
        val errorCode: String? = null,
        val requiresReauth: Boolean = false,
        val needsAccountLinking: Boolean = false,
        val pendingEmail: String? = null
    ) : AuthResult<Nothing>()
}

enum class DuplicateAccountAction {
    SIGN_IN_DIRECT,
    LINK_GOOGLE_TO_EXISTING_PASSWORD,
    LINK_PASSWORD_TO_EXISTING_GOOGLE
}

/**
 * Pure-JVM validation and Firebase Auth error mapping helpers.
 * Safe for unit testing without Android framework dependencies.
 */
object AuthValidator {
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    const val MIN_PASSWORD_LENGTH = 6

    fun validateDisplayName(displayName: String): String? {
        val trimmed = displayName.trim()
        if (trimmed.length > 60) {
            return "Display name must be 60 characters or fewer."
        }
        return null
    }

    fun validateEmail(email: String): String? {
        val trimmed = email.trim()
        if (trimmed.isBlank()) {
            return "Please enter your email address."
        }
        if (!EMAIL_REGEX.matches(trimmed)) {
            return "Please enter a valid email address."
        }
        return null
    }

    fun validatePassword(password: String, isRegistration: Boolean): String? {
        if (password.isBlank()) {
            return "Please enter your password."
        }
        if (isRegistration && password.length < MIN_PASSWORD_LENGTH) {
            return "Password must be at least $MIN_PASSWORD_LENGTH characters long."
        }
        return null
    }

    fun validateConfirmPassword(password: String, confirmPassword: String): String? {
        if (confirmPassword.isBlank()) {
            return "Please confirm your password."
        }
        if (password != confirmPassword) {
            return "Passwords do not match."
        }
        return null
    }

    fun decideDuplicateAccountAction(
        existingProviders: Set<String>,
        incomingProvider: String
    ): DuplicateAccountAction {
        if (incomingProvider in existingProviders) {
            return DuplicateAccountAction.SIGN_IN_DIRECT
        }
        return when {
            incomingProvider == AuthUser.PROVIDER_GOOGLE && AuthUser.PROVIDER_PASSWORD in existingProviders ->
                DuplicateAccountAction.LINK_GOOGLE_TO_EXISTING_PASSWORD
            incomingProvider == AuthUser.PROVIDER_PASSWORD && AuthUser.PROVIDER_GOOGLE in existingProviders ->
                DuplicateAccountAction.LINK_PASSWORD_TO_EXISTING_GOOGLE
            else -> DuplicateAccountAction.SIGN_IN_DIRECT
        }
    }

    /**
     * Maps Firebase Authentication error codes to user-friendly, non-sensitive messages.
     * Never exposes internal tokens, stack traces, or raw account secrets.
     */
    fun mapErrorCode(errorCode: String?): String {
        return when (errorCode) {
            "ERROR_INVALID_EMAIL" ->
                "Please enter a valid email address."
            "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" ->
                "Incorrect email or password. Please try again."
            "ERROR_USER_NOT_FOUND" ->
                "No account found with that email address."
            "ERROR_USER_DISABLED" ->
                "This account has been disabled. Contact support@biblenovaai.website for help."
            "ERROR_EMAIL_ALREADY_IN_USE" ->
                "An account with this email already exists. Try signing in instead."
            "ERROR_WEAK_PASSWORD" ->
                "Please choose a stronger password (at least $MIN_PASSWORD_LENGTH characters)."
            "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" ->
                "An account with this email already exists using another sign-in method. Sign in with your existing method to link Google without creating a duplicate account."
            "ERROR_CREDENTIAL_ALREADY_IN_USE" ->
                "This sign-in credential is already linked to another BibleNova AI account."
            "ERROR_PROVIDER_ALREADY_LINKED" ->
                "This sign-in method is already linked to your account."
            "ERROR_REQUIRES_RECENT_LOGIN" ->
                "For your security, please verify your identity again to continue."
            "ERROR_TOO_MANY_REQUESTS" ->
                "Too many attempts. Please wait a few minutes and try again."
            "ERROR_NETWORK_REQUEST_FAILED" ->
                "Network error. Check your internet connection and try again."
            "AUTH_NOT_INITIALIZED" ->
                "Authentication service is not available right now. Please try again later."
            "GOOGLE_CONFIG_MISSING" ->
                "Google Sign-In is waiting for the updated google-services.json with OAuth client configuration from Firebase Console."
            "GOOGLE_SIGN_IN_CANCELLED" ->
                "Google Sign-In was cancelled."
            else ->
                "Authentication failed. Please try again."
        }
    }
}

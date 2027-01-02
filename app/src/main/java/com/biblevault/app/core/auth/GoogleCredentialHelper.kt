package com.biblevault.app.core.auth

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Wraps Android Credential Manager to obtain a Google ID Token for Firebase Authentication.
 *
 * Security notes:
 * - Reads `default_web_client_id` dynamically from generated `google-services.json` resources.
 * - Never fabricates or hardcodes an OAuth client ID.
 * - Uses a cryptographically random SHA-256 nonce per sign-in request.
 * - Never logs ID tokens or nonces.
 */
object GoogleCredentialHelper {

    fun resolveWebClientId(context: Context): String? {
        val resId = context.resources.getIdentifier(
            "default_web_client_id",
            "string",
            context.packageName
        )
        if (resId == 0) return null
        return runCatching { context.getString(resId).trim() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    fun isGoogleSignInConfigured(context: Context): Boolean {
        return resolveWebClientId(context) != null
    }

    suspend fun requestGoogleIdToken(
        activityContext: Context,
        filterByAuthorizedAccounts: Boolean = false
    ): AuthResult<String> {
        val serverClientId = resolveWebClientId(activityContext)
            ?: return AuthResult.Error(
                message = AuthValidator.mapErrorCode("GOOGLE_CONFIG_MISSING"),
                errorCode = "GOOGLE_CONFIG_MISSING"
            )

        val rawNonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val hashedNonce = MessageDigest.getInstance("SHA-256")
            .digest(rawNonce)
            .joinToString("") { "%02x".format(it) }

        val googleIdOption = GetGoogleIdOption.Builder()
            .setServerClientId(serverClientId)
            .setFilterByAuthorizedAccounts(filterByAuthorizedAccounts)
            .setAutoSelectEnabled(false)
            .setNonce(hashedNonce)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        val credentialManager = CredentialManager.create(activityContext)
        return try {
            val response = credentialManager.getCredential(
                request = request,
                context = activityContext
            )
            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                AuthResult.Success(googleIdTokenCredential.idToken)
            } else {
                AuthResult.Error("Unexpected credential type returned. Please try again.")
            }
        } catch (_: GetCredentialCancellationException) {
            AuthResult.Error(
                message = AuthValidator.mapErrorCode("GOOGLE_SIGN_IN_CANCELLED"),
                errorCode = "GOOGLE_SIGN_IN_CANCELLED"
            )
        } catch (_: NoCredentialException) {
            AuthResult.Error("No Google account found on this device. Please add a Google account or use Email & Password.")
        } catch (_: GoogleIdTokenParsingException) {
            AuthResult.Error("Unable to verify Google credential. Please try again.")
        } catch (_: GetCredentialException) {
            AuthResult.Error("Google Sign-In could not be completed. Please try again or use Email & Password.")
        } catch (_: Exception) {
            AuthResult.Error("Google Sign-In failed. Please try again.")
        }
    }

    suspend fun clearCredentialState(context: Context) {
        try {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Exception) {
            // Safe cleanup best effort
        }
    }
}

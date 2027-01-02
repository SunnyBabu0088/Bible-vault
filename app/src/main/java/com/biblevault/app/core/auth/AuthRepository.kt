package com.biblevault.app.core.auth

import kotlinx.coroutines.flow.StateFlow

interface AuthRepository {
    val authState: StateFlow<AuthState>
    val currentUser: AuthUser?

    suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthUser>
    suspend fun registerWithEmail(displayName: String, email: String, password: String): AuthResult<AuthUser>
    suspend fun signInWithGoogleIdToken(idToken: String): AuthResult<AuthUser>
    suspend fun linkGoogleIdToken(idToken: String): AuthResult<AuthUser>
    suspend fun linkEmailPassword(email: String, password: String): AuthResult<AuthUser>
    suspend fun linkEmailPasswordWithGoogleReauth(email: String, password: String, googleIdToken: String): AuthResult<AuthUser>
    suspend fun sendEmailVerification(): AuthResult<Unit>
    suspend fun reloadUser(): AuthResult<AuthUser>
    suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit>
    suspend fun getIdToken(forceRefresh: Boolean = false): String?
    suspend fun signOut(): AuthResult<Unit>
    suspend fun deleteCurrentAccount(): AuthResult<Unit>
    suspend fun deleteAccountWithPassword(password: String): AuthResult<Unit>
    suspend fun deleteAccountWithGoogleIdToken(idToken: String): AuthResult<Unit>
}

package com.biblevault.app.feature.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.core.auth.AuthState
import com.biblevault.app.core.auth.AuthUser
import com.biblevault.app.core.navigation.BrandGradient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(
    onNavigateBack: () -> Unit,
    viewModel: AuthViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val authState by viewModel.authState.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val scrollState = rememberScrollState()

    var passwordVisible by remember { mutableStateOf(false) }
    var confirmPasswordVisible by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0.dp),
                title = {
                    Text(
                        text = if (authState is AuthState.Authenticated) "Account" else "Sign In",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Brand Badge
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(BrandGradient),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }

            Spacer(Modifier.height(14.dp))

            // Status / Feedback Banners
            uiState.infoMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.CheckCircleOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            uiState.errorMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            when (val state = authState) {
                is AuthState.Initializing -> {
                    Spacer(Modifier.height(32.dp))
                    CircularProgressIndicator()
                }

                is AuthState.Authenticated -> {
                    AuthenticatedAccountSection(
                        user = state.user,
                        isLoading = uiState.isLoading,
                        onSendVerification = viewModel::resendVerificationEmail,
                        onRefreshStatus = viewModel::refreshUserStatus,
                        onLinkGoogle = { viewModel.linkGoogleAccount(context) },
                        onLinkPassword = viewModel::openLinkPasswordDialog,
                        onSignOut = { viewModel.signOut(context) },
                        onDeleteAccount = viewModel::requestAccountDeletion
                    )
                }

                is AuthState.SignedOut -> {
                    SignedOutAuthSection(
                        uiState = uiState,
                        passwordVisible = passwordVisible,
                        confirmPasswordVisible = confirmPasswordVisible,
                        onTogglePasswordVisible = { passwordVisible = !passwordVisible },
                        onToggleConfirmVisible = { confirmPasswordVisible = !confirmPasswordVisible },
                        onModeChange = viewModel::setMode,
                        onDisplayNameChange = viewModel::onDisplayNameChanged,
                        onEmailChange = viewModel::onEmailChanged,
                        onPasswordChange = viewModel::onPasswordChanged,
                        onConfirmPasswordChange = viewModel::onConfirmPasswordChanged,
                        onSubmit = viewModel::submitEmailForm,
                        onGoogleSignIn = { viewModel.startGoogleSignIn(context) },
                        onContinueOffline = onNavigateBack
                    )
                }
            }
        }
    }

    // Delete Account Confirmation Dialog
    if (uiState.showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDeleteConfirmDialog,
            icon = {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            },
            title = { Text("Delete Account?") },
            text = {
                Text(
                    "This permanently deletes your BibleNova AI sign-in account. Your local Bible notes, bookmarks, and highlights remain on this device unless you clear them separately in Settings."
                )
            },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmDeleteAccount,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete Account")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDeleteConfirmDialog) {
                    Text("Cancel")
                }
            }
        )
    }

    // Reauthentication Dialog for Account Deletion
    if (uiState.showReauthDialog) {
        val currentUser = (authState as? AuthState.Authenticated)?.user
        AlertDialog(
            onDismissRequest = viewModel::dismissReauthDialog,
            title = { Text("Verify Identity to Delete") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "For security, confirm your identity before permanently deleting your account.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (currentUser?.hasPasswordProvider == true) {
                        OutlinedTextField(
                            value = uiState.reauthPassword,
                            onValueChange = viewModel::onReauthPasswordChanged,
                            label = { Text("Current Password") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (currentUser?.hasGoogleProvider == true) {
                        OutlinedButton(
                            onClick = { viewModel.confirmDeleteWithGoogle(context) },
                            enabled = !uiState.isLoading,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Verify with Google & Delete")
                        }
                    }
                }
            },
            confirmButton = {
                if (currentUser?.hasPasswordProvider == true) {
                    Button(
                        onClick = viewModel::confirmDeleteWithPassword,
                        enabled = !uiState.isLoading,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Confirm & Delete")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissReauthDialog) {
                    Text("Cancel")
                }
            }
        )
    }

    // Link Email & Password Dialog (for Google-only accounts)
    if (uiState.showLinkPasswordDialog) {
        val linkTargetUser = (authState as? AuthState.Authenticated)?.user
        var linkPasswordVisible by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = viewModel::dismissLinkPasswordDialog,
            title = { Text("Add Password Sign-In") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Set a separate password for ${linkTargetUser?.email ?: "your account"} so you can sign in with email and password while keeping Google Sign-In, your account data, and your verified status.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = uiState.linkPassword,
                        onValueChange = viewModel::onLinkPasswordChanged,
                        label = { Text("New Password (6+ characters)") },
                        singleLine = true,
                        enabled = !uiState.isLoading,
                        visualTransformation = if (linkPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { linkPasswordVisible = !linkPasswordVisible }) {
                                Icon(
                                    if (linkPasswordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (linkPasswordVisible) "Hide password" else "Show password"
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = uiState.linkPasswordConfirm,
                        onValueChange = viewModel::onLinkPasswordConfirmChanged,
                        label = { Text("Confirm Password") },
                        singleLine = true,
                        enabled = !uiState.isLoading,
                        visualTransformation = if (linkPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    uiState.linkPasswordError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (uiState.linkPasswordRequiresReauth && linkTargetUser?.hasGoogleProvider == true) {
                        OutlinedButton(
                            onClick = { viewModel.confirmLinkPasswordWithGoogleReauth(context) },
                            enabled = !uiState.isLoading,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Verify with Google & Link Password")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmLinkEmailPassword,
                    enabled = !uiState.isLoading
                ) {
                    Text(if (uiState.isLoading) "Linking..." else "Link Password")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissLinkPasswordDialog) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SignedOutAuthSection(
    uiState: AuthUiState,
    passwordVisible: Boolean,
    confirmPasswordVisible: Boolean,
    onTogglePasswordVisible: () -> Unit,
    onToggleConfirmVisible: () -> Unit,
    onModeChange: (AuthMode) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onConfirmPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onGoogleSignIn: () -> Unit,
    onContinueOffline: () -> Unit
) {
    Text(
        text = when (uiState.mode) {
            AuthMode.SIGN_IN -> "Sign in to BibleNova AI"
            AuthMode.REGISTER -> "Create Your Account"
            AuthMode.FORGOT_PASSWORD -> "Reset Your Password"
        },
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center
    )

    Spacer(Modifier.height(6.dp))

    Text(
        text = "Your offline Bible, notes, bookmarks, and highlights remain completely safe on this device.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center
    )

    Spacer(Modifier.height(18.dp))

    if (uiState.pendingLinkEmail != null) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
        ) {
            Text(
                text = "Sign in with your password for ${uiState.pendingLinkEmail} to link Google to the same account.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(12.dp)
            )
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (uiState.mode != AuthMode.FORGOT_PASSWORD) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = uiState.mode == AuthMode.SIGN_IN,
                        onClick = { onModeChange(AuthMode.SIGN_IN) },
                        shape = SegmentedButtonDefaults.itemShape(0, 2)
                    ) { Text("Sign In") }
                    SegmentedButton(
                        selected = uiState.mode == AuthMode.REGISTER,
                        onClick = { onModeChange(AuthMode.REGISTER) },
                        shape = SegmentedButtonDefaults.itemShape(1, 2)
                    ) { Text("Create Account") }
                }
            }

            if (uiState.mode == AuthMode.REGISTER) {
                OutlinedTextField(
                    value = uiState.displayName,
                    onValueChange = onDisplayNameChange,
                    label = { Text("Display Name (optional)") },
                    leadingIcon = { Icon(Icons.Rounded.PersonOutline, contentDescription = null) },
                    singleLine = true,
                    enabled = !uiState.isLoading,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = uiState.email,
                onValueChange = onEmailChange,
                label = { Text("Email Address") },
                leadingIcon = { Icon(Icons.Rounded.Email, contentDescription = null) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                singleLine = true,
                enabled = !uiState.isLoading,
                modifier = Modifier.fillMaxWidth()
            )

            if (uiState.mode != AuthMode.FORGOT_PASSWORD) {
                OutlinedTextField(
                    value = uiState.password,
                    onValueChange = onPasswordChange,
                    label = { Text("Password") },
                    leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = onTogglePasswordVisible) {
                            Icon(
                                if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (passwordVisible) "Hide password" else "Show password"
                            )
                        }
                    },
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    enabled = !uiState.isLoading,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (uiState.mode == AuthMode.REGISTER) {
                OutlinedTextField(
                    value = uiState.confirmPassword,
                    onValueChange = onConfirmPasswordChange,
                    label = { Text("Confirm Password") },
                    leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = onToggleConfirmVisible) {
                            Icon(
                                if (confirmPasswordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (confirmPasswordVisible) "Hide password" else "Show password"
                            )
                        }
                    },
                    visualTransformation = if (confirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    enabled = !uiState.isLoading,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (uiState.mode == AuthMode.SIGN_IN) {
                TextButton(
                    onClick = { onModeChange(AuthMode.FORGOT_PASSWORD) },
                    enabled = !uiState.isLoading,
                    modifier = Modifier.align(Alignment.End),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                ) {
                    Text("Forgot password?", style = MaterialTheme.typography.labelMedium)
                }
            }

            Button(
                onClick = onSubmit,
                enabled = !uiState.isLoading,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) {
                if (uiState.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text(
                        text = when (uiState.mode) {
                            AuthMode.SIGN_IN -> "Sign In"
                            AuthMode.REGISTER -> "Create Account"
                            AuthMode.FORGOT_PASSWORD -> "Send Reset Email"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (uiState.mode == AuthMode.FORGOT_PASSWORD) {
                TextButton(
                    onClick = { onModeChange(AuthMode.SIGN_IN) },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("Back to Sign In")
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                ) {
                    HorizontalDivider(modifier = Modifier.weight(1f))
                    Text(
                        text = "  OR  ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider(modifier = Modifier.weight(1f))
                }

                OutlinedButton(
                    onClick = onGoogleSignIn,
                    enabled = !uiState.isLoading,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AccountCircle,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Continue with Google", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    Spacer(Modifier.height(14.dp))

    TextButton(onClick = onContinueOffline) {
        Text("Continue Reading Offline")
    }
}

@Composable
private fun AuthenticatedAccountSection(
    user: AuthUser,
    isLoading: Boolean,
    onSendVerification: () -> Unit,
    onRefreshStatus: () -> Unit,
    onLinkGoogle: () -> Unit,
    onLinkPassword: () -> Unit,
    onSignOut: () -> Unit,
    onDeleteAccount: () -> Unit
) {
    Text(
        text = user.displayLabel,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold
    )
    Text(
        text = user.email ?: "",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(Modifier.height(10.dp))

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (user.isEmailVerified) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.tertiaryContainer
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (user.isEmailVerified) Icons.Rounded.VerifiedUser else Icons.Rounded.MarkEmailUnread,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (user.isEmailVerified) "Email Verified" else "Email Not Verified",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    Spacer(Modifier.height(16.dp))

    if (!user.isEmailVerified && user.email != null) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Please verify your email address to protect your account and recover access anytime.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onSendVerification, enabled = !isLoading) {
                        Text("Resend Email")
                    }
                    TextButton(onClick = onRefreshStatus, enabled = !isLoading) {
                        Text("Refresh Status")
                    }
                }
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "LINKED SIGN-IN METHODS",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )

            if (user.hasGoogleProvider) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Google Account linked", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                OutlinedButton(
                    onClick = onLinkGoogle,
                    enabled = !isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Link Google Account")
                }
            }

            if (user.hasPasswordProvider) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Email & Password linked", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                OutlinedButton(
                    onClick = onLinkPassword,
                    enabled = !isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add Email & Password Sign-In")
                }
            }
        }
    }

    Spacer(Modifier.height(16.dp))

    OutlinedButton(
        onClick = onSignOut,
        enabled = !isLoading,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().height(48.dp)
    ) {
        Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Sign Out", fontWeight = FontWeight.SemiBold)
    }

    Spacer(Modifier.height(10.dp))

    TextButton(
        onClick = onDeleteAccount,
        enabled = !isLoading,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    ) {
        Text("Delete Account")
    }
}

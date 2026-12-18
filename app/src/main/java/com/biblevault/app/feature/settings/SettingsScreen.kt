package com.biblevault.app.feature.settings

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.core.ads.ConsentManager
import com.biblevault.app.feature.upgrade.BillingViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit = {},
    onNavigateToAppearance: () -> Unit = {},
    onNavigateToUpgrade: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
    billingViewModel: BillingViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val deletionState by viewModel.deletionState.collectAsState()

    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showAiClearConfirmDialog by remember { mutableStateOf(false) }
    var showNotesClearConfirmDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showTermsDialog by remember { mutableStateOf(false) }
    var showTesterFeedbackDialog by remember { mutableStateOf(false) }
    var feedbackFeature by remember { mutableStateOf("Bible Reader") }
    var feedbackSeverity by remember { mutableStateOf("Normal") }
    var feedbackSteps by remember { mutableStateOf("") }
    var feedbackExpected by remember { mutableStateOf("") }
    var feedbackActual by remember { mutableStateOf("") }
    var showFeedbackSuccessDialog by remember { mutableStateOf(false) }

    // External deletion URL (Google Play external account deletion requirement)
    val webDeletionUrl = "https://biblevault.app/data-deletion"

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0.dp),
                title = {
                    Text(
                        "Settings & About",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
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
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ── Section 1: Appearance & Reading ──────────────────────
            item {
                Text(
                    text = "DISPLAY & PREFERENCES",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    SettingsRow(
                        title = "Appearance & Themes",
                        subtitle = "Light/Dark mode, 8 sacred color palettes",
                        icon = Icons.Rounded.Palette,
                        onClick = onNavigateToAppearance
                    )
                }
            }

            // ── Section 2: Bible Translations & Licenses (Phase 8) ────
            item {
                Text(
                    text = "BIBLE TRANSLATIONS & COPYRIGHT",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Column {
                        SettingsRow(
                            title = "Bible Translations & Licenses",
                            subtitle = "King James Version (KJV) & Telugu Bible",
                            icon = Icons.Rounded.MenuBook,
                            onClick = { showLicensesDialog = true }
                        )
                    }
                }
            }

            // ── Section 3: Data Safety & Account Deletion (Phase 11) ───
            item {
                Text(
                    text = "DATA MANAGEMENT & PRIVACY",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Column {
                        SettingsRow(
                            title = "Manage Subscriptions",
                            subtitle = "View, change, or cancel in Google Play Store",
                            icon = Icons.Rounded.CardMembership,
                            onClick = { billingViewModel.manageSubscriptions(context) }
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        SettingsRow(
                            title = "Clear AI Chat History",
                            subtitle = "Permanently remove all saved Bible AI conversations",
                            icon = Icons.Rounded.AutoAwesome,
                            onClick = { showAiClearConfirmDialog = true }
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        SettingsRow(
                            title = "Clear Notes & Bookmarks",
                            subtitle = "Delete all verse notes, bookmarks, and highlights",
                            icon = Icons.Rounded.BookmarkRemove,
                            onClick = { showNotesClearConfirmDialog = true }
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        SettingsRow(
                            title = "Delete All Account Data & Reset",
                            subtitle = "Permanently wipe all user notes, bookmarks, and local data",
                            icon = Icons.Rounded.DeleteForever,
                            iconTint = MaterialTheme.colorScheme.error,
                            onClick = { showDeleteConfirmDialog = true }
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        SettingsRow(
                            title = "Web Data Deletion Request",
                            subtitle = "Google Play external account & data deletion resource",
                            icon = Icons.AutoMirrored.Rounded.OpenInNew,
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(webDeletionUrl))
                                context.startActivity(intent)
                            }
                        )
                    }
                }
            }

            // ── Section 4: Closed Testing & Feedback ──────────────────
            item {
                Text(
                    text = "CLOSED TESTING & FEEDBACK",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Column {
                        SettingsRow(
                            title = "Submit Tester Feedback",
                            subtitle = "Report bugs, steps to reproduce, or feature feedback",
                            icon = Icons.Rounded.BugReport,
                            onClick = { showTesterFeedbackDialog = true }
                        )
                    }
                }
            }

            // ── Section 5: Legal & Policy Disclosures (Phase 10) ──────
            item {
                Text(
                    text = "LEGAL & POLICIES",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Column {
                        SettingsRow(
                            title = "Privacy Policy",
                            subtitle = "Data collection and safety disclosures",
                            icon = Icons.Rounded.Policy,
                            onClick = { showPrivacyDialog = true }
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        SettingsRow(
                            title = "Terms of Service",
                            subtitle = "Usage terms, AI guidelines, and disclaimers",
                            icon = Icons.Rounded.Gavel,
                            onClick = { showTermsDialog = true }
                        )
                        val isPrivacyOptionsRequired by ConsentManager.isPrivacyOptionsRequired.collectAsState()
                        if (isPrivacyOptionsRequired) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                            SettingsRow(
                                title = "Privacy & Ad Choices",
                                subtitle = "Manage your advertising consent preferences",
                                icon = Icons.Rounded.PrivacyTip,
                                onClick = {
                                    (context as? Activity)?.let { activity ->
                                        ConsentManager.showPrivacyOptionsForm(activity)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // ── Section 6: App Version & About ────────────────────────
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "BibleNova AI",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Version 1.0.1 (Build 2)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Offline Holy Bible study in Telugu & English with AI scripture search.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    // ── Deletion Status Snackbar / Feedback ───────────────────────────
    when (val state = deletionState) {
        is DeletionState.Success -> {
            AlertDialog(
                onDismissRequest = { viewModel.resetDeletionState() },
                title = { Text("Data Cleared") },
                text = { Text(state.message) },
                confirmButton = {
                    TextButton(onClick = { viewModel.resetDeletionState() }) {
                        Text("OK")
                    }
                }
            )
        }
        is DeletionState.Error -> {
            AlertDialog(
                onDismissRequest = { viewModel.resetDeletionState() },
                title = { Text("Error") },
                text = { Text(state.error) },
                confirmButton = {
                    TextButton(onClick = { viewModel.resetDeletionState() }) {
                        Text("OK")
                    }
                }
            )
        }
        else -> {}
    }

    // ── Dialog: Confirm Delete All Data ───────────────────────────────
    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            icon = { Icon(Icons.Rounded.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete All User Data?") },
            text = {
                Text(
                    "This will permanently delete all your bookmarks, notes, highlights, AI conversation history, and reading progress. The Bible scripture text will remain intact. This action cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirmDialog = false
                        viewModel.deleteAllUserData()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete Everything")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // ── Dialog: Confirm Clear AI History ──────────────────────────────
    if (showAiClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showAiClearConfirmDialog = false },
            icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
            title = { Text("Clear AI History?") },
            text = { Text("This will permanently delete all your past conversations with Bible AI.") },
            confirmButton = {
                Button(onClick = {
                    showAiClearConfirmDialog = false
                    viewModel.deleteAiHistory()
                }) {
                    Text("Clear AI History")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAiClearConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // ── Dialog: Confirm Clear Notes & Bookmarks ───────────────────────
    if (showNotesClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showNotesClearConfirmDialog = false },
            icon = { Icon(Icons.Rounded.BookmarkRemove, contentDescription = null) },
            title = { Text("Clear Notes & Bookmarks?") },
            text = { Text("This will permanently remove all your saved verse bookmarks, notes, and highlights.") },
            confirmButton = {
                Button(onClick = {
                    showNotesClearConfirmDialog = false
                    viewModel.deleteNotesAndBookmarks()
                }) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNotesClearConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // ── Dialog: Bible Translations & Licenses (Phase 8) ───────────────
    if (showLicensesDialog) {
        AlertDialog(
            onDismissRequest = { showLicensesDialog = false },
            title = { Text("Bible Translations & Licenses", fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    item {
                        Text(
                            text = "King James Version (KJV)",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Status: Public Domain\n" +
                                   "The King James Version of the Holy Bible is in the public domain in the United States and globally (with historical Crown copyright Crown letters patent in the United Kingdom). Full text reproduction and redistribution are unrestricted.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "Telugu Bible (పవిత్ర గ్రంథము)",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Digital Edition: Arul John (github.com/aruljohn/Bible-telugu)\n" +
                                   "Copyright © 2021 Arul John\n\n" +
                                   "Permission is hereby granted, free of charge, to any person obtaining a copy " +
                                   "of this software and associated documentation files (the \"Software\"), to deal " +
                                   "in the Software without restriction, including without limitation the rights " +
                                   "to use, copy, modify, merge, publish, distribute, sublicense, and/or sell " +
                                   "copies of the Software, and to permit persons to whom the Software is " +
                                   "furnished to do so, subject to the following conditions:\n\n" +
                                   "The above copyright notice and this permission notice shall be included in all " +
                                   "copies or substantial portions of the Software.\n\n" +
                                   "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR " +
                                   "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, " +
                                   "FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "Ownership & Content Separation",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "BibleNova AI does not claim ownership of the canonical Bible texts. All scripture texts remain the property of their respective public domain or licensed repositories. BibleNova AI application code, software architecture, user interface design, and trademarks are © BibleNova AI.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLicensesDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    // ── Dialog: Privacy Policy (Phase 10) ─────────────────────────────
    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Privacy Policy Summary", fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    item {
                        Text(
                            text = "BibleNova AI Privacy Policy",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "• Offline-First: All bookmarks, notes, highlights, and local reading history are stored solely on your device in a local database.\n\n" +
                                   "• No Account Required: BibleNova AI does not require account creation or registration to read, search, or study the Bible.\n\n" +
                                   "• Bible AI Queries: When you use the 'Ask' AI feature, your theological question and relevant scripture verses are sent securely via HTTPS to the BibleNova AI backend proxy to retrieve an answer. Queries are not used for third-party advertising.\n\n" +
                                   "• Analytics & Diagnostics: Diagnostic information and crash reports may be gathered to improve app stability.\n\n" +
                                   "• Data Deletion: You can permanently delete all local data at any time via Settings → Data Management → Delete All Account Data, or request server data deletion at biblevault.app/data-deletion.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    // ── Dialog: Terms of Service ──────────────────────────────────────
    if (showTermsDialog) {
        AlertDialog(
            onDismissRequest = { showTermsDialog = false },
            title = { Text("Terms of Service", fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    item {
                        Text(
                            text = "• Educational & Devotional Purpose: BibleNova AI is provided for personal Bible study, spiritual growth, and education.\n\n" +
                                   "• Bible AI Assistant: The AI assistant is designed for scripture cross-referencing and contextual study assistance. It is an algorithmic assistant and should be compared against canonical Scripture.\n\n" +
                                   "• License: BibleNova AI is licensed for personal, non-commercial devotional use.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTermsDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    // ── Dialog: Closed Tester Feedback Collection System ─────────────
    if (showTesterFeedbackDialog) {
        val deviceModel = "${android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${android.os.Build.MODEL}"
        val androidVersion = "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"
        val appVersionStr = "1.0.1 (Build 2)"

        val featureOptions = listOf(
            "Bible Reader",
            "Telugu Search",
            "English Search",
            "Parallel Bible",
            "AI Chat & Voice",
            "Bookmarks & Notes",
            "Manual Backup & Restore",
            "Subscriptions",
            "Christmas Events",
            "General"
        )

        val severityOptions = listOf("Low", "Normal", "High", "Blocker / Crash")

        AlertDialog(
            onDismissRequest = { showTesterFeedbackDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.BugReport,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = {
                Text("Closed Tester Feedback", fontWeight = FontWeight.Bold)
            },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "Device: $deviceModel",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "OS: $androidVersion",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Text(
                                    text = "App: $appVersionStr",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }

                    item {
                        Text(
                            text = "Feature Tested",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            featureOptions.forEach { feat ->
                                FilterChip(
                                    selected = feedbackFeature == feat,
                                    onClick = { feedbackFeature = feat },
                                    label = { Text(feat, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    item {
                        Text(
                            text = "Severity",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            severityOptions.forEach { sev ->
                                FilterChip(
                                    selected = feedbackSeverity == sev,
                                    onClick = { feedbackSeverity = sev },
                                    label = { Text(sev, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    item {
                        OutlinedTextField(
                            value = feedbackSteps,
                            onValueChange = { feedbackSteps = it },
                            label = { Text("Steps to Reproduce", style = MaterialTheme.typography.bodySmall) },
                            placeholder = { Text("1. Open reader...\n2. Tap search...", style = MaterialTheme.typography.bodySmall) },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 4,
                            textStyle = MaterialTheme.typography.bodySmall
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = feedbackExpected,
                            onValueChange = { feedbackExpected = it },
                            label = { Text("Expected Result", style = MaterialTheme.typography.bodySmall) },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 2,
                            textStyle = MaterialTheme.typography.bodySmall
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = feedbackActual,
                            onValueChange = { feedbackActual = it },
                            label = { Text("Actual Result", style = MaterialTheme.typography.bodySmall) },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 2,
                            textStyle = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val reportText = buildString {
                            appendLine("=== BIBLENOVA AI TESTER REPORT ===")
                            appendLine("Device: $deviceModel")
                            appendLine("OS: $androidVersion")
                            appendLine("App: $appVersionStr")
                            appendLine("Feature: $feedbackFeature")
                            appendLine("Severity: $feedbackSeverity")
                            appendLine("Steps to Reproduce:\n$feedbackSteps")
                            appendLine("Expected Result:\n$feedbackExpected")
                            appendLine("Actual Result:\n$feedbackActual")
                        }

                        try {
                            val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
                                data = Uri.parse("mailto:support@biblevault.app")
                                putExtra(Intent.EXTRA_SUBJECT, "[Closed Testing] Bug Report: $feedbackFeature ($feedbackSeverity)")
                                putExtra(Intent.EXTRA_TEXT, reportText)
                            }
                            context.startActivity(emailIntent)
                        } catch (_: Exception) {
                            // Proceed gracefully
                        }

                        showTesterFeedbackDialog = false
                        showFeedbackSuccessDialog = true
                    }
                ) {
                    Text("Submit Feedback")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTesterFeedbackDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // ── Dialog: Tester Feedback Submitted Acknowledgement ────────────
    if (showFeedbackSuccessDialog) {
        AlertDialog(
            onDismissRequest = { showFeedbackSuccessDialog = false },
            title = { Text("Feedback Received") },
            text = {
                Text(
                    "Thank you for participating in closed testing and helping us prepare BibleNova AI for the Google Play production release!"
                )
            },
            confirmButton = {
                Button(onClick = { showFeedbackSuccessDialog = false }) {
                    Text("Done")
                }
            }
        )
    }
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

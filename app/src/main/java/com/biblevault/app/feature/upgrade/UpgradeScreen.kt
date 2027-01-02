package com.biblevault.app.feature.upgrade

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.core.billing.BillingConstants
import com.biblevault.app.core.billing.BillingEvent
import com.biblevault.app.core.billing.SubscriptionPlan
import com.biblevault.app.core.billing.SubscriptionStatus
import com.biblevault.app.core.navigation.BrandGradient
import com.biblevault.app.feature.settings.BackupState
import com.biblevault.app.feature.settings.SettingsViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun Context.findActivity(): Activity? {
    var currentContext = this
    while (currentContext is ContextWrapper) {
        if (currentContext is Activity) return currentContext
        currentContext = currentContext.baseContext
    }
    return null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpgradeScreen(
    onBackClick: () -> Unit,
    onNavigateToAuth: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
    billingViewModel: BillingViewModel = hiltViewModel()
) {
    val scrollState = rememberScrollState()
    val context = LocalContext.current
    val backupState by viewModel.backupState.collectAsState()

    val subscriptionPlans by billingViewModel.subscriptionPlans.collectAsState()
    val selectedPlanId by billingViewModel.selectedPlanId.collectAsState()
    val isProUser by billingViewModel.isProUser.collectAsState()
    val entitlementState by billingViewModel.entitlementState.collectAsState()
    val activeSubProductId by billingViewModel.activeSubProductId.collectAsState()

    var billingDialogMessage by remember { mutableStateOf<String?>(null) }
    var billingDialogTitle by remember { mutableStateOf("Google Play Billing") }
    var showAuthRequiredDialog by remember { mutableStateOf(false) }
    var authRequiredMessage by remember { mutableStateOf("Please sign in to manage your Pro subscription.") }

    LaunchedEffect(Unit) {
        billingViewModel.verifySubscription()
        billingViewModel.refreshPlans()
    }

    LaunchedEffect(Unit) {
        billingViewModel.billingEvents.collect { event ->
            when (event) {
                is BillingEvent.PurchaseSuccess -> {
                    billingDialogTitle = "Welcome to Pro!"
                    billingDialogMessage = "Your BibleNova AI Pro subscription is now active! Enjoy an ad-free experience, priority AI reasoning, and full feature access."
                }
                is BillingEvent.RestoreResult -> {
                    billingDialogTitle = if (event.hasActiveSubscription) "Purchases Restored" else "Subscription Status"
                    billingDialogMessage = event.message
                }
                is BillingEvent.PendingPurchase -> {
                    billingDialogTitle = "Payment Pending"
                    billingDialogMessage = event.message
                }
                is BillingEvent.AuthenticationRequired -> {
                    authRequiredMessage = event.message
                    showAuthRequiredDialog = true
                }
                is BillingEvent.Error -> {
                    billingDialogTitle = "Google Play Notice"
                    billingDialogMessage = event.message
                }
                is BillingEvent.UserCancelled -> {
                    // Clean cancellation without intrusive error dialog
                }
            }
        }
    }

    if (showAuthRequiredDialog) {
        AlertDialog(
            onDismissRequest = { showAuthRequiredDialog = false },
            title = { Text("Sign In Required") },
            text = { Text(authRequiredMessage) },
            confirmButton = {
                Button(onClick = {
                    showAuthRequiredDialog = false
                    onNavigateToAuth()
                }) {
                    Text("Sign In")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAuthRequiredDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportBackup(context.contentResolver, uri)
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.restoreBackup(context.contentResolver, uri)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0.dp),
                title = {
                    Text(
                        text = "BibleNova AI Pro",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Chat",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Hero Header Badge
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
                    modifier = Modifier.size(32.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Elevate Your Scripture Study",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(8.dp))

            val liveAiEnabled = com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED
            Text(
                text = if (liveAiEnabled) {
                    "Unlock deep theological reasoning, uninterrupted study without ads, and up to 30 Live AI answers daily."
                } else {
                    "Enjoy uninterrupted ad-free Bible study, unlimited Bible Stories, unlimited prepared answers, and local backup & restore."
                },
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            Spacer(modifier = Modifier.height(24.dp))

            // Pro Plan Card (Featured)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "BibleNova AI Pro",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "The complete study companion",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.padding(start = 8.dp)
                        ) {
                            Text(
                                text = "RECOMMENDED",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Spacer(modifier = Modifier.height(16.dp))

                    PlanFeatureRow(
                        icon = Icons.Rounded.Block,
                        title = "100% Ad-Free Experience",
                        description = "Zero banners or interstitial interruptions during study."
                    )
                    if (com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
                        PlanFeatureRow(
                            icon = Icons.Rounded.Speed,
                            title = "Priority AI Processing",
                            description = "Instant answers powered by state-of-the-art models."
                        )
                        PlanFeatureRow(
                            icon = Icons.AutoMirrored.Rounded.MenuBook,
                            title = "30 Live AI Answers Daily",
                            description = "Ask up to 30 theological, historical, and verse questions per UTC day without ads."
                        )
                    } else {
                        PlanFeatureRow(
                            icon = Icons.AutoMirrored.Rounded.MenuBook,
                            title = "Unlimited Prepared Answers & Stories",
                            description = "Access approved bilingual Bible Q&A and Stories without daily unlock limits."
                        )
                    }
                    PlanFeatureRow(
                        icon = Icons.Rounded.Backup,
                        title = "Manual Backup & Restore",
                        description = "Export and restore your bookmarks, highlights, and notes securely across devices without cloud reliance."
                    )

                    Spacer(modifier = Modifier.height(20.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    Spacer(modifier = Modifier.height(18.dp))

                    Text(
                        text = "CHOOSE YOUR PLAN",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // ── 3 Subscription Tier Cards ────────────────────────
                    subscriptionPlans.forEach { plan ->
                        SubscriptionTierCard(
                            plan = plan,
                            isSelected = plan.productId == selectedPlanId,
                            onSelect = { billingViewModel.selectPlan(plan.productId) }
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val selectedPlan = subscriptionPlans.find { it.productId == selectedPlanId }
                        ?: subscriptionPlans.firstOrNull()

                    val formattedExpiryDate = remember(entitlementState.expiryTimeMillis) {
                        entitlementState.expiryTimeMillis?.let { millis ->
                            SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(millis))
                        }
                    }

                    val newPurchasesEnabled = com.biblevault.app.core.config.FeatureFlags.NEW_PURCHASES_ENABLED
                    val currentAgeBand by com.biblevault.app.core.privacy.AgePolicyState.ageBand.collectAsState()
                    val canPurchasePro = remember(currentAgeBand, newPurchasesEnabled) {
                        newPurchasesEnabled && com.biblevault.app.core.privacy.AgePolicyState.currentPolicy.allowSubscriptionPurchases
                    }
                    val buttonLabel = when {
                        isProUser && entitlementState.status == SubscriptionStatus.CANCELLED_ACTIVE ->
                            if (formattedExpiryDate != null) "Pro Active Until $formattedExpiryDate" else "Cancelled (Active Until Expiry)"
                        isProUser -> "Active Pro Subscription"
                        !newPurchasesEnabled -> "New Purchases Temporarily Unavailable"
                        !canPurchasePro -> "Available for Verified 18+ Accounts"
                        entitlementState.status == SubscriptionStatus.PENDING -> "Payment Pending in Google Play"
                        else -> "Subscribe • ${selectedPlan?.formattedPrice ?: "₹299"} (${selectedPlan?.durationTitle ?: "12 Months"})"
                    }

                    Button(
                        enabled = isProUser || canPurchasePro,
                        onClick = {
                            if (isProUser) {
                                billingViewModel.manageSubscriptions(context)
                            } else if (canPurchasePro) {
                                val activity = context.findActivity()
                                if (activity != null && selectedPlan != null) {
                                    billingViewModel.subscribe(activity)
                                } else {
                                    billingDialogTitle = "Google Play Notice"
                                    billingDialogMessage = "Unable to start purchase flow. Please check Google Play Store connection."
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Icon(
                            imageVector = if (isProUser) Icons.Rounded.VerifiedUser else Icons.Rounded.LockOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = buttonLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { billingViewModel.restorePurchases() }) {
                            Text(
                                text = "Restore Purchases",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        TextButton(onClick = { billingViewModel.manageSubscriptions(context) }) {
                            Text(
                                text = "Manage in Google Play",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = if (newPurchasesEnabled) {
                            "Subscriptions renew automatically via Google Play until cancelled in Play Store. Cancel anytime. Prices match Google Play Console product pricing."
                        } else {
                            "New subscriptions are paused while billing verification and Live AI are being finalized. Existing Pro subscribers keep full access and can restore or manage plans anytime."
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Current Plan Summary Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp)
                ) {
                    val activeTierTitle = if (isProUser) {
                        val activePlanName = subscriptionPlans.find { it.productId == (entitlementState.productId ?: activeSubProductId) }?.durationTitle
                        if (activePlanName != null) "BibleNova AI Pro ($activePlanName)" else "BibleNova AI Pro"
                    } else {
                        "Standard Free Plan"
                    }
                    val activeTierSubtitle = when {
                        isProUser && entitlementState.status == SubscriptionStatus.CANCELLED_ACTIVE -> {
                            val dateStr = entitlementState.expiryTimeMillis?.let {
                                SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(it))
                            }
                            if (dateStr != null) "Cancelled — Pro benefits continue until $dateStr"
                            else "Cancelled — Pro benefits continue until end of billing cycle"
                        }
                        isProUser && entitlementState.status == SubscriptionStatus.GRACE_PERIOD ->
                            "Grace period active — please update payment method in Google Play"
                        isProUser -> "Your current active Pro subscription"
                        entitlementState.status == SubscriptionStatus.PENDING ->
                            "Pending Google Play payment confirmation"
                        entitlementState.status == SubscriptionStatus.ON_HOLD ->
                            "Subscription on hold — update payment in Google Play"
                        else -> "Your current active tier"
                    }
                    val activeTierBadge = when {
                        isProUser && entitlementState.status == SubscriptionStatus.CANCELLED_ACTIVE -> "CANCELLED"
                        isProUser && entitlementState.status == SubscriptionStatus.GRACE_PERIOD -> "GRACE PERIOD"
                        isProUser -> "PRO ACTIVE"
                        entitlementState.status == SubscriptionStatus.PENDING -> "PENDING"
                        entitlementState.status == SubscriptionStatus.ON_HOLD -> "ON HOLD"
                        else -> "ACTIVE"
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeTierTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = activeTierSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier.padding(start = 8.dp)
                        ) {
                            Text(
                                text = activeTierBadge,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                    Spacer(modifier = Modifier.height(12.dp))

                    PlanFeatureRow(
                        icon = Icons.Rounded.Check,
                        title = "Full Bible Reader Access",
                        description = "Complete Old & New Testaments in standard translations."
                    )
                    PlanFeatureRow(
                        icon = Icons.Rounded.Check,
                        title = if (com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
                            "Standard AI Study Queries"
                        } else {
                            "Prepared Bible Answers & Scripture Search"
                        },
                        description = if (com.biblevault.app.core.config.FeatureFlags.LIVE_AI_ENABLED) {
                            "AI chat assistant with conservative ad frequency limits."
                        } else {
                            "Direct Scripture lookup and prepared bilingual study answers."
                        }
                    )
                    PlanFeatureRow(
                        icon = Icons.Rounded.Check,
                        title = "Local Bookmarks & Notes",
                        description = "Save verses and thoughts directly on your device."
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ── Manual Backup & Restore Section ───────────────────────
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isProUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isProUser) Icons.Rounded.Backup else Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = if (isProUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Manual Backup & Restore",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (isProUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text(
                                        text = if (isProUser) "PRO UNLOCKED" else "LOCKED",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        fontWeight = FontWeight.Bold,
                                        color = if (isProUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = if (isProUser) "Active • 100% Offline & Private" else "Locked • Pro Feature",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isProUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (!isProUser) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Subscribe to BibleNova AI Pro to unlock Manual Backup & Restore.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    } else {
                        Text(
                            text = "Safely export your local bookmarks, highlights, and notes into an offline backup file, or restore an existing backup on any device without cloud or subscription fees.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (isProUser) {
                                    val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                                    createBackupLauncher.launch("biblenova_backup_$timeStamp.json")
                                }
                            },
                            enabled = isProUser,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export", maxLines = 1)
                        }

                        Button(
                            onClick = {
                                if (isProUser) {
                                    restoreBackupLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                                }
                            },
                            enabled = isProUser,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Restore", maxLines = 1)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    // ── Backup / Restore Status Feedback Dialogs ──────────────
    when (val state = backupState) {
        is BackupState.ExportSuccess -> {
            AlertDialog(
                onDismissRequest = { viewModel.resetBackupState() },
                title = { Text("Backup Created") },
                text = {
                    Text(
                        "Successfully exported:\n• ${state.result.exportedBookmarks} bookmarks\n• ${state.result.exportedHighlights} highlights\n• ${state.result.exportedNotes} notes\n\nYour study data is safely saved in the selected file."
                    )
                },
                confirmButton = {
                    TextButton(onClick = { viewModel.resetBackupState() }) {
                        Text("OK")
                    }
                }
            )
        }
        is BackupState.RestoreSuccess -> {
            AlertDialog(
                onDismissRequest = { viewModel.resetBackupState() },
                title = { Text("Backup Restored") },
                text = {
                    Text(
                        "Successfully merged into your library:\n• ${state.result.restoredBookmarks} bookmarks\n• ${state.result.restoredHighlights} highlights\n• ${state.result.restoredNotes} notes\n\nExisting user data was preserved without data loss."
                    )
                },
                confirmButton = {
                    TextButton(onClick = { viewModel.resetBackupState() }) {
                        Text("OK")
                    }
                }
            )
        }
        is BackupState.Error -> {
            AlertDialog(
                onDismissRequest = { viewModel.resetBackupState() },
                title = { Text("Backup Error") },
                text = { Text(state.message) },
                confirmButton = {
                    TextButton(onClick = { viewModel.resetBackupState() }) {
                        Text("OK")
                    }
                }
            )
        }
        else -> {}
    }

    // ── Google Play Billing Notice Dialog ─────────────────────
    if (billingDialogMessage != null) {
        AlertDialog(
            onDismissRequest = { billingDialogMessage = null },
            title = { Text(billingDialogTitle, fontWeight = FontWeight.Bold) },
            text = { Text(billingDialogMessage!!) },
            confirmButton = {
                TextButton(onClick = { billingDialogMessage = null }) {
                    Text("OK")
                }
            }
        )
    }
}

@Composable
private fun SubscriptionTierCard(
    plan: SubscriptionPlan,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    }

    val backgroundColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(16.dp),
        color = backgroundColor,
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = isSelected,
                onClick = onSelect,
                colors = RadioButtonDefaults.colors(
                    selectedColor = MaterialTheme.colorScheme.primary
                )
            )

            Spacer(modifier = Modifier.width(8.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = plan.durationTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (plan.isBestValue) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 2.dp)
                        ) {
                            Text(
                                text = "BEST VALUE",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    } else if (!plan.savingsBadge.isNullOrEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.padding(start = 2.dp)
                        ) {
                            Text(
                                text = plan.savingsBadge,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = plan.billingCycleDescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = plan.formattedPrice,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = plan.equivalentMonthlyPrice,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                )
            }
        }
    }
}

@Composable
private fun PlanFeatureRow(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

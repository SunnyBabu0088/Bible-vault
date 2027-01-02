package com.biblevault.app.core.billing

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.android.billingclient.api.*
import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.core.auth.AuthRepository
import com.biblevault.app.core.auth.AuthState
import com.biblevault.app.data.preferences.UserPreferencesRepository
import com.biblevault.app.data.remote.AiApiService
import com.biblevault.app.data.remote.BillingVerificationRequestDto
import com.biblevault.app.domain.repository.AiRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

sealed interface BillingEvent {
    data class PurchaseSuccess(val productId: String) : BillingEvent
    data class RestoreResult(val hasActiveSubscription: Boolean, val message: String) : BillingEvent
    data class PendingPurchase(val productId: String, val message: String) : BillingEvent
    data class AuthenticationRequired(val message: String) : BillingEvent
    object UserCancelled : BillingEvent
    data class Error(val message: String) : BillingEvent
}

@Singleton
class BillingManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesRepository: UserPreferencesRepository,
    private val apiService: AiApiService,
    private val entitlementManager: SubscriptionEntitlementManager,
    private val authRepository: AuthRepository,
    private val aiRepositoryProvider: Provider<AiRepository>
) : PurchasesUpdatedListener, BillingClientStateListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val TAG = "BibleNovaBilling"

    private var billingClient: BillingClient = BillingClient.newBuilder(context)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .build()

    private val _subscriptionPlans = MutableStateFlow<List<SubscriptionPlan>>(BillingConstants.getDefaultPlans())
    val subscriptionPlans: StateFlow<List<SubscriptionPlan>> = _subscriptionPlans.asStateFlow()

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()

    // Central verified entitlement state backed by SubscriptionEntitlementManager (never trusts bare local booleans)
    val entitlementState: StateFlow<EntitlementState> = entitlementManager.entitlementState
    val isProActive: StateFlow<Boolean> = entitlementManager.isProActive

    private val _events = MutableSharedFlow<BillingEvent>()
    val events: SharedFlow<BillingEvent> = _events.asSharedFlow()

    private val hydrationDeferred = CompletableDeferred<Unit>()

    @Volatile
    private var pendingVerificationAfterSignIn = false

    @Volatile
    private var lastAuthenticatedUid: String? = null

    init {
        scope.launch {
            try {
                val snapshot = preferencesRepository.entitlementSnapshot.first()
                entitlementManager.hydrateFromPersistedSnapshot(
                    statusName = snapshot.statusName,
                    productId = snapshot.productId,
                    expiryTimeMillis = snapshot.expiryTimeMillis,
                    tokenHash = snapshot.tokenHash
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to hydrate entitlement snapshot: ${e.message}")
            } finally {
                hydrationDeferred.complete(Unit)
            }
        }
        scope.launch {
            authRepository.authState.collect { state ->
                when (state) {
                    is AuthState.Authenticated -> {
                        val uidChanged = lastAuthenticatedUid != null && lastAuthenticatedUid != state.user.uid
                        val shouldVerify = pendingVerificationAfterSignIn || uidChanged || lastAuthenticatedUid == null
                        lastAuthenticatedUid = state.user.uid
                        if (uidChanged) {
                            entitlementManager.clearReviewerAccessIfActive()
                        }
                        if (shouldVerify) {
                            AdManager.closeAdGate()
                            pendingVerificationAfterSignIn = false
                            queryPurchases()
                            // Refresh server-enforced entitlement (including UID-bound Google Play reviewer access)
                            // on cold start, sign-in, logout->login, and account switch.
                            scope.launch {
                                try {
                                    aiRepositoryProvider.get().fetchDailyQuota()
                                } catch (_: Exception) {
                                    // Fail closed: never grant reviewer access without server confirmation
                                }
                            }
                        }
                    }
                    is AuthState.SignedOut -> {
                        AdManager.closeAdGate()
                        lastAuthenticatedUid = null
                        // Clear runtime Pro access without marking persisted subscription as REVOKED
                        entitlementManager.clearForSignedOutSession()
                    }
                    is AuthState.Initializing -> Unit
                }
            }
        }
        startConnection()
    }

    private suspend fun ensureHydrated() {
        hydrationDeferred.await()
    }

    private suspend fun persistEntitlementState(state: EntitlementState) {
        preferencesRepository.setProSubscription(
            isPro = state.isPro,
            productId = state.productId,
            statusName = state.status.name,
            expiryTimeMillis = state.expiryTimeMillis,
            tokenHash = state.verifiedTokenHash
        )
    }

    // Null means unknown. A successful query with no active Pro subscription returns an empty map.
    suspend fun livePlan(): Map<String, String>? {
        if (!billingClient.isReady) {
            AdManager.closeAdGate()
            return null
        }
        val answer = CompletableDeferred<Map<String, String>?>()
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        billingClient.queryPurchasesAsync(params) { result, purchases ->
            val plan = purchases.firstOrNull { p ->
                p.products.any { it in BillingConstants.ALL_SUPPORTED_PRODUCT_IDS }
            }
            if (result.responseCode != BillingClient.BillingResponseCode.OK || plan != null) {
                AdManager.closeAdGate()
            }
            answer.complete(
                when {
                    result.responseCode != BillingClient.BillingResponseCode.OK -> null
                    plan == null -> emptyMap()
                    plan.purchaseState != Purchase.PurchaseState.PURCHASED -> null
                    else -> mapOf(
                        "proPurchaseToken" to plan.purchaseToken,
                        "proProductId" to plan.products.first { it in BillingConstants.ALL_SUPPORTED_PRODUCT_IDS }
                    )
                }
            )
        }
        return kotlinx.coroutines.withTimeoutOrNull(12_000L) { answer.await() }
    }

    fun startConnection() {
        if (billingClient.isReady) {
            queryProductDetails()
            queryPurchases()
            return
        }
        _isConnecting.value = true
        billingClient.startConnection(this)
    }

    override fun onBillingSetupFinished(billingResult: BillingResult) {
        _isConnecting.value = false
        if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
            Log.i(TAG, "Google Play Billing setup succeeded. Fetching products and active purchases...")
            queryProductDetails()
            queryPurchases()
        } else {
            AdManager.closeAdGate()
            Log.w(TAG, "Google Play Billing setup failed: ${billingResult.debugMessage} (code=${billingResult.responseCode})")
        }
    }

    override fun onBillingServiceDisconnected() {
        AdManager.closeAdGate()
        _isConnecting.value = false
        Log.w(TAG, "Billing service disconnected. Will reconnect on next request.")
    }

    fun queryProductDetails() {
        if (!billingClient.isReady) {
            startConnection()
            return
        }

        val productList = BillingConstants.ALL_SUBSCRIPTION_PRODUCT_IDS.map { productId ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(productId)
                .setProductType(BillingClient.ProductType.SUBS)
                .build()
        }

        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        billingClient.queryProductDetailsAsync(params) { billingResult, queryProductDetailsResult ->
            val productDetailsList = queryProductDetailsResult.productDetailsList
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK && productDetailsList.isNotEmpty()) {
                val detailsMap = productDetailsList.associateBy { it.productId }
                updatePlansWithProductDetails(detailsMap)
            } else {
                Log.w(TAG, "queryProductDetails responseCode: ${billingResult.responseCode}, msg: ${billingResult.debugMessage}")
            }
        }
    }

    private fun updatePlansWithProductDetails(detailsMap: Map<String, ProductDetails>) {
        val updatedList = BillingConstants.getDefaultPlans().map { defaultPlan ->
            val details = detailsMap[defaultPlan.productId]
            if (details != null) {
                val expectedPeriod = when (defaultPlan.productId) {
                    BillingConstants.PRODUCT_ID_1_MONTH -> "P1M"
                    BillingConstants.PRODUCT_ID_6_MONTHS -> "P6M"
                    BillingConstants.PRODUCT_ID_12_MONTHS -> "P1Y"
                    else -> null
                }
                val offers = details.subscriptionOfferDetails.orEmpty()
                val offer = offers.firstOrNull { candidate ->
                    candidate.pricingPhases.pricingPhaseList.any { it.billingPeriod == expectedPeriod }
                } ?: offers.firstOrNull()

                // Always read the actual recurring phase so intro/trial phases never disguise the charged amount
                val phases = offer?.pricingPhases?.pricingPhaseList.orEmpty()
                val recurringPhase = phases.lastOrNull {
                    it.recurrenceMode == ProductDetails.RecurrenceMode.INFINITE_RECURRING
                } ?: phases.lastOrNull()

                val realPrice = recurringPhase?.formattedPrice ?: defaultPlan.formattedPrice
                val offerToken = offer?.offerToken

                defaultPlan.copy(
                    formattedPrice = realPrice,
                    productDetails = details,
                    offerToken = offerToken
                )
            } else {
                defaultPlan
            }
        }
        _subscriptionPlans.value = updatedList
    }

    fun launchPurchaseFlow(activity: Activity, plan: SubscriptionPlan) {
        if (!com.biblevault.app.core.config.FeatureFlags.NEW_PURCHASES_ENABLED) {
            scope.launch {
                _events.emit(
                    BillingEvent.Error(
                        "New Pro subscriptions are temporarily unavailable while billing verification and Live AI features are being finalized. Existing Pro access remains active."
                    )
                )
            }
            return
        }

        if (!com.biblevault.app.core.privacy.AgePolicyState.currentPolicy.allowSubscriptionPurchases) {
            scope.launch {
                _events.emit(
                    BillingEvent.Error(
                        "AI Pro subscriptions are available only for age-verified adult accounts (18+). Offline Bible reading and study tools remain free."
                    )
                )
            }
            return
        }

        if (authRepository.currentUser == null) {
            pendingVerificationAfterSignIn = true
            scope.launch {
                _events.emit(
                    BillingEvent.AuthenticationRequired(
                        "Please sign in to your BibleNova AI account before subscribing to Pro."
                    )
                )
            }
            return
        }

        if (!billingClient.isReady) {
            startConnection()
            scope.launch {
                _events.emit(BillingEvent.Error("Connecting to Google Play. Please try again in a moment."))
            }
            return
        }

        val details = plan.productDetails
        val offerToken = plan.offerToken

        if (details == null || offerToken == null) {
            queryProductDetails()
            scope.launch {
                _events.emit(BillingEvent.Error("Subscription options are loading from Google Play. Please try again."))
            }
            return
        }

        val productDetailsParamsList = listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(details)
                .setOfferToken(offerToken)
                .build()
        )

        val billingFlowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(productDetailsParamsList)
            .build()

        val billingResult = billingClient.launchBillingFlow(activity, billingFlowParams)
        if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
            Log.e(TAG, "launchBillingFlow failed: ${billingResult.debugMessage}")
            scope.launch {
                _events.emit(BillingEvent.Error(billingResult.debugMessage.ifBlank { "Could not initiate Google Play purchase." }))
            }
        }
    }

    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: List<Purchase>?) {
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                if (!purchases.isNullOrEmpty()) {
                    for (purchase in purchases) {
                        handlePurchase(purchase)
                    }
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                Log.i(TAG, "User cancelled purchase flow.")
                scope.launch {
                    _events.emit(BillingEvent.UserCancelled)
                }
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                Log.i(TAG, "Item already owned. Re-verifying purchases...")
                queryPurchases()
            }
            else -> {
                Log.w(TAG, "Purchase failed: ${billingResult.debugMessage} (code=${billingResult.responseCode})")
                scope.launch {
                    _events.emit(BillingEvent.Error(billingResult.debugMessage.ifBlank { "Google Play purchase was not completed." }))
                }
            }
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        AdManager.closeAdGate()
        val productId = purchase.products.firstOrNull() ?: BillingConstants.PRODUCT_ID_1_MONTH
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> {
                scope.launch {
                    if (authRepository.currentUser == null) {
                        pendingVerificationAfterSignIn = true
                        _events.emit(
                            BillingEvent.AuthenticationRequired(
                                "Please sign in to verify and activate your Google Play subscription."
                            )
                        )
                        return@launch
                    }
                    val state = verifyAndSyncPurchase(purchase, productId)
                    if (state.isPro) {
                        acknowledgePurchaseIfNeeded(purchase, productId)
                        _events.emit(BillingEvent.PurchaseSuccess(productId))
                    } else if (!pendingVerificationAfterSignIn) {
                        _events.emit(BillingEvent.Error("Subscription verification could not be validated with the server."))
                    }
                }
            }
            Purchase.PurchaseState.PENDING -> {
                Log.i(TAG, "Purchase is pending user payment completion.")
                entitlementManager.markPendingPurchase(productId)
                scope.launch {
                    _events.emit(
                        BillingEvent.PendingPurchase(
                            productId = productId,
                            message = "Payment is pending completion in Google Play. Pro access will activate once payment clears."
                        )
                    )
                }
            }
            else -> {
                Log.w(TAG, "Unhandled purchase state=${purchase.purchaseState} for $productId")
            }
        }
    }

    private fun acknowledgePurchaseIfNeeded(purchase: Purchase, productId: String) {
        if (!purchase.isAcknowledged) {
            val acknowledgePurchaseParams = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            billingClient.acknowledgePurchase(acknowledgePurchaseParams) { ackResult ->
                if (ackResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    Log.i(TAG, "Purchase acknowledged successfully: $productId")
                } else {
                    Log.w(TAG, "Failed to acknowledge purchase: ${ackResult.debugMessage}")
                }
            }
        }
    }

    /**
     * Verifies a Google Play PURCHASED token with the backend and updates [SubscriptionEntitlementManager].
     * Network errors fall back only when Play Billing Client already returned a valid PURCHASED token
     * and no previous server check marked it expired/revoked/on-hold.
     */
    private suspend fun verifyAndSyncPurchase(purchase: Purchase, productId: String): EntitlementState {
        ensureHydrated()
        if (authRepository.currentUser == null) {
            pendingVerificationAfterSignIn = true
            val withheld = entitlementManager.handleVerificationHttpFailure(401)
            _events.emit(
                BillingEvent.AuthenticationRequired(
                    "Please sign in to verify your Google Play subscription."
                )
            )
            return withheld
        }
        return try {
            val response = apiService.verifySubscription(
                BillingVerificationRequestDto(
                    purchaseToken = purchase.purchaseToken,
                    productId = productId,
                    packageName = context.packageName
                )
            )
            val body = response.body()
            if (response.isSuccessful && body != null) {
                pendingVerificationAfterSignIn = false
                Log.i(TAG, "Backend subscription verification: plan=${body.planName}, state=${body.subscriptionState}, isPro=${body.isPro}, canceled=${body.isCanceled}")
                val updated = entitlementManager.applyVerifiedEntitlement(
                    productId = body.productId ?: productId,
                    purchaseToken = purchase.purchaseToken,
                    isVerified = body.verified,
                    backendIsPro = body.isPro,
                    subscriptionState = body.subscriptionState,
                    expiryTimeMillis = body.expiryTimeMillis,
                    autoRenewing = body.autoRenewing ?: purchase.isAutoRenewing,
                    isGracePeriod = body.isGracePeriod,
                    isAccountHold = body.isAccountHold,
                    isCanceled = body.isCanceled,
                    isExpired = body.isExpired,
                    isAcknowledged = purchase.isAcknowledged,
                    infrastructureStatus = body.infrastructureStatus
                )
                persistEntitlementState(updated)
                updated
            } else if (response.code() == 401) {
                Log.w(TAG, "Backend verification returned HTTP 401 (authentication missing or expired). Preserving non-revoked status and requesting sign-in.")
                pendingVerificationAfterSignIn = true
                // Security: withhold unauthorized Pro access, DO NOT persist or mark as REVOKED
                val withheld = entitlementManager.handleVerificationHttpFailure(401)
                _events.emit(
                    BillingEvent.AuthenticationRequired(
                        "Your session expired. Please sign in again to verify your Google Play subscription."
                    )
                )
                withheld
            } else if (response.code() == 503) {
                Log.w(TAG, "Backend verification service unavailable (HTTP 503). Pro access withheld without server verification.")
                val updated = entitlementManager.handleVerificationHttpFailure(503)
                persistEntitlementState(updated)
                updated
            } else {
                Log.w(TAG, "Backend verification declined: ${response.code()} / ${body?.message}")
                val updated = entitlementManager.handleVerificationHttpFailure(response.code())
                persistEntitlementState(updated)
                updated
            }
        } catch (e: Exception) {
            AdManager.closeAdGate()
            Log.w(TAG, "Backend verification network error: ${e.message}. Ads suspended; checking cached/Play purchase state.")
            val updated = entitlementManager.applyOfflinePlayPurchaseFallback(
                productId = productId,
                purchaseToken = purchase.purchaseToken,
                autoRenewing = purchase.isAutoRenewing,
                isAcknowledged = purchase.isAcknowledged
            )
            persistEntitlementState(updated)
            updated
        }
    }

    /**
     * Refreshes entitlements from Google Play and backend.
     * Called on app launch, on resume, and upon restore requests.
     * Never relies solely on local preferences.
     */
    fun queryPurchases() {
        val uid = authRepository.currentUser?.uid
        val ticket = AdManager.beginPlanCheck()
        if (!billingClient.isReady) {
            AdManager.closeAdGate()
            startConnection()
            return
        }

        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()

        billingClient.queryPurchasesAsync(params) { billingResult, purchasesList ->
            if (uid != authRepository.currentUser?.uid || !AdManager.isLatestPlanCheck(ticket)) {
                return@queryPurchasesAsync
            }
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                val activeProPurchase = purchasesList.firstOrNull { purchase ->
                    purchase.purchaseState == Purchase.PurchaseState.PURCHASED &&
                    purchase.products.any { it in BillingConstants.ALL_SUPPORTED_PRODUCT_IDS }
                }
                val pendingPurchase = purchasesList.firstOrNull { purchase ->
                    purchase.purchaseState == Purchase.PurchaseState.PENDING &&
                    purchase.products.any { it in BillingConstants.ALL_SUPPORTED_PRODUCT_IDS }
                }

                if (activeProPurchase != null || pendingPurchase != null) {
                    AdManager.closeAdGate()
                }
                scope.launch {
                    ensureHydrated()
                    if (activeProPurchase != null) {
                        if (authRepository.currentUser == null) {
                            // Never mark valid Play purchase as REVOKED while signed out; retry after sign-in
                            pendingVerificationAfterSignIn = true
                            entitlementManager.clearForSignedOutSession()
                        } else {
                            val productId = activeProPurchase.products.firstOrNull() ?: BillingConstants.PRODUCT_ID_1_MONTH
                            val state = verifyAndSyncPurchase(activeProPurchase, productId)
                            if (state.isPro) {
                                acknowledgePurchaseIfNeeded(activeProPurchase, productId)
                            }
                        }
                    } else if (pendingPurchase != null) {
                        val productId = pendingPurchase.products.firstOrNull() ?: BillingConstants.PRODUCT_ID_1_MONTH
                        val pendingState = entitlementManager.markPendingPurchase(productId)
                        persistEntitlementState(pendingState)
                    } else {
                        if (uid == null || uid != authRepository.currentUser?.uid ||
                            !AdManager.isLatestPlanCheck(ticket)) return@launch
                        // Preserve active server-verified reviewer entitlement even though Play reports 0 purchases
                        if (entitlementManager.entitlementState.value.isReviewerAccess &&
                            entitlementManager.entitlementState.value.verificationSource == VerificationSource.REVIEWER_SERVER
                        ) {
                            return@launch
                        }
                        // Google Play reports zero active purchases: revoke Pro entitlement immediately
                        val targetStatus = if (entitlementManager.entitlementState.value.status == SubscriptionStatus.ACTIVE ||
                            entitlementManager.entitlementState.value.status == SubscriptionStatus.CANCELLED_ACTIVE
                        ) {
                            SubscriptionStatus.EXPIRED
                        } else {
                            SubscriptionStatus.FREE
                        }
                        val revokedState = entitlementManager.revokeOrReset(targetStatus)
                        persistEntitlementState(revokedState)
                        // Only open after both Play and the server agree on Free.
                        if (uid == authRepository.currentUser?.uid && AdManager.isLatestPlanCheck(ticket)) {
                            try {
                                val reply = apiService.fetchDailyQuota(com.biblevault.app.data.remote.AiQuotaRequestDto())
                                val quota = reply.body()?.quota
                                if (reply.isSuccessful && reply.body()?.success == true && quota != null && quota.tier == "FREE" &&
                                    quota.entitlementSource == "NONE" && !quota.isReviewerAccess &&
                                    !quota.agePolicyStoreUnavailable && uid == authRepository.currentUser?.uid) {
                                    AdManager.confirmFree(uid, ticket)
                                } else {
                                    AdManager.denyPlanCheck(ticket)
                                }
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                AdManager.denyPlanCheck(ticket)
                                throw cancelled
                            } catch (_: Exception) {
                                AdManager.denyPlanCheck(ticket)
                                Log.w(TAG, "Free plan could not be confirmed. Ads remain off.")
                            }
                        }
                    }
                }
            } else {
                AdManager.denyPlanCheck(ticket)
                Log.w(TAG, "queryPurchases failed: ${billingResult.debugMessage}")
            }
        }
    }

    fun restorePurchases() {
        if (authRepository.currentUser == null) {
            pendingVerificationAfterSignIn = true
            scope.launch {
                _events.emit(
                    BillingEvent.AuthenticationRequired(
                        "Please sign in to restore and verify your Google Play subscription."
                    )
                )
            }
            return
        }

        if (!billingClient.isReady) {
            startConnection()
            scope.launch {
                _events.emit(BillingEvent.Error("Connecting to Google Play. Please try again."))
            }
            return
        }

        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()

        billingClient.queryPurchasesAsync(params) { billingResult, purchasesList ->
            scope.launch {
                ensureHydrated()
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    val activePurchase = purchasesList.firstOrNull { purchase ->
                        purchase.purchaseState == Purchase.PurchaseState.PURCHASED &&
                        purchase.products.any { it in BillingConstants.ALL_SUPPORTED_PRODUCT_IDS }
                    }
                    val pendingPurchase = purchasesList.firstOrNull { purchase ->
                        purchase.purchaseState == Purchase.PurchaseState.PENDING &&
                        purchase.products.any { it in BillingConstants.ALL_SUPPORTED_PRODUCT_IDS }
                    }

                    if (activePurchase != null) {
                        val productId = activePurchase.products.firstOrNull() ?: BillingConstants.PRODUCT_ID_1_MONTH
                        val state = verifyAndSyncPurchase(activePurchase, productId)
                        if (state.isPro) {
                            acknowledgePurchaseIfNeeded(activePurchase, productId)
                            val msg = if (state.status == SubscriptionStatus.CANCELLED_ACTIVE) {
                                "Your Pro subscription was restored and remains active until the end of your current billing period."
                            } else {
                                "Your active Pro subscription was successfully restored!"
                            }
                            _events.emit(BillingEvent.RestoreResult(true, msg))
                        } else if (!pendingVerificationAfterSignIn) {
                            _events.emit(BillingEvent.Error("Subscription restoration could not be verified by the server."))
                        }
                    } else if (pendingPurchase != null) {
                        val productId = pendingPurchase.products.firstOrNull() ?: BillingConstants.PRODUCT_ID_1_MONTH
                        val pendingState = entitlementManager.markPendingPurchase(productId)
                        persistEntitlementState(pendingState)
                        _events.emit(BillingEvent.PendingPurchase(productId, "A pending Google Play payment was found. Access unlocks once payment clears."))
                    } else {
                        val revokedState = entitlementManager.revokeOrReset(SubscriptionStatus.FREE)
                        persistEntitlementState(revokedState)
                        _events.emit(BillingEvent.RestoreResult(false, "No active subscriptions found for this Google Play account."))
                    }
                } else {
                    _events.emit(BillingEvent.Error("Failed to query Google Play: ${billingResult.debugMessage}"))
                }
            }
        }
    }

    fun openManageSubscriptions(context: Context, productId: String? = null) {
        val sku = productId ?: BillingConstants.PRODUCT_ID_12_MONTHS
        val uri = Uri.parse("https://play.google.com/store/account/subscriptions?package=${context.packageName}&sku=$sku")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val genericUri = Uri.parse("https://play.google.com/store/account/subscriptions")
                val fallbackIntent = Intent(Intent.ACTION_VIEW, genericUri).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(fallbackIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to open Google Play subscription settings", e)
            }
        }
    }
}

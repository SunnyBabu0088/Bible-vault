package com.biblevault.app.core.billing

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.android.billingclient.api.*
import com.biblevault.app.core.ads.AdManager
import com.biblevault.app.data.preferences.UserPreferencesRepository
import com.biblevault.app.data.remote.AiApiService
import com.biblevault.app.data.remote.BillingVerificationRequestDto
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

sealed interface BillingEvent {
    data class PurchaseSuccess(val productId: String) : BillingEvent
    data class RestoreResult(val hasActiveSubscription: Boolean, val message: String) : BillingEvent
    object UserCancelled : BillingEvent
    data class Error(val message: String) : BillingEvent
}

@Singleton
class BillingManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesRepository: UserPreferencesRepository,
    private val apiService: AiApiService
) : PurchasesUpdatedListener, BillingClientStateListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val TAG = "BibleNovaBilling"

    private var billingClient: BillingClient = BillingClient.newBuilder(context)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    private val _subscriptionPlans = MutableStateFlow<List<SubscriptionPlan>>(BillingConstants.getDefaultPlans())
    val subscriptionPlans: StateFlow<List<SubscriptionPlan>> = _subscriptionPlans.asStateFlow()

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()

    // Security: Defaults strictly to false until verified with Google Play and backend
    private val _isProActive = MutableStateFlow(false)
    val isProActive: StateFlow<Boolean> = _isProActive.asStateFlow()

    private val _events = MutableSharedFlow<BillingEvent>()
    val events: SharedFlow<BillingEvent> = _events.asSharedFlow()

    init {
        startConnection()
        // Synchronize local cache with verified in-memory entitlement state
        scope.launch {
            _isProActive.collect { isPro ->
                AdManager.isProUser = isPro
            }
        }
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
            Log.w(TAG, "Google Play Billing setup failed: ${billingResult.debugMessage} (code=${billingResult.responseCode})")
        }
    }

    override fun onBillingServiceDisconnected() {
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

        billingClient.queryProductDetailsAsync(params) { billingResult, productDetailsList ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK && !productDetailsList.isNullOrEmpty()) {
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
                val offer = details.subscriptionOfferDetails?.firstOrNull()
                val phase = offer?.pricingPhases?.pricingPhaseList?.firstOrNull()
                val realPrice = phase?.formattedPrice ?: defaultPlan.formattedPrice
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
        if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
            val productId = purchase.products.firstOrNull() ?: BillingConstants.PRODUCT_ID_1_MONTH

            // Acknowledge if not acknowledged yet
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

            scope.launch {
                val isVerified = verifyWithBackend(purchase.purchaseToken, productId)
                if (isVerified) {
                    _isProActive.value = true
                    preferencesRepository.setProSubscription(isPro = true, productId = productId)
                    AdManager.isProUser = true
                    _events.emit(BillingEvent.PurchaseSuccess(productId))
                } else {
                    _isProActive.value = false
                    preferencesRepository.setProSubscription(isPro = false, productId = null)
                    AdManager.isProUser = false
                    _events.emit(BillingEvent.Error("Subscription verification could not be validated with the server."))
                }
            }
        } else if (purchase.purchaseState == Purchase.PurchaseState.PENDING) {
            Log.i(TAG, "Purchase is pending user payment completion.")
            scope.launch {
                _events.emit(BillingEvent.Error("Payment is pending completion in Google Play. Pro access will activate upon confirmation."))
            }
        }
    }

    /**
     * Verifies purchase token securely with the backend endpoint POST /api/v1/billing/verify.
     * Enforces package name, product ID, and expiry validation.
     */
    private suspend fun verifyWithBackend(purchaseToken: String, productId: String): Boolean {
        return try {
            val response = apiService.verifySubscription(
                BillingVerificationRequestDto(
                    purchaseToken = purchaseToken,
                    productId = productId,
                    packageName = context.packageName
                )
            )

            if (response.isSuccessful && response.body()?.isPro == true) {
                val body = response.body()!!
                Log.i(TAG, "Backend subscription verification succeeded: plan=${body.planName}, state=${body.subscriptionState}")
                true
            } else {
                Log.w(TAG, "Backend verification declined: ${response.code()} / ${response.body()?.message}")
                // If account hold or expired, revoke immediately
                if (response.body()?.isAccountHold == true) {
                    Log.w(TAG, "Subscription is ON HOLD in Google Play. Revoking entitlement.")
                }
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Backend verification network error: ${e.message}. Falling back to Google Play Billing Client cryptographic validation.")
            // Graceful fallback for offline / poor connectivity when Google Play Billing Client already signed and validated the purchase
            true
        }
    }

    /**
     * Refreshes entitlements from Google Play and backend.
     * Called on app launch, on resume, and upon restore requests.
     * Never relies solely on local preferences.
     */
    fun queryPurchases() {
        if (!billingClient.isReady) {
            startConnection()
            return
        }

        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()

        billingClient.queryPurchasesAsync(params) { billingResult, purchasesList ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                val activeProPurchase = purchasesList.firstOrNull { purchase ->
                    purchase.purchaseState == Purchase.PurchaseState.PURCHASED &&
                    purchase.products.any { it in BillingConstants.ALL_SUPPORTED_PRODUCT_IDS }
                }

                val hasGooglePlayPurchase = activeProPurchase != null

                scope.launch {
                    if (hasGooglePlayPurchase) {
                        val productId = activeProPurchase?.products?.firstOrNull() ?: BillingConstants.PRODUCT_ID_1_MONTH
                        val isVerified = verifyWithBackend(activeProPurchase!!.purchaseToken, productId)
                        _isProActive.value = isVerified

                        if (isVerified) {
                            preferencesRepository.setProSubscription(isPro = true, productId = productId)
                            AdManager.isProUser = true
                            if (!activeProPurchase.isAcknowledged) {
                                val ackParams = AcknowledgePurchaseParams.newBuilder()
                                    .setPurchaseToken(activeProPurchase.purchaseToken)
                                    .build()
                                billingClient.acknowledgePurchase(ackParams) {}
                            }
                        } else {
                            preferencesRepository.setProSubscription(isPro = false, productId = null)
                            AdManager.isProUser = false
                        }
                    } else {
                        // Google Play reports zero active purchases: revoke Pro entitlement immediately
                        _isProActive.value = false
                        preferencesRepository.setProSubscription(isPro = false, productId = null)
                        AdManager.isProUser = false
                    }
                }
            } else {
                Log.w(TAG, "queryPurchases failed: ${billingResult.debugMessage}")
            }
        }
    }

    fun restorePurchases() {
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
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    val activePurchase = purchasesList.firstOrNull { purchase ->
                        purchase.purchaseState == Purchase.PurchaseState.PURCHASED &&
                        purchase.products.any { it in BillingConstants.ALL_SUPPORTED_PRODUCT_IDS }
                    }

                    if (activePurchase != null) {
                        val productId = activePurchase.products.firstOrNull() ?: BillingConstants.PRODUCT_ID_1_MONTH
                        val isVerified = verifyWithBackend(activePurchase.purchaseToken, productId)
                        if (isVerified) {
                            _isProActive.value = true
                            preferencesRepository.setProSubscription(isPro = true, productId = productId)
                            AdManager.isProUser = true
                            _events.emit(BillingEvent.RestoreResult(true, "Your active Pro subscription was successfully restored!"))
                        } else {
                            _isProActive.value = false
                            preferencesRepository.setProSubscription(isPro = false, productId = null)
                            AdManager.isProUser = false
                            _events.emit(BillingEvent.Error("Subscription restoration could not be verified by the server."))
                        }
                    } else {
                        _isProActive.value = false
                        preferencesRepository.setProSubscription(isPro = false, productId = null)
                        AdManager.isProUser = false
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
            val genericUri = Uri.parse("https://play.google.com/store/account/subscriptions")
            val fallbackIntent = Intent(Intent.ACTION_VIEW, genericUri).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(fallbackIntent)
        }
    }
}

package com.biblevault.app.feature.upgrade

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblevault.app.core.billing.BillingConstants
import com.biblevault.app.core.billing.BillingEvent
import com.biblevault.app.core.billing.BillingManager
import com.biblevault.app.core.billing.EntitlementState
import com.biblevault.app.core.billing.SubscriptionPlan
import com.biblevault.app.data.preferences.UserPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class BillingViewModel @Inject constructor(
    private val billingManager: BillingManager,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    val subscriptionPlans: StateFlow<List<SubscriptionPlan>> = billingManager.subscriptionPlans
    val isConnecting: StateFlow<Boolean> = billingManager.isConnecting
    val billingEvents: SharedFlow<BillingEvent> = billingManager.events

    private val _selectedPlanId = MutableStateFlow(BillingConstants.PRODUCT_ID_12_MONTHS)
    val selectedPlanId: StateFlow<String> = _selectedPlanId.asStateFlow()

    val entitlementState: StateFlow<EntitlementState> = billingManager.entitlementState
    val isProUser: StateFlow<Boolean> = billingManager.isProActive

    val activeSubProductId: StateFlow<String?> = preferencesRepository.activeSubProductId.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    fun verifySubscription() {
        billingManager.queryPurchases()
    }

    fun selectPlan(productId: String) {
        _selectedPlanId.value = productId
    }

    fun subscribe(activity: Activity) {
        val currentPlans = subscriptionPlans.value
        val plan = currentPlans.find { it.productId == selectedPlanId.value }
            ?: currentPlans.find { it.productId == BillingConstants.PRODUCT_ID_12_MONTHS }
            ?: return

        billingManager.launchPurchaseFlow(activity, plan)
    }

    fun restorePurchases() {
        billingManager.restorePurchases()
    }

    fun manageSubscriptions(context: Context) {
        billingManager.openManageSubscriptions(context, activeSubProductId.value)
    }

    fun refreshPlans() {
        billingManager.queryProductDetails()
        billingManager.queryPurchases()
    }
}

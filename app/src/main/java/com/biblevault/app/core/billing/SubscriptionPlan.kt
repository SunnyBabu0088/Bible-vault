package com.biblevault.app.core.billing

import com.android.billingclient.api.ProductDetails

data class SubscriptionPlan(
    val productId: String,
    val durationTitle: String,
    val formattedPrice: String,
    val billingCycleDescription: String,
    val equivalentMonthlyPrice: String,
    val isBestValue: Boolean = false,
    val savingsBadge: String? = null,
    val productDetails: ProductDetails? = null,
    val offerToken: String? = null
)

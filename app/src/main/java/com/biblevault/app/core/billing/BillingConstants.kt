package com.biblevault.app.core.billing

object BillingConstants {
    // ── Exact User-Specified Indian Pricing & Product IDs ──────────
    // 1 Month: ₹99
    const val PRODUCT_ID_1_MONTH = "biblenova_pro_monthly"
    const val DEFAULT_PRICE_1_MONTH = "₹99"
    const val DURATION_1_MONTH = "1 Month"
    const val BILLING_CYCLE_1_MONTH = "Billed monthly"
    const val MONTHLY_EQUIVALENT_1_MONTH = "₹99/mo"

    // 6 Months: ₹199
    const val PRODUCT_ID_6_MONTHS = "biblenova_pro_six_months"
    const val DEFAULT_PRICE_6_MONTHS = "₹199"
    const val DURATION_6_MONTHS = "6 Months"
    const val BILLING_CYCLE_6_MONTHS = "Billed every 6 months"
    const val MONTHLY_EQUIVALENT_6_MONTHS = "₹33/mo"
    const val SAVINGS_6_MONTHS = "Save 67%"

    // 12 Months: ₹299 (BEST VALUE)
    const val PRODUCT_ID_12_MONTHS = "biblenova_pro_yearly"
    const val DEFAULT_PRICE_12_MONTHS = "₹299"
    const val DURATION_12_MONTHS = "12 Months"
    const val BILLING_CYCLE_12_MONTHS = "Billed annually"
    const val MONTHLY_EQUIVALENT_12_MONTHS = "₹25/mo"
    const val SAVINGS_12_MONTHS = "Save 75%"

    // Legacy backwards-compatible aliases
    const val LEGACY_PRODUCT_ID_1_MONTH = "biblenova_pro_1m"
    const val LEGACY_PRODUCT_ID_6_MONTHS = "biblenova_pro_6m"
    const val LEGACY_PRODUCT_ID_12_MONTHS = "biblenova_pro_12m"

    val ALL_SUBSCRIPTION_PRODUCT_IDS = listOf(
        PRODUCT_ID_1_MONTH,
        PRODUCT_ID_6_MONTHS,
        PRODUCT_ID_12_MONTHS
    )

    val ALL_SUPPORTED_PRODUCT_IDS = listOf(
        PRODUCT_ID_1_MONTH,
        PRODUCT_ID_6_MONTHS,
        PRODUCT_ID_12_MONTHS,
        LEGACY_PRODUCT_ID_1_MONTH,
        LEGACY_PRODUCT_ID_6_MONTHS,
        LEGACY_PRODUCT_ID_12_MONTHS
    )

    fun getDefaultPlans(): List<SubscriptionPlan> {
        return listOf(
            SubscriptionPlan(
                productId = PRODUCT_ID_1_MONTH,
                durationTitle = DURATION_1_MONTH,
                formattedPrice = DEFAULT_PRICE_1_MONTH,
                billingCycleDescription = BILLING_CYCLE_1_MONTH,
                equivalentMonthlyPrice = MONTHLY_EQUIVALENT_1_MONTH,
                isBestValue = false,
                savingsBadge = null
            ),
            SubscriptionPlan(
                productId = PRODUCT_ID_6_MONTHS,
                durationTitle = DURATION_6_MONTHS,
                formattedPrice = DEFAULT_PRICE_6_MONTHS,
                billingCycleDescription = BILLING_CYCLE_6_MONTHS,
                equivalentMonthlyPrice = MONTHLY_EQUIVALENT_6_MONTHS,
                isBestValue = false,
                savingsBadge = SAVINGS_6_MONTHS
            ),
            SubscriptionPlan(
                productId = PRODUCT_ID_12_MONTHS,
                durationTitle = DURATION_12_MONTHS,
                formattedPrice = DEFAULT_PRICE_12_MONTHS,
                billingCycleDescription = BILLING_CYCLE_12_MONTHS,
                equivalentMonthlyPrice = MONTHLY_EQUIVALENT_12_MONTHS,
                isBestValue = true,
                savingsBadge = SAVINGS_12_MONTHS
            )
        )
    }
}

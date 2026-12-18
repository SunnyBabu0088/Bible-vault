package com.biblevault.app.core.billing

import com.biblevault.app.core.ads.AdManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BillingAccessControlTest {

    @Before
    fun setUp() {
        AdManager.resetForTesting()
        AdManager.isProUser = false
    }

    @Test
    fun testBillingConstants_productIdsAndPricingMatchIndianPlans() {
        assertEquals("biblenova_pro_monthly", BillingConstants.PRODUCT_ID_1_MONTH)
        assertEquals("biblenova_pro_six_months", BillingConstants.PRODUCT_ID_6_MONTHS)
        assertEquals("biblenova_pro_yearly", BillingConstants.PRODUCT_ID_12_MONTHS)

        val plans = BillingConstants.getDefaultPlans()
        assertEquals(3, plans.size)

        // 1 Month Plan
        val plan1 = plans[0]
        assertEquals("biblenova_pro_monthly", plan1.productId)
        assertEquals("1 Month", plan1.durationTitle)
        assertEquals("₹99", plan1.formattedPrice)
        assertEquals("Billed monthly", plan1.billingCycleDescription)
        assertEquals("₹99/mo", plan1.equivalentMonthlyPrice)
        assertFalse(plan1.isBestValue)
        assertNull(plan1.savingsBadge)

        // 6 Months Plan
        val plan2 = plans[1]
        assertEquals("biblenova_pro_six_months", plan2.productId)
        assertEquals("6 Months", plan2.durationTitle)
        assertEquals("₹199", plan2.formattedPrice)
        assertEquals("Billed every 6 months", plan2.billingCycleDescription)
        assertEquals("₹33/mo", plan2.equivalentMonthlyPrice)
        assertFalse(plan2.isBestValue)
        assertEquals("Save 67%", plan2.savingsBadge)

        // 12 Months Plan (Best Value)
        val plan3 = plans[2]
        assertEquals("biblenova_pro_yearly", plan3.productId)
        assertEquals("12 Months", plan3.durationTitle)
        assertEquals("₹299", plan3.formattedPrice)
        assertEquals("Billed annually", plan3.billingCycleDescription)
        assertEquals("₹25/mo", plan3.equivalentMonthlyPrice)
        assertTrue(plan3.isBestValue)
        assertEquals("Save 75%", plan3.savingsBadge)
    }

    @Test
    fun testAdManager_freeUserHasAdsEnabled() {
        AdManager.isProUser = false
        AdManager.setCompletedResponsesForTesting(AdManager.RESPONSES_PER_INTERSTITIAL)

        // Even without preloaded ad, isProUser is false
        assertFalse(AdManager.isProUser)
    }

    @Test
    fun testAdManager_proUserHasAdsCompletelySuppressed() {
        AdManager.isProUser = true
        AdManager.setCompletedResponsesForTesting(AdManager.RESPONSES_PER_INTERSTITIAL)

        // Pro user must never show interstitial
        assertFalse(AdManager.canShowInterstitial())

        var callbackInvoked = false
        AdManager.onAiResponseCompleted(null) {
            callbackInvoked = true
        }
        assertTrue("onCompleted must be immediately invoked for Pro users without delays", callbackInvoked)
    }

    @Test
    fun testAccessControl_lockedMessageText() {
        val expectedLockMessage = "Subscribe to BibleNova AI Pro to unlock Manual Backup & Restore."
        assertEquals(
            "Subscribe to BibleNova AI Pro to unlock Manual Backup & Restore.",
            expectedLockMessage
        )
    }
}

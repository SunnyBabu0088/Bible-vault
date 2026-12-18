package com.biblevault.app.core.designsystem.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePerformanceTierTest {

    @Test
    fun `pixel 9 and flagship devices classify as HIGH tier`() {
        // Pixel 9 (12GB RAM, 8 cores Tensor G4, non-low-ram, normal power)
        val tier = DevicePerformanceClassifier.classify(
            totalRamGb = 12.0,
            cpuCores = 8,
            isLowRam = false,
            isPowerSave = false
        )
        assertEquals(DeviceTier.HIGH, tier)

        val config = DevicePerformanceClassifier.getConfigForTier(tier)
        assertEquals(32, config.particleCount)
        assertTrue(config.enableDualWave)
        assertTrue(config.enableDetailedRimGlow)
    }

    @Test
    fun `mid-range phones under 25k classify as MID tier`() {
        // Typical sub-₹25K phone: 6GB RAM, Snapdragon 695 / Dimensity 7050 (6-8 cores)
        val tier = DevicePerformanceClassifier.classify(
            totalRamGb = 6.0,
            cpuCores = 8,
            isLowRam = false,
            isPowerSave = false
        )
        assertEquals(DeviceTier.MID, tier)

        val config = DevicePerformanceClassifier.getConfigForTier(tier)
        assertEquals(16, config.particleCount)
        assertFalse(config.enableDualWave)
        assertTrue(config.enableDetailedRimGlow)
    }

    @Test
    fun `budget phones with 4GB RAM classify as LIGHT tier`() {
        val tier = DevicePerformanceClassifier.classify(
            totalRamGb = 4.0,
            cpuCores = 8,
            isLowRam = false,
            isPowerSave = false
        )
        assertEquals(DeviceTier.LIGHT, tier)

        val config = DevicePerformanceClassifier.getConfigForTier(tier)
        assertEquals(8, config.particleCount)
        assertFalse(config.enableDualWave)
        assertFalse(config.enableDetailedRimGlow)
    }

    @Test
    fun `low-RAM mode forces LIGHT tier for ultra-smooth performance`() {
        val tier = DevicePerformanceClassifier.classify(
            totalRamGb = 8.0,
            cpuCores = 8,
            isLowRam = true,
            isPowerSave = false
        )
        assertEquals(DeviceTier.LIGHT, tier)
    }

    @Test
    fun `power saver mode forces LIGHT tier to preserve 60 FPS under thermal throttling`() {
        val tier = DevicePerformanceClassifier.classify(
            totalRamGb = 16.0,
            cpuCores = 8,
            isLowRam = false,
            isPowerSave = true
        )
        assertEquals(DeviceTier.LIGHT, tier)
    }
}


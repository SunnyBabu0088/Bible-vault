package com.biblevault.app.core.designsystem.performance

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Device Performance Tiering for BibleNova AI.
 *
 * Ensures 60/90/120 FPS on all Android hardware tiers:
 * - HIGH: Flagship devices (Pixel 9, Galaxy S24, Snapdragon 8 Gen 3/Tensor G4, 8GB+ RAM).
 * - MID: Mid-range devices under ₹25,000 (Snapdragon 695/7s Gen 2, Dimensity 7050, 6GB-8GB RAM).
 * - LIGHT: Budget or memory-constrained devices (< 6GB RAM, low-RAM mode, or Power Save active).
 */
enum class DeviceTier {
    HIGH,
    MID,
    LIGHT
}

data class RevealAnimationConfig(
    val tier: DeviceTier,
    val particleCount: Int,
    val enableDualWave: Boolean,
    val enableDetailedRimGlow: Boolean
)

object DevicePerformanceClassifier {

    private var cachedConfig: RevealAnimationConfig? = null

    fun classify(
        totalRamGb: Double,
        cpuCores: Int,
        isLowRam: Boolean,
        isPowerSave: Boolean
    ): DeviceTier {
        return when {
            isLowRam || isPowerSave || totalRamGb < 5.0 || cpuCores <= 4 -> DeviceTier.LIGHT
            totalRamGb < 7.5 || cpuCores <= 6 -> DeviceTier.MID
            else -> DeviceTier.HIGH
        }
    }

    fun getConfigForTier(tier: DeviceTier): RevealAnimationConfig {
        return when (tier) {
            DeviceTier.HIGH -> RevealAnimationConfig(
                tier = DeviceTier.HIGH,
                particleCount = 32,
                enableDualWave = true,
                enableDetailedRimGlow = true
            )
            DeviceTier.MID -> RevealAnimationConfig(
                tier = DeviceTier.MID,
                particleCount = 16,
                enableDualWave = false,
                enableDetailedRimGlow = true
            )
            DeviceTier.LIGHT -> RevealAnimationConfig(
                tier = DeviceTier.LIGHT,
                particleCount = 8,
                enableDualWave = false,
                enableDetailedRimGlow = false
            )
        }
    }

    fun getConfiguration(context: Context): RevealAnimationConfig {
        cachedConfig?.let { return it }

        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager

        val memInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memInfo)

        val totalRamGb = memInfo.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)
        val isLowRam = activityManager?.isLowRamDevice == true
        val isPowerSave = powerManager?.isPowerSaveMode == true
        val cpuCores = Runtime.getRuntime().availableProcessors()

        val tier = classify(totalRamGb, cpuCores, isLowRam, isPowerSave)
        val config = getConfigForTier(tier)

        cachedConfig = config
        return config
    }
}

@Composable
fun rememberAnimationConfig(): RevealAnimationConfig {
    val context = LocalContext.current.applicationContext
    return remember {
        DevicePerformanceClassifier.getConfiguration(context)
    }
}

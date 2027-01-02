package com.biblevault.app.debug

import androidx.compose.runtime.Composable

/**
 * Release no-op stub. Debug verification overrides and simulated scenarios
 * are strictly excluded from all release builds.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun DebugAgeScenarioControls(
    onStatusChanged: (String) -> Unit
) = Unit

/**
 * Release no-op stub. Mock reward verification cannot exist in production builds.
 */
@Suppress("UNUSED_PARAMETER")
object DebugStagingMockSsv {
    fun completeRewardIfLocalStaging(
        userId: String,
        rewardNonce: String,
        onDone: () -> Unit
    ) = onDone()
}

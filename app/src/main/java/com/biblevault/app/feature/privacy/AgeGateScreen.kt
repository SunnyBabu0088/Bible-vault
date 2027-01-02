package com.biblevault.app.feature.privacy

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.biblevault.app.core.privacy.AgeBand
import com.biblevault.app.core.privacy.AgeBandCalculator

/**
 * Returns the single Activity-scoped [AgePolicyViewModel] so Ask, Settings, and MainActivity
 * share one authoritative age-policy state without spurious resets on navigation.
 */
@Composable
fun activityAgePolicyViewModel(): AgePolicyViewModel {
    val context = LocalContext.current
    val activity = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<ComponentActivity>()
            .firstOrNull()
    }
    return if (activity != null) hiltViewModel(viewModelStoreOwner = activity) else hiltViewModel()
}

/**
 * Neutral, minimal date-of-birth dialog for first-time signed-in users.
 *
 * Compliance guarantees:
 * - No preselected date; wording does not encourage choosing any specific age.
 * - Parses `DD/MM/YYYY` locally on device, classifies into a coarse [AgeBand],
 *   and discards the raw date of birth immediately (never stored, logged, or sent).
 * - Self-declared age never grants independently verified adult access.
 * - Skipping keeps age state as UNKNOWN; offline Bible reading remains fully accessible.
 */
@Composable
fun NeutralAgeGateDialog(
    onSelectAgeBand: (AgeBand) -> Unit,
    onSkipForOfflineReading: () -> Unit
) {
    var dobField by remember { mutableStateOf(TextFieldValue("")) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { /* Require explicit entry or offline skip once */ },
        title = {
            Text(
                text = "Date of Birth",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Enter your date of birth to apply appropriate privacy and safety settings. We calculate your age group locally on this device and never store or transmit your date of birth. Offline Bible reading remains available.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = dobField,
                    onValueChange = { incoming ->
                        val formatted = AgeBandCalculator.formatInput(incoming.text)
                        dobField = TextFieldValue(
                            text = formatted,
                            selection = TextRange(formatted.length)
                        )
                        errorMessage = null
                    },
                    label = { Text("Date of birth") },
                    placeholder = { Text("DD/MM/YYYY") },
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText = errorMessage?.let { msg ->
                        { Text(text = msg) }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when (val result = AgeBandCalculator.parseAndClassify(dobField.text)) {
                        is AgeBandCalculator.DobParseResult.Valid -> {
                            // Clear raw DOB from local UI state immediately before forwarding coarse band only.
                            dobField = TextFieldValue("")
                            errorMessage = null
                            onSelectAgeBand(result.ageBand)
                        }
                        is AgeBandCalculator.DobParseResult.Invalid -> {
                            errorMessage = result.message
                        }
                    }
                },
                enabled = dobField.text.length == 10
            ) {
                Text("Continue")
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    dobField = TextFieldValue("")
                    errorMessage = null
                    onSkipForOfflineReading()
                }
            ) {
                Text("Skip")
            }
        }
    )
}

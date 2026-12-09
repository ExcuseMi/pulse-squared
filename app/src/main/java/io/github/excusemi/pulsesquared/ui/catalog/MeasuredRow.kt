package io.github.excusemi.pulsesquared.ui.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SwDialog

/** How far under the value the watch measured a resting heart rate set by hand gets the strong warning. */
internal const val FAR_BELOW_BPM = 15

/** True when [typed] is more than [FAR_BELOW_BPM] under [measured], the value the watch measured itself. */
internal fun farBelow(typed: Int?, measured: Int?): Boolean = typed != null && measured != null && measured - typed > FAR_BELOW_BPM

/**
 * A value the watch can measure itself (highest and resting heart rate, VO2max): the row reads "Automatic, 78 bpm"
 * while the watch measures it ([byYou] false), else the number. Its dialog offers Automatic or a number of your own;
 * a number says first what a wrong one does, and a resting heart rate far under the measured one warns more strongly.
 */
@Composable
internal fun MeasuredNumberRow(
    text: RowText, value: Int?, byYou: Boolean?, range: IntRange, unit: String, rangeText: String, resting: Boolean,
    onNumber: (Int) -> Unit, onAuto: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val number = value?.let { if (unit.isEmpty()) "$it" else "$it $unit" }
    val shown = if (byYou == false) number?.let { stringResource(R.string.measured_auto_value, it) } ?: stringResource(R.string.measured_auto) else number
    SettingRowFrame(text, onClick = { if (value != null || byYou != null) open = true }) { RowValue(shown) }
    if (open) MeasuredDialog(text.title, value, byYou, range, unit, rangeText, resting, { open = false }, onNumber, onAuto)
}

@Composable
private fun MeasuredDialog(
    title: String, value: Int?, byYou: Boolean?, range: IntRange, unit: String, rangeText: String, resting: Boolean,
    close: () -> Unit, onNumber: (Int) -> Unit, onAuto: () -> Unit,
) {
    var auto by remember { mutableStateOf(byYou == false) }
    var typed by remember { mutableStateOf(value?.toString().orEmpty()) }
    val n = typed.trim().toIntOrNull()?.takeIf { it in range }
    // The value the watch measured: only while it measures it now.
    val measured = value.takeIf { byYou == false }
    val far = resting && !auto && farBelow(n, measured)
    SwDialog(
        title, close,
        confirm = stringResource(if (far) R.string.measured_set_anyway else R.string.ok),
        onConfirm = {
            close()
            if (auto) { if (byYou != false) onAuto() } else n?.let(onNumber)
        },
        dismiss = stringResource(R.string.cancel), confirmEnabled = auto || n != null,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { auto = true }.testTag("measured-auto"), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = auto, onClick = { auto = true })
                Text(stringResource(R.string.measured_auto_choice), style = MaterialTheme.typography.bodyLarge)
            }
            Row(Modifier.fillMaxWidth().clickable { auto = false }.testTag("measured-by-hand"), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = !auto, onClick = { auto = false })
                Text(stringResource(R.string.measured_by_hand), style = MaterialTheme.typography.bodyLarge)
            }
            if (!auto) {
                val problem = if (n == null) rangeText + if (unit.isEmpty()) "" else " $unit" else null
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it.filter(Char::isDigit).take(3) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = problem?.let { { Text(it) } },
                    isError = problem != null,
                    modifier = Modifier.padding(start = 12.dp).testTag("measured-field"),
                )
                Spacer(Modifier.height(8.dp))
                InfoNote(stringResource(R.string.measured_by_hand_note))
                if (far) {
                    Spacer(Modifier.height(8.dp))
                    InfoNote(stringResource(R.string.measured_far_below, "$measured $unit".trim()), signal = true)
                }
            }
        }
    }
}

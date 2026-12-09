package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.background
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.excusemi.pulsesquared.ui.common.AppTimePicker

/**
 * Pick one of [options]; [onPick] gets its position. At most [Picker.SHORT_MAX] options: a dialog with radio buttons;
 * more: the searchable [PickerSheet] ([groups]: per option the heading it is listed under there).
 */
@Composable
fun ChoiceDialog(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, lines: List<String>? = null, groups: List<String>? = null) {
    if (Picker.long(options.size)) OptionsSheet(title, options, selected, onPick, onDismiss, lines, groups)
    else RadioDialog(title, options, selected, onPick, onDismiss, lines)
}

@Composable
private fun RadioDialog(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, lines: List<String>?) {
    SwDialog(title, onDismiss, confirm = stringResource(R.string.cancel), onConfirm = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            options.forEachIndexed { index, name ->
                Row(Modifier.fillMaxWidth().clickable { onPick(index) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = index == selected, onClick = { onPick(index) })
                    // A line under the option says what it means, where given.
                    val line = lines?.getOrNull(index)?.takeIf { it.isNotBlank() }
                    if (line == null) Text(name, style = MaterialTheme.typography.bodyLarge)
                    else Column(Modifier.padding(vertical = 6.dp)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Enter a whole number inside [range]; [onConfirm] only gets a valid one. */
@Composable
fun NumberDialog(title: String, initial: Int, range: IntRange, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial.toString()) }
    val value = text.toIntOrNull()?.takeIf { it in range }
    SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { value?.let(onConfirm) }, dismiss = stringResource(R.string.cancel), confirmEnabled = value != null) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.filter { c -> c.isDigit() }.take(7) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            supportingText = { Text(stringResource(R.string.range_from_to, range.first, range.last)) },
            isError = value == null,
        )
    }
}

/** Pick a time of day, in 24 or 12 hours as the phone shows it. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(initialHour: Int, initialMinute: Int, onConfirm: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Box(Modifier.background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium).padding(16.dp)) {
            AppTimePicker(
                onConfirm = { state -> onConfirm(state.hour, state.minute) },
                onDismiss = onDismiss,
                initialHour = initialHour,
                initialMinute = initialMinute,
                is24Hour = io.github.excusemi.pulsesquared.i18n.hour24(),
                backgroundColor = MaterialTheme.colorScheme.surfaceContainer,
            )
        }
    }
}

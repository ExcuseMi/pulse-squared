package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.background
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.excusemi.pulsesquared.ui.common.AppTimePicker

/**
 * Pick one of [options]; [onPick] gets its position. At most [Picker.SHORT_MAX] options: a dialog with radio buttons;
 * more: the searchable [PickerSheet] ([groups]: per option the heading it is listed under there).
 * [lines]: per option what it means, under it; [hint]: how to pick, above them all.
 */
@Composable
fun ChoiceDialog(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, lines: List<String>? = null, groups: List<String>? = null,
                 hint: String? = null,
                 /** Under the options, in the dialog: what else can be done there. */
                 below: (@Composable () -> Unit)? = null) {
    if (below == null && Picker.long(options.size)) OptionsSheet(title, options, selected, onPick, onDismiss, lines, groups, hint)
    else RadioDialog(title, options, selected, onPick, onDismiss, lines, below, hint)
}

@Composable
private fun RadioDialog(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, lines: List<String>?, below: (@Composable () -> Unit)?, hint: String?) {
    SwDialog(title, onDismiss, confirm = stringResource(R.string.cancel), onConfirm = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            hint?.let { ChoiceHint(it, Modifier.padding(bottom = 8.dp)) }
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
            below?.invoke()
        }
    }
}

/** How to pick, above the options. */
@Composable
internal fun ChoiceHint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Pick a time of day, in 24 or 12 hours as the phone shows it; [title] says which time ("From", "To"). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(initialHour: Int, initialMinute: Int, onConfirm: (Int, Int) -> Unit, onDismiss: () -> Unit, title: String? = null) {
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium).padding(16.dp)) {
            title?.let { Text(it, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 16.dp, top = 8.dp).testTag(TIME_DIALOG_TITLE_TAG)) }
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

/** The title of a [TimeDialog]. */
const val TIME_DIALOG_TITLE_TAG = "time-dialog-title"

package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/** The ⋮ sheet of one watch. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceOptionsSheet(
    device: DeviceItem,
    onKeepConnected: (Boolean) -> Unit,
    onRename: (String) -> Unit,
    /** Remove the watch; true: delete its data too. */
    onRemove: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    plugins: @Composable () -> Unit = {},
    connection: (@Composable () -> Unit)? = null,
    homeAssistant: Boolean = false,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        DeviceOptions(device, onKeepConnected, onRename, onRemove, plugins, connection, homeAssistant)
    }
}

/** Keep connected in background (per watch; not for the H5600 family, always on), rename, the plugins for this watch, remove (asks first). */
@Composable
fun DeviceOptions(
    device: DeviceItem,
    onKeepConnected: (Boolean) -> Unit,
    onRename: (String) -> Unit,
    /** Remove the watch; true: delete its data too (the remove dialog's choice). */
    onRemove: (Boolean) -> Unit,
    plugins: @Composable () -> Unit = {},
    /** The connection notification (its switch and Android's settings): only for a watch that keeps connected. */
    connection: (@Composable () -> Unit)? = null,
    /** Home Assistant is on: deleting the data names its device too. */
    homeAssistant: Boolean = false,
) {
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text(device.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
        // The model under a name the person gave; nothing when the card shows the model already.
        if (device.model != device.name) {
            Text(device.model, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp))
        }
        // A watch the app does not support: the line that says so, then only Rename and Remove.
        if (!device.supported) {
            Text(stringResource(R.string.watches_only), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 24.dp).padding(top = 12.dp, bottom = 8.dp))
        // The H5600 family keeps connected always: no switch for it ([KeepConnected.fixedOn]).
        } else if (!io.github.excusemi.pulsesquared.session.KeepConnected.fixedOn(device.modelName)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.device_keep_connected), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.device_keep_connected_note),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = device.keepConnected, onCheckedChange = onKeepConnected, modifier = Modifier.padding(start = 12.dp))
            }
        } else {
            Spacer(Modifier.height(8.dp))
        }
        if (device.supported && connection != null && (io.github.excusemi.pulsesquared.session.KeepConnected.fixedOn(device.modelName) || device.keepConnected)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(OPTIONS_CONNECTION_TAG)) { connection() }
        }
        SwListRow(stringResource(R.string.device_rename), icon = Icons.Filled.Edit, onClick = { renaming = true }, modifier = Modifier.padding(horizontal = 8.dp))
        if (device.supported) plugins()
        SwListRow(stringResource(R.string.device_remove_watch), icon = Icons.Filled.Delete, iconTint = MaterialTheme.colorScheme.error,
            onClick = { removing = true }, modifier = Modifier.padding(horizontal = 8.dp))
    }
    if (renaming) RenameDialog(device.name, onDone = { renaming = false; it?.let(onRename) })
    if (removing) RemoveDialog(device.name, homeAssistant, onDone = { delete -> removing = false; if (delete != null) onRemove(delete) })
}

const val OPTIONS_CONNECTION_TAG = "options-connection"

@Composable
fun RenameDialog(current: String, onDone: (String?) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(stringResource(R.string.device_rename_title)) },
        text = { OutlinedTextField(text, { text = it.take(32) }, singleLine = true, label = { Text(stringResource(R.string.device_name)) }) },
        confirmButton = { SwTextButton(stringResource(R.string.ok), { onDone(text) }) },
        dismissButton = { SwTextButton(stringResource(R.string.cancel), { onDone(null) }) },
    )
}

/**
 * After a pairing: an older card of the same model, or a removed watch of it, may be this watch under its old address.
 * One: "Same watch as X?"; several: the person picks which, or none. Dismissed: a watch of its own.
 */
@Composable
fun RePairDialog(candidates: List<RePairCandidate>, onSame: (RePairCandidate) -> Unit, onKeepBoth: () -> Unit) {
    val one = candidates.singleOrNull()
    if (one != null) {
        AlertDialog(
            onDismissRequest = onKeepBoth,
            title = { Text(stringResource(R.string.device_repair_title, one.name)) },
            text = { Text(stringResource(if (one.removed) R.string.device_repair_removed_text else R.string.device_repair_text)) },
            confirmButton = { SwTextButton(stringResource(if (one.removed) R.string.device_same_watch else R.string.device_replace), { onSame(one) }) },
            dismissButton = { SwTextButton(stringResource(if (one.removed) R.string.device_new_watch else R.string.device_keep_both), onKeepBoth) },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onKeepBoth,
        title = { Text(stringResource(R.string.device_repair_which_title)) },
        text = {
            Column {
                Text(stringResource(R.string.device_repair_which_text))
                Spacer(Modifier.height(8.dp))
                candidates.forEach { c ->
                    val label = c.removedAtMs?.let { at ->
                        val day = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                            .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))
                        stringResource(R.string.device_repair_removed_on, c.name, day)
                    } ?: c.name
                    SwTextButton(label, { onSame(c) })
                }
            }
        },
        confirmButton = { SwTextButton(stringResource(R.string.device_new_watch), onKeepBoth) },
    )
}

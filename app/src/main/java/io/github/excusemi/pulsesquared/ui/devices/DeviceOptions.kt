package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.ui.res.pluralStringResource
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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

/** What OK in the rename dialog stores: the typed name, or nothing when it is the one shown. Pure. */
fun renamed(current: String, typed: String): String? = typed.takeIf { it.trim() != current.trim() }

@Composable
fun RenameDialog(current: String, onDone: (String?) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(stringResource(R.string.device_rename_title)) },
        text = { OutlinedTextField(text, { text = it.take(32) }, singleLine = true, label = { Text(stringResource(R.string.device_name)) }) },
        // Unchanged: nothing stored (the shown name kept as an alias would hide a later model pick or renumbering).
        confirmButton = { SwTextButton(stringResource(R.string.ok), { onDone(renamed(current, text)) }) },
        dismissButton = { SwTextButton(stringResource(R.string.cancel), { onDone(null) }) },
    )
}

/**
 * After a pairing: an older card of the same model, or a removed watch of it, may be this watch under its old address.
 * One: "Same watch as X?"; several: the person picks which, or none. Dismissed: a watch of its own. Each old watch
 * shows what tells it apart ([RePairDetails]: its history, when it was last connected, its battery, from a backup);
 * of several, the clearly likely one first and marked ([DevicesModel.recommended]). A tap there only picks: joining two
 * watches takes the button too.
 */
@Composable
fun RePairDialog(candidates: List<RePairCandidate>, onSame: (RePairCandidate) -> Unit, onKeepBoth: () -> Unit) {
    val one = candidates.singleOrNull()
    if (one != null) {
        AlertDialog(
            onDismissRequest = onKeepBoth,
        // A tap beside it is no answer (it would split one watch's history over two ids); Back still keeps both.
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
            title = { Text(stringResource(R.string.device_repair_title, one.name)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(if (one.removed) R.string.device_repair_removed_text else R.string.device_repair_text))
                    RePairFacts(one, Modifier.testTag(REPAIR_DETAILS_TAG))
                }
            },
            confirmButton = { SwTextButton(stringResource(if (one.removed) R.string.device_same_watch else R.string.device_replace), { onSame(one) }) },
            dismissButton = { SwTextButton(stringResource(if (one.removed) R.string.device_new_watch else R.string.device_keep_both), onKeepBoth) },
        )
        return
    }
    val likely = DevicesModel.recommended(candidates)
    val shown = listOfNotNull(likely) + candidates.filter { it != likely }
    var picked by remember { mutableStateOf<String?>(null) }
    val pick = candidates.firstOrNull { it.address == picked }
    AlertDialog(
        onDismissRequest = onKeepBoth,
        // A tap beside it is no answer (it would split one watch's history over two ids); Back still keeps both.
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.device_repair_which_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.device_repair_which_text))
                shown.forEach { c ->
                    io.github.excusemi.pulsesquared.ui.design.SwCard(Modifier.fillMaxWidth().testTag(REPAIR_CANDIDATE_TAG).semantics { selected = c == pick }, onClick = { picked = c.address }, padding = 12.dp) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.material3.RadioButton(selected = c == pick, onClick = null)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (c == likely) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag(REPAIR_LIKELY_TAG)) {
                                // Colour on the mark only, the words in ink.
                                androidx.compose.material3.Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.device_repair_likely), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                            }
                            RePairFacts(c)
                        }
                        }
                    }
                }
            }
        },
        confirmButton = { SwTextButton(stringResource(R.string.device_same_watch), { pick?.let(onSame) }, enabled = pick != null) },
        dismissButton = { SwTextButton(stringResource(R.string.device_new_watch), onKeepBoth) },
    )
}

/** One old watch's name and model, then its facts, one per line; nothing yet while they are read. */
@Composable
private fun RePairFacts(c: RePairCandidate, modifier: Modifier = Modifier) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val full = io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH_YEAR)
    fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(full)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(c.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        if (c.model.isNotBlank() && c.model != c.name) Text(c.model, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        val d = c.details ?: return@Column
        val lines = buildList {
            c.removedAtMs?.let { add(stringResource(R.string.device_repair_removed, day(it))) }
            add(d.lastSeenMs?.let { stringResource(R.string.device_repair_last_seen, day(it)) } ?: stringResource(R.string.device_repair_never_seen))
            add(d.firstDate?.let { first ->
                val (from, to) = io.github.excusemi.pulsesquared.ui.settings.importRange(first, d.lastDate, locale)
                stringResource(R.string.device_repair_history, stringResource(R.string.data_import_range, from, to),
                    stringResource(R.string.data_import_watch, pluralStringResource(R.plurals.data_import_days, d.days, d.days),
                        pluralStringResource(R.plurals.data_import_nights, d.nights, d.nights),
                        pluralStringResource(R.plurals.data_import_workouts, d.workouts, d.workouts)))
            } ?: stringResource(R.string.device_repair_no_history))
            d.battery?.let { add(stringResource(R.string.device_repair_battery, it)) }
            if (d.restored) add(stringResource(R.string.device_repair_from_backup))
        }
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }
    }
}

const val REPAIR_DETAILS_TAG = "repair-details"
const val REPAIR_CANDIDATE_TAG = "repair-candidate"
const val REPAIR_LIKELY_TAG = "repair-likely"

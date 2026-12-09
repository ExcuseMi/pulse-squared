package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.watch.RemovedWatchData

/** A removed watch's name on screen: its last name, else "Watch" and its address. */
@Composable
fun removedName(e: RemovedWatchData.Entry): String =
    e.name.ifBlank { stringResource(R.string.device_removed_unnamed, e.address ?: e.id.removePrefix("gshock-")) }

private fun day(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))

/**
 * Watches page: the watches not paired now that still have data, each with "Delete data" (asks first). Nothing when
 * there are none; nothing is deleted by itself.
 */
@Composable
fun RemovedWatchesGroup(
    items: List<RemovedWatchData.Entry>,
    homeAssistant: Boolean,
    deleting: Set<String> = emptySet(),
    onDelete: (RemovedWatchData.Entry) -> Unit,
) {
    if (items.isEmpty()) return
    var asking by remember { mutableStateOf<RemovedWatchData.Entry?>(null) }
    GroupCard(
        modifier = Modifier.testTag(REMOVED_GROUP_TAG),
        title = stringResource(R.string.device_removed_group),
        rows = items.map { e ->
            {
                SwListRow(
                    removedName(e),
                    subtitle = when {
                        e.removedAtMs != null -> stringResource(R.string.device_removed_on, day(e.removedAtMs))
                        e.lastSeenMs != null -> stringResource(R.string.device_removed_last_seen, day(e.lastSeenMs))
                        else -> stringResource(R.string.device_removed_earlier)
                    },
                    trailing = { SwTextButton(stringResource(R.string.device_delete_data), { asking = e }, busy = e.id in deleting, enabled = e.id !in deleting) },
                )
            }
        },
    )
    InfoNote(stringResource(R.string.device_removed_note))
    asking?.let { e -> DeleteDataDialog(removedName(e), homeAssistant) { yes -> asking = null; if (yes) onDelete(e) } }
}

const val REMOVED_GROUP_TAG = "removed-watches"

/** What deleting a watch's data takes, and what stays (Health Connect's records). */
@Composable
fun WhatGoes(homeAssistant: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.device_delete_what), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        listOfNotNull(R.string.device_delete_history, R.string.device_delete_values, R.string.device_delete_plugins,
            R.string.device_delete_ha.takeIf { homeAssistant }).forEach { id ->
            Row {
                Text("•", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(id), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Text(stringResource(R.string.device_delete_hc), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

/** "Delete the data of X?": what goes, then Delete (a mark of danger on the button only) or Cancel. */
@Composable
fun DeleteDataDialog(name: String, homeAssistant: Boolean, onDone: (Boolean) -> Unit) {
    SwDialog(
        title = stringResource(R.string.device_delete_data_title, name),
        onDismiss = { onDone(false) },
        confirm = stringResource(R.string.device_delete),
        onConfirm = { onDone(true) },
        dismiss = stringResource(R.string.cancel),
        destructive = true,
    ) { WhatGoes(homeAssistant) }
}

/**
 * "Remove X?": unpaired, and the choice of its data. Keep it (the default: paired again, it has everything back) or
 * delete it with the watch (what goes is listed). [onDone]: null for Cancel, else whether to delete its data.
 */
@Composable
fun RemoveDialog(name: String, homeAssistant: Boolean = false, onDone: (Boolean?) -> Unit) {
    var delete by remember { mutableStateOf(false) }
    SwDialog(
        title = stringResource(R.string.device_remove_title, name),
        onDismiss = { onDone(null) },
        confirm = stringResource(R.string.device_remove),
        onConfirm = { onDone(delete) },
        dismiss = stringResource(R.string.cancel),
        destructive = true,
    ) {
        Column(Modifier.selectableGroup()) {
            Text(stringResource(R.string.device_remove_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.padding(top = 8.dp))
            Choice(stringResource(R.string.device_remove_keep), stringResource(R.string.device_remove_keep_sub), !delete, "remove-keep") { delete = false }
            Choice(stringResource(R.string.device_remove_delete), null, delete, "remove-delete") { delete = true }
            if (delete) WhatGoes(homeAssistant, Modifier.padding(start = 36.dp, top = 4.dp))
        }
    }
}

@Composable
private fun Choice(title: String, sub: String?, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 4.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(end = 16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

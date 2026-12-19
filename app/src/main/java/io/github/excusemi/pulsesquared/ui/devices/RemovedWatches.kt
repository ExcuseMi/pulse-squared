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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.DateText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.watch.RemovedWatchData

/** A removed watch's name on screen: its last name, else "Watch" and its address's last two bytes ([removedShortId]). */
@Composable
fun removedName(e: RemovedWatchData.Entry): String =
    e.name.ifBlank { stringResource(R.string.device_removed_unnamed, removedShortId(e)) }

/** "..EE:FF": the last two bytes of a removed watch's address (or of its id), never the full address. Pure. */
fun removedShortId(e: RemovedWatchData.Entry): String {
    val hex = (e.address ?: e.id.removePrefix("gshock-")).filter { it.isLetterOrDigit() }.uppercase()
    return if (hex.length < 4) ".." + hex else "..${hex.takeLast(4).take(2)}:${hex.takeLast(2)}"
}

private fun zoned(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())

/** "Fri 12 Dec 14:03" (with the year when it is not this year's), to the minute in the phone's clock. */
@Composable
private fun lastConnected(ms: Long, nowMs: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val t = zoned(ms)
    val skeleton = if (t.year == zoned(nowMs).year) DateText.WEEKDAY_DAY_MONTH else DateText.WEEKDAY_DAY_MONTH_YEAR
    return DateText.withTime(locale, skeleton, hour24()).format(t)
}

/** "34 days (12 Nov - 15 Dec)", the year added when a date is not this year's. */
@Composable
private fun daysText(h: RemovedWatchData.History, nowMs: Long): String {
    val days = pluralStringResource(R.plurals.device_kept_days, h.days, h.days)
    val first = h.firstDay?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: return days
    val last = h.lastDay?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: first
    val year = zoned(nowMs).year
    val locale = LocalConfiguration.current.locales[0]
    val f = DateText.pattern(locale, if (first.year == year && last.year == year) DateText.DAY_MONTH else DateText.DAY_MONTH_YEAR)
    return if (first == last) stringResource(R.string.device_kept_one_day, days, first.format(f))
    else stringResource(R.string.device_kept_range, days, first.format(f), last.format(f))
}

/**
 * The health history in words: "34 days (12 Nov - 15 Dec), 20 nights, 3 workouts" (with [heartRate] also the days
 * with heart rate); "No health data" when there is none.
 */
@Composable
fun historyText(h: RemovedWatchData.History, nowMs: Long, heartRate: Boolean = false): String {
    if (h.isEmpty) return stringResource(R.string.device_kept_no_health)
    return listOfNotNull(
        h.days.takeIf { it > 0 }?.let { daysText(h, nowMs) },
        h.nights.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.device_kept_nights, it, it) },
        h.workouts.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.device_kept_workouts, it, it) },
        h.hrDays.takeIf { heartRate && it > 0 }?.let { pluralStringResource(R.plurals.device_kept_hr_days, it, it) },
    ).joinToString(", ")
}

/**
 * Under a removed watch's name: its model when known and not in the name, and when it was last connected (to the
 * minute, or that the app kept no time); then what it keeps, once counted.
 */
@Composable
fun removedSubtitle(e: RemovedWatchData.Entry, nowMs: Long): String {
    val name = removedName(e)
    val connected = e.lastSeenMs?.let { stringResource(R.string.device_removed_last_connected, lastConnected(it, nowMs)) }
        ?: stringResource(R.string.device_removed_last_connected_unknown)
    val first = e.model?.takeIf { !name.contains(it, ignoreCase = true) }?.let { stringResource(R.string.device_removed_model_line, it, connected) } ?: connected
    val kept = e.kept?.let { k -> if (k.isEmpty) stringResource(R.string.device_kept_nothing) else historyText(k.history, nowMs) }
    return listOfNotNull(first, kept).joinToString("\n")
}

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
    nowMs: Long = System.currentTimeMillis(),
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
                    subtitle = removedSubtitle(e, nowMs),
                    subtitleLines = 6,
                    trailing = { SwTextButton(stringResource(R.string.device_delete_data), { asking = e }, busy = e.id in deleting, enabled = e.id !in deleting) },
                )
            }
        },
    )
    InfoNote(stringResource(R.string.device_removed_note))
    asking?.let { a ->
        // The row's latest counts (they may come after the dialog opened).
        val e = items.firstOrNull { it.id == a.id } ?: a
        DeleteDataDialog(removedName(e), homeAssistant, e.kept, nowMs) { yes -> asking = null; if (yes) onDelete(e) }
    }
}

const val REMOVED_GROUP_TAG = "removed-watches"

/**
 * What deleting a watch's data takes, and what stays (Health Connect's records). With [kept] (counted): what this
 * watch has, per kind, or that it has nothing besides its name; without: the kinds only.
 */
@Composable
fun WhatGoes(homeAssistant: Boolean, modifier: Modifier = Modifier, kept: RemovedWatchData.Kept? = null, nowMs: Long = System.currentTimeMillis()) {
    val ha = homeAssistant && (kept == null || kept.homeAssistant)
    val lines: List<String> = if (kept == null) {
        listOfNotNull(R.string.device_delete_history, R.string.device_delete_values, R.string.device_delete_plugins,
            R.string.device_delete_ha.takeIf { ha }).map { stringResource(it) }
    } else {
        listOfNotNull(
            kept.history.takeIf { !it.isEmpty }?.let { stringResource(R.string.device_delete_history_counted, historyText(it, nowMs, heartRate = true)) },
            kept.values.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.device_kept_values, it, it) },
            stringResource(R.string.device_delete_ha).takeIf { ha },
        )
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (lines.isEmpty() || kept?.isEmpty == true) {
            Text(stringResource(R.string.device_kept_nothing), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        } else {
            Text(stringResource(R.string.device_delete_what), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            lines.forEach { line ->
                Row {
                    Text("•", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(8.dp))
                    Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        Text(stringResource(R.string.device_delete_hc), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

/**
 * "Delete the data of X?": what goes ([kept]: counted, else the kinds), then Delete (a mark of danger on the button
 * only) or Cancel.
 */
@Composable
fun DeleteDataDialog(
    name: String,
    homeAssistant: Boolean,
    kept: RemovedWatchData.Kept? = null,
    nowMs: Long = System.currentTimeMillis(),
    onDone: (Boolean) -> Unit,
) {
    SwDialog(
        title = stringResource(R.string.device_delete_data_title, name),
        onDismiss = { onDone(false) },
        confirm = stringResource(R.string.device_delete),
        onConfirm = { onDone(true) },
        dismiss = stringResource(R.string.cancel),
        destructive = true,
    ) { WhatGoes(homeAssistant, kept = kept, nowMs = nowMs) }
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

package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.waypoints.Waypoint
import io.github.excusemi.pulsesquared.waypoints.WaypointText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What a waypoint's row and the group can do. */
class WaypointActions(
    val open: (Waypoint) -> Unit = {},
    val share: (Waypoint) -> Unit = {},
    val delete: (Waypoint) -> Unit = {},
    val makePlace: (Waypoint) -> Unit = {},
    val export: () -> Unit = {},
)

const val WAYPOINTS_TAG = "places-waypoints"
const val WAYPOINT_ROW_TAG = "waypoint-"
const val WAYPOINT_EXPORT_TAG = "waypoints-export"

/** "7 Dec 2026, 14:30" in [zone], the app's clock ([hour24]). */
fun waypointTime(w: Waypoint, zone: ZoneId, locale: Locale, hour24: Boolean): String =
    DateTimeFormatter.ofPattern((if (locale.language == "de") "d. MMM yyyy, " else "d MMM yyyy, ") + if (hour24) "HH:mm" else "h:mm a", locale).format(Instant.ofEpochMilli(w.time).atZone(zone))

/**
 * The Waypoints group: newest first, each with its name (or "Waypoint"), date and time, the coordinates small; a tap
 * opens it in a map app, its menu shares, makes a place of it or deletes it. Export as GPX last. Empty: how to save one.
 */
@Composable
fun WaypointsGroup(list: List<Waypoint>, actions: WaypointActions, zone: ZoneId = ZoneId.systemDefault(), hour24: Boolean = true) {
    val locale = LocalConfiguration.current.locales[0]
    val fallback = stringResource(R.string.wp_one)
    var deleting by remember { mutableStateOf<Waypoint?>(null) }
    val rows = buildList<@Composable () -> Unit> {
        if (list.isEmpty()) add {
            SwListRow(stringResource(R.string.wp_empty_title), subtitle = stringResource(R.string.wp_empty), subtitleLines = 4, icon = Icons.Filled.Place)
        }
        list.forEach { w ->
            add {
                val accuracy = w.accuracyM?.let { stringResource(R.string.wp_accuracy, Math.round(it)) }
                val sub = waypointTime(w, zone, locale, hour24) + "\n" + WaypointText.coordinates(w) + (accuracy?.let { " · $it" } ?: "")
                SwListRow(w.name.ifBlank { fallback }, Modifier.testTag(WAYPOINT_ROW_TAG + w.id), subtitle = sub, icon = Icons.Filled.Place,
                    onClick = { actions.open(w) }, trailing = { WaypointMenu(w, actions) { deleting = w } })
            }
        }
        if (list.isNotEmpty()) add {
            SwListRow(stringResource(R.string.wp_export), Modifier.testTag(WAYPOINT_EXPORT_TAG), subtitle = stringResource(R.string.wp_export_sub),
                icon = Icons.Filled.FileDownload, onClick = actions.export)
        }
    }
    GroupCard(Modifier.testTag(WAYPOINTS_TAG).searchTarget("places/waypoints"), title = stringResource(R.string.wp_title), rows = rows)
    InfoNote(stringResource(R.string.wp_note))
    deleting?.let { w ->
        SwDialog(stringResource(R.string.wp_delete_q), onDismiss = { deleting = null }, confirm = stringResource(R.string.wp_delete), destructive = true,
            dismiss = stringResource(R.string.cancel), onConfirm = { deleting = null; actions.delete(w) })
    }
}

@Composable
private fun WaypointMenu(w: Waypoint, actions: WaypointActions, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.wp_more)) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.wp_show)) }, leadingIcon = { Icon(Icons.Filled.Map, null) }, onClick = { open = false; actions.open(w) })
            DropdownMenuItem(text = { Text(stringResource(R.string.wp_share)) }, leadingIcon = { Icon(Icons.Filled.Share, null) }, onClick = { open = false; actions.share(w) })
            DropdownMenuItem(text = { Text(stringResource(R.string.wp_make_place)) }, leadingIcon = { Icon(Icons.Filled.AddLocationAlt, null) }, onClick = { open = false; actions.makePlace(w) })
            DropdownMenuItem(text = { Text(stringResource(R.string.wp_delete)) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { open = false; onDelete() })
        }
    }
}

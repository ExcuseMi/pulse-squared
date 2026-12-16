package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryTexts
import io.github.excusemi.pulsesquared.watch.WatchModels

/**
 * The words beside the watch in the Watch tab's header, at most three lines on a narrow phone with large text: the
 * model on one line ("GBX-H5600KI-5", else the family "GBX-H5600": a model number never breaks), then the connection
 * with "Syncs today: 65 of 81" beside it when it fits, else a shorter count beside it or on its own line.
 */
@Composable
internal fun WatchHeaderText(ui: DeviceUi, onBattery: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val max = constraints.maxWidth
        fun width(text: String, style: androidx.compose.ui.text.TextStyle) = measurer.measure(text, style, softWrap = false, maxLines = 1).size.width
        val titleStyle = MaterialTheme.typography.titleMedium
        val family = WatchModels.familyName(ui.name)
        val full = ui.model.ifBlank { family }.ifBlank { stringResource(R.string.device_watch) }
        // The battery at the end of the name row: the H5600's glyph alone, another watch its level in words.
        val percent = ui.batteryNow?.percent ?: ui.battery
        val steps = ui.batteryNow?.steps ?: io.github.excusemi.pulsesquared.battery.BatteryScale.isH5600(ui.name)
        val res = LocalContext.current.resources
        val level = if (steps && percent != null) null else ui.batteryNow?.let { BatteryTexts.level(res, it) } ?: percent?.let { "$it%" }
            ?: if (ui.refreshing && ui.connected) "…" else "--"
        val density = androidx.compose.ui.platform.LocalDensity.current
        val padPx: Int = with(density) { (BATTERY_PAD * 2).roundToPx() }
        val batteryWidth: Int = padPx + (if (level == null) with(density) { BATTERY_GLYPH.roundToPx() } else width(level, titleStyle))
        val name = if (width(full, titleStyle) + batteryWidth <= max || family.isBlank()) full else family
        val status = linkStatusNow(ui.connected)
        val syncStyle = MaterialTheme.typography.labelMedium
        val day = ui.syncs?.takeIf { it.total > 0 }
        val syncs = day?.let { d ->
            listOf(
                stringResource(R.string.device_syncs_today, d.ok, d.total),
                androidx.compose.ui.res.pluralStringResource(R.plurals.device_syncs_today_short, d.total, d.ok, d.total),
                androidx.compose.ui.res.pluralStringResource(R.plurals.device_syncs_shortest, d.total, d.ok, d.total),
            )
        }.orEmpty()
        val dot = with(density) { (LINK_DOT + LINK_DOT_GAP).roundToPx() }
        val statusWidth = dot + width(status, MaterialTheme.typography.labelMedium)
        val beside = syncs.firstOrNull { statusWidth + width(SYNC_SEPARATOR + it, syncStyle) <= max }
        val below = if (beside == null) syncs.firstOrNull { width(it, syncStyle) <= max } ?: syncs.lastOrNull() else null
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = titleStyle, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).testTag(WATCH_HEADER_NAME_TAG))
                // The battery opens its page: the level over time. No caption: the glyph says it, a screen reader gets the words.
                androidx.compose.foundation.layout.Box(
                    Modifier.clip(MaterialTheme.shapes.small)
                        .clickable(onClickLabel = stringResource(R.string.battery_open_page), onClick = onBattery)
                        .padding(horizontal = BATTERY_PAD, vertical = 2.dp).testTag(BATTERY_TAG),
                    contentAlignment = Alignment.Center,
                ) {
                    if (level == null && percent != null) {
                        io.github.excusemi.pulsesquared.ui.battery.BatteryGlyph(percent, true, width = BATTERY_GLYPH, watchLow = ui.batteryNow?.family?.low,
                            ink = MaterialTheme.colorScheme.onSurfaceVariant, description = io.github.excusemi.pulsesquared.ui.battery.batterySpoken(percent, true))
                    } else Text(level.orEmpty(), style = titleStyle, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                }
            }
            // Quiet while all syncs got through, in ink once one did not.
            val syncColor = if ((day?.failed ?: 0) > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            if (beside != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinkStatusText(ui.connected, text = status)
                    Text(SYNC_SEPARATOR + beside, style = syncStyle, color = syncColor, maxLines = 1, modifier = Modifier.testTag(SYNCS_TAG))
                }
            } else {
                LinkStatusText(ui.connected, text = status)
                below?.let { Text(it, style = syncStyle, color = syncColor, maxLines = 1, modifier = Modifier.testTag(SYNCS_TAG)) }
            }
        }
    }
}

private const val SYNC_SEPARATOR = " · "
private val BATTERY_GLYPH = 28.dp
private val BATTERY_PAD = 6.dp

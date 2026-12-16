package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.session.OpenOnConnect
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/** One watch in the picker: its name, connection and battery (null: no reading). */
data class PickerWatch(val address: String, val name: String, val status: WatchStatus, val battery: Int? = null) {
    /** The H5600 family: its level as the watch shows it ("4 bars"). */
    val steps: Boolean get() = io.github.excusemi.pulsesquared.battery.BatteryScale.isH5600(name)
}

/** The top bar chip's sheet (several watches): the watches, one tap opens one; the Battery page and the Watches page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchPickerSheet(
    watches: List<PickerWatch>,
    opened: String?,
    onPick: (String) -> Unit,
    onBattery: (() -> Unit)?,
    onAllWatches: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        WatchPicker(watches, opened, { onDismiss(); onPick(it) }, onBattery?.let { b -> { onDismiss(); b() } }, { onDismiss(); onAllWatches() })
    }
}

@Composable
fun WatchPicker(
    watches: List<PickerWatch>,
    opened: String?,
    onPick: (String) -> Unit,
    onBattery: (() -> Unit)?,
    onAllWatches: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp).testTag(WATCH_PICKER_TAG)) {
        Text(stringResource(R.string.multi_picker_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        watches.forEach { w ->
            val mine = OpenOnConnect.sameAddress(w.address, opened)
            SwListRow(
                w.name,
                subtitle = stringResource(statusText(w.status)),
                leading = { StatusDot(w.status) },
                onClick = { onPick(w.address) },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // The H5600 family: the glyph alone, a screen reader gets the word.
                        w.battery?.let {
                            if (w.steps) io.github.excusemi.pulsesquared.ui.battery.BatteryGlyph(it, true, ink = MaterialTheme.colorScheme.onSurfaceVariant,
                                description = io.github.excusemi.pulsesquared.ui.battery.batterySpoken(it, true))
                            else Text(io.github.excusemi.pulsesquared.battery.BatteryScale.text(androidx.compose.ui.platform.LocalContext.current.resources, it, false), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                        if (mine) {
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.multi_picker_shown), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
                modifier = Modifier.testTag("$WATCH_PICKER_TAG:${w.address.uppercase()}"),
            )
        }
        onBattery?.let { SwListRow(stringResource(R.string.battery_page_title), icon = Icons.Filled.BatteryStd, opens = true, onClick = it, modifier = Modifier.testTag(WATCH_PICKER_BATTERY_TAG)) }
        SwListRow(stringResource(R.string.device_switch_watch), icon = Icons.Filled.SwapHoriz, opens = true, onClick = onAllWatches, modifier = Modifier.testTag(WATCH_PICKER_ALL_TAG))
    }
}

@Composable
private fun StatusDot(status: WatchStatus) {
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Watch, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.align(Alignment.BottomEnd).size(8.dp).clip(CircleShape).background(statusColor(status)))
    }
}

const val WATCH_PICKER_TAG = "watch-picker"
const val WATCH_PICKER_BATTERY_TAG = "watch-picker-battery"
const val WATCH_PICKER_ALL_TAG = "watch-picker-all"

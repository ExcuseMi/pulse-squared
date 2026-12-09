package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.sync.GmwProbeLog
import io.github.excusemi.pulsesquared.sync.H5600Firmware
import org.avmedia.gshockapi.io.H5600Version
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/**
 * Device > About this watch: the firmware version and the connection time-out a GMW-B5000 family watch gave at its
 * last visit (`20` bytes 3 and 4, `11` byte 14), or the software versions of an H5600 family watch (`20`, decoded by
 * [H5600Firmware]), read-only. Nothing for a watch that never gave them.
 */
@Composable
fun WatchFirmwareRow(watch: String) {
    val context = LocalContext.current
    val (firmware, timeout) = remember(watch) { GmwProbeLog.kept(context, watch) }
    var h5600 by remember(watch) { mutableStateOf(H5600Firmware.kept(context, watch)) }
    // The answer of the watch's connection, kept for when it is away.
    LaunchedEffect(watch) { H5600Firmware.refresh(context, watch)?.let { h5600 = it } }
    val v = h5600
    if (firmware == null && timeout == null && v == null) return
    if (firmware == null && timeout == null && v != null) H5600FirmwareRow(v) else FirmwareRow(firmware, timeout)
}

/** The row itself, for the screen and its screenshots. */
@Composable
fun FirmwareRow(firmware: String?, timeoutMin: Int?) {
    val title = firmware?.let { stringResource(R.string.device_firmware, it) } ?: stringResource(R.string.device_firmware_unknown)
    val subtitle = timeoutMin?.let { stringResource(R.string.device_connection_timeout, it) }
    GroupCard(rows = listOf { SwListRow(title, subtitle = subtitle, icon = Icons.Filled.Info) })
}

/** An H5600 family watch: "Firmware 18", then its second processor and Bluetooth versions when the answer had them. */
@Composable
fun H5600FirmwareRow(v: H5600Version.Version) {
    val parts = listOfNotNull(
        v.sub?.let { stringResource(R.string.device_firmware_sub, it) },
        v.bluetooth?.let { stringResource(R.string.device_firmware_ble, it) },
    )
    GroupCard(rows = listOf {
        SwListRow(stringResource(R.string.device_firmware, H5600Version.text(v)), subtitle = parts.joinToString(", ").ifEmpty { null },
            icon = Icons.Filled.Info, modifier = Modifier.testTag("about-firmware"))
    })
}

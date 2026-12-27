package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.annotation.StringRes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.session.OpenOnConnect
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwScreen

/** Everything the Devices page shows; pure, for the screen and its screenshot tests. */
data class DevicesUi(
    val devices: List<DeviceItem> = emptyList(),
    val summaries: Map<String, WatchSummary> = emptyMap(),
    val session: SessionState = SessionState(),
    val kept: Set<String> = emptySet(),
    val waiting: String? = null,
    val nowMs: Long = System.currentTimeMillis(),
    /** The watches whose card is being read now (addresses, upper case). */
    val reading: Set<String> = emptySet(),
    /** Each watch's own session, by address (upper case). */
    val sessions: Map<String, SessionState>? = null,
    /** Several watches: each watch's role text, by address (upper case). */
    val roles: Map<String, Int> = emptyMap(),
    /** The watches not paired now that still have data (Removed watches), and those whose data is being deleted. */
    val removed: List<io.github.excusemi.pulsesquared.watch.RemovedWatchData.Entry> = emptyList(),
    val deleting: Set<String> = emptySet(),
    /** Home Assistant is on: deleting a watch's data names its device there too. */
    val homeAssistant: Boolean = false,
    /** The model of the watch the last pairing refused (not supported); null: none. */
    val refused: String? = null,
    /** The name of the watch picked in "Add a watch" that the app has already; null: none. */
    val already: String? = null,
    /** The updater's state ([io.github.excusemi.pulsesquared.flavor.AppUpdates.devicesUpdate]); null: a build without it. */
    val update: io.github.excusemi.pulsesquared.flavor.DevicesUpdate? = null,
    /** Check for updates was tapped on this page: its row shows the result until a build waits. */
    val updateChecked: Boolean = false,
    /** The cards a restore brought, not linked on this phone yet (addresses, upper case): the first pairing joins them. */
    val restored: Set<String> = emptySet(),
)

class DevicesActions(
    val open: (DeviceItem) -> Unit = {},
    val options: (DeviceItem) -> Unit = {},
    val cancelWaiting: () -> Unit = {},
    /** "Add a watch": Android's companion device chooser. */
    val add: () -> Unit = {},
    val openUrl: OpenUrl? = null,
    /** "Delete data" of a removed watch, after the person said yes. */
    val deleteData: (io.github.excusemi.pulsesquared.watch.RemovedWatchData.Entry) -> Unit = {},
    /** The menu's Check for updates, and the row's Install (a tap only). */
    val checkUpdate: () -> Unit = {},
    val installUpdate: () -> Unit = {},
    /** The menu's About (versions, updates, licences); null: no such entry. */
    val openAbout: (() -> Unit)? = null,
    /** Restore from a backup before the first watch is linked; null: not offered. */
    val restore: (() -> Unit)? = null,
)

/** The landing page: the known watches as cards, then "Add a watch". No watch yet: the welcome, then the add card. */
@Composable
fun DevicesContent(
    ui: DevicesUi, actions: DevicesActions, topActions: @Composable RowScope.() -> Unit = {}, notice: (@Composable () -> Unit)? = null,
) {
    SwScreen(stringResource(R.string.device_devices), actions = { topActions(); DevicesMenu(ui.update != null, actions) }) {
        notice?.invoke()
        DevicesUpdateRow(ui.update, ui.updateChecked, actions)
        val newer = ui.update?.readyVersion != null
        // No watch the app supports (none, or only another model's): the welcome, then that watch's card with its line.
        val noneSupported = ui.devices.none { it.supported }
        if (noneSupported) Welcome()
        ui.devices.forEach { d ->
            if (!d.supported) { UnsupportedCard(d, actions, newer); return@forEach }
            DeviceCard(
                device = d,
                // Several watches: each card its own watch's session; one watch at a time: the one session.
                status = WatchStatus.of(d.address, ui.sessions?.let { it[d.address.uppercase()] ?: SessionState() } ?: ui.session, d.address.uppercase() in ui.kept, sync = io.github.excusemi.pulsesquared.session.WatchRoles.isSync(d.address)),
                role = ui.roles[d.address.uppercase()],
                summary = ui.summaries[d.address.uppercase()] ?: WatchSummary(),
                waiting = OpenOnConnect.sameAddress(ui.waiting, d.address),
                reading = d.address.uppercase() in ui.reading,
                nowMs = ui.nowMs,
                kept = d.address.uppercase() in ui.kept,
                actions = actions,
            )
        }
        // A watch a restore brought is not linked yet: the watch to add is still "your watch".
        val noneLinked = ui.devices.none { it.supported && it.address.uppercase() !in ui.restored }
        // A new, empty app: the restore comes first, before the watch is added. Later it waits under the add card.
        val fresh = ui.devices.isEmpty() && ui.removed.isEmpty()
        if (fresh) RestoreFirst(restoredHere = false, actions.restore)
        SectionLabel(stringResource(if (noneLinked) R.string.device_add_your_watch else R.string.device_another_watch))
        AddCard(ui.devices.firstOrNull { it.isLastUsed && it.supported }?.modelName.orEmpty(), actions, ui.refused, newer, ui.already)
        if (noneLinked && !fresh) RestoreFirst(restoredHere = ui.restored.isNotEmpty(), actions.restore)
        RemovedWatchesGroup(ui.removed, ui.homeAssistant, ui.deleting, actions.deleteData, nowMs = ui.nowMs)
    }
}

/**
 * The top bar's menu: Check for updates (a build with the updater) and About. The page is reached without a supported
 * watch, where the tabs and their settings are not, so updating the app (a newer version may support the watch) and
 * About stay one menu away.
 */
@Composable
private fun RowScope.DevicesMenu(updater: Boolean, actions: DevicesActions) {
    if (!updater && actions.openAbout == null) return
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(DEVICES_MENU_TAG)) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
        }
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            if (updater) androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.device_check_updates)) },
                onClick = { open = false; actions.checkUpdate() }, modifier = Modifier.testTag(DEVICES_MENU_CHECK_TAG))
            actions.openAbout?.let { about ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.settings2_about)) },
                    onClick = { open = false; about() }, modifier = Modifier.testTag(DEVICES_MENU_ABOUT_TAG))
            }
        }
    }
}

/**
 * The update on the Devices page: a waiting build as "Update ready: 0.1.x" with Install (only a tap installs); else,
 * after Check for updates on this page, that check's line (Checking..., Up to date). Nothing otherwise, nor in a build
 * without the updater ([update] null).
 */
@Composable
fun DevicesUpdateRow(update: io.github.excusemi.pulsesquared.flavor.DevicesUpdate?, checked: Boolean, actions: DevicesActions) {
    update ?: return
    val version = update.readyVersion
    if (version != null) {
        io.github.excusemi.pulsesquared.ui.design.GroupCard(modifier = Modifier.testTag(DEVICES_UPDATE_TAG), rows = listOf {
            io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.device_update_ready, version),
                subtitle = update.installing ?: update.whatsNew?.let { stringResource(R.string.update_whats_new, it) } ?: stringResource(R.string.device_update_install_sub), icon = Icons.Filled.SystemUpdate, onClick = actions.installUpdate,
                trailing = {
                    if (update.installing != null) io.github.excusemi.pulsesquared.ui.design.RowBusy()
                    else SwTextButton(stringResource(R.string.device_update_install), actions.installUpdate, modifier = Modifier.testTag(DEVICES_UPDATE_INSTALL_TAG))
                })
        })
    } else if (checked) {
        io.github.excusemi.pulsesquared.ui.design.GroupCard(modifier = Modifier.testTag(DEVICES_UPDATE_TAG), rows = listOf {
            // A tap checks again.
            io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.device_check_updates),
                subtitle = update.status.ifBlank { null }, icon = Icons.Filled.SystemUpdate, onClick = actions.checkUpdate)
        })
    }
}

const val DEVICES_MENU_TAG = "devices-menu"
const val DEVICES_MENU_CHECK_TAG = "devices-menu-check"
const val DEVICES_MENU_ABOUT_TAG = "devices-menu-about"
const val DEVICES_UPDATE_TAG = "devices-update"
const val DEVICES_UPDATE_INSTALL_TAG = "devices-update-install"
const val UNSUPPORTED_UPDATE_TAG = "unsupported-update"

@Composable
private fun Welcome() {
    Column(
        Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 16.dp).testTag("welcome"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PulseSquaredMark(MaterialTheme.colorScheme.primary, width = 96.dp)
        Spacer(Modifier.height(16.dp))
        Text("Pulse Squared", style = MaterialTheme.typography.displaySmall) // same in every language
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.device_welcome),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Before the first watch is linked: Restore from a backup, so the backup's watch is here first and the pairing joins it
 * (its history stays one watch). Once restored, a line says the pairing continues that watch instead.
 */
@Composable
private fun RestoreFirst(restoredHere: Boolean, onRestore: (() -> Unit)?) {
    if (restoredHere) {
        io.github.excusemi.pulsesquared.ui.design.InfoNote(stringResource(R.string.device_restored_note), Modifier.testTag(RESTORED_NOTE_TAG))
        return
    }
    onRestore ?: return
    io.github.excusemi.pulsesquared.ui.design.GroupCard(modifier = Modifier.testTag(RESTORE_FIRST_TAG), rows = listOf {
        io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.device_restore_first), subtitle = stringResource(R.string.device_restore_first_sub),
            icon = Icons.Filled.Restore, onClick = onRestore)
    })
}

const val RESTORE_FIRST_TAG = "restore-first"
const val RESTORED_NOTE_TAG = "restored-note"

/** The colour of a status: connected in the steps green, waiting in the signal amber, not connected muted. */
@Composable
fun statusColor(status: WatchStatus): Color = when (status) {
    WatchStatus.CONNECTED -> Sw.colors.steps
    WatchStatus.WAITING -> Sw.colors.signal
    WatchStatus.NOT_CONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
}

@StringRes
fun statusText(status: WatchStatus): Int = when (status) {
    WatchStatus.CONNECTED -> R.string.device_connected
    WatchStatus.WAITING -> R.string.device_waiting
    WatchStatus.NOT_CONNECTED -> R.string.device_not_connected
}

/** "5 min ago" and the like for [DevicesModel.ago]. */
@Composable
fun agoText(ago: DevicesModel.Ago): String = when (ago.unit) {
    DevicesModel.AgoUnit.NEVER -> stringResource(R.string.device_ago_never)
    DevicesModel.AgoUnit.JUST_NOW -> stringResource(R.string.device_ago_just_now)
    DevicesModel.AgoUnit.MINUTES -> stringResource(R.string.device_ago_min, ago.n)
    DevicesModel.AgoUnit.HOURS -> stringResource(R.string.device_ago_hours, ago.n)
    DevicesModel.AgoUnit.DAYS -> stringResource(R.string.device_ago_days, ago.n)
}

@Composable
private fun DeviceCard(
    device: DeviceItem,
    status: WatchStatus,
    summary: WatchSummary,
    waiting: Boolean,
    nowMs: Long,
    actions: DevicesActions,
    reading: Boolean = false,
    /** Keeps connected: its link health of today shows under the facts. */
    kept: Boolean = false,
    /** Several watches: the watch's role ("Always connected", "Connects when the watch asks"); null: none shown. */
    @androidx.annotation.StringRes role: Int? = null,
) {
    val shown = if (waiting && status == WatchStatus.NOT_CONNECTED) WatchStatus.WAITING else status
    SwCard(onClick = { actions.open(device) }, padding = 0.dp) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            WatchPicture(device.watchKey, device.modelName, Modifier.alpha(if (shown == WatchStatus.NOT_CONNECTED) 0.6f else 1f), size = 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Colour on the dot only, the word in ink.
                    androidx.compose.foundation.layout.Box(Modifier.size(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(statusColor(shown)))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(statusText(shown)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                }
                role?.let { Text(stringResource(it), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.testTag("watch_role")) }
            }
            IconButton(onClick = { actions.options(device) }) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.device_watch_options))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val h5600 = io.github.excusemi.pulsesquared.battery.BatteryScale.isH5600(device.modelName)
            val level = summary.battery
            // The H5600 family: the glyph alone says the level, a screen reader gets the word.
            if (h5600 && level != null) GlyphFact(stringResource(R.string.today_battery), level, Modifier.weight(1f))
            else Fact(stringResource(R.string.today_battery), level?.let {
                io.github.excusemi.pulsesquared.battery.BatteryScale.text(androidx.compose.ui.platform.LocalContext.current.resources, it, false)
            } ?: "--", Modifier.weight(1f))
            Fact(stringResource(R.string.device_synced), agoText(DevicesModel.ago(summary.lastSyncMs, nowMs)), Modifier.weight(1.3f))
            val locale = LocalConfiguration.current.locales[0]
            // A watch without a step counter has no steps cell (never another watch's steps).
            if (summary.countsSteps) Fact(stringResource(R.string.today), summary.stepsToday?.let { java.text.NumberFormat.getIntegerInstance(locale).format(it) } ?: "--", Modifier.weight(1f),
                unit = if (summary.stepsToday != null) stringResource(R.string.today_unit_steps) else "")
            else Spacer(Modifier.weight(1f))
        }
        // Not connected: no "No disconnections today" next to the wait (the lines must agree).
        if (kept) io.github.excusemi.pulsesquared.ui.device.LinkDayLine(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), nowMs, watch = device.watchKey,
            showNone = shown == WatchStatus.CONNECTED)
        if (shown != WatchStatus.CONNECTED) DevicesModel.lastSeenShown(summary.lastSeen, summary.lastSyncMs)?.let { p ->
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 4.dp)) { LastSeenRow(p) }
        }
        if (reading) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("reading"), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.device_reading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        if (DevicesModel.waitingLineShown(waiting, status)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.device_waiting_for, device.name),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), maxLines = 1,
                )
                SwTextButton(stringResource(R.string.cancel), actions.cancelWaiting)
            }
        }
    }
}

@Composable
private fun GlyphFact(label: String, percent: Int, modifier: Modifier) {
    Column(modifier) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        io.github.excusemi.pulsesquared.ui.battery.BatteryGlyph(percent, true, Modifier.padding(top = 6.dp).testTag("watch_card_battery"), width = 32.dp,
            ink = MaterialTheme.colorScheme.onSurfaceVariant, description = io.github.excusemi.pulsesquared.ui.battery.batterySpoken(percent, true))
    }
}

@Composable
private fun Fact(label: String, value: String, modifier: Modifier, color: Color = MaterialTheme.colorScheme.onSurface, unit: String = "") {
    Column(modifier) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = SwType.value, color = color, maxLines = 1)
            if (unit.isNotEmpty()) {
                Text(" $unit", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

/**
 * A paired watch the app does not support: its name, "Not supported" and the line that says which watches the app
 * works with. Nothing of it is read or shown; a tap opens its options (Rename, Remove), its data stays until then.
 */
@Composable
private fun UnsupportedCard(device: DeviceItem, actions: DevicesActions, newer: Boolean = false) {
    SwCard(onClick = { actions.options(device) }, padding = 0.dp, modifier = Modifier.testTag(UNSUPPORTED_TAG)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            WatchPicture(device.watchKey, device.modelName, Modifier.alpha(0.6f), size = 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.device_not_supported), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            }
            IconButton(onClick = { actions.options(device) }) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.device_watch_options))
            }
        }
        Text(stringResource(R.string.watches_only), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = if (newer) 4.dp else 12.dp))
        // A newer build waits (its row on top of the page): it may be the one that supports this watch.
        if (newer) UpdateHint(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
    }
}

const val UNSUPPORTED_TAG = "unsupported-watch"
const val REFUSED_TAG = "pairing-refused"
const val ALREADY_TAG = "pairing-already"
const val REFUSED_LINK_TAG = "refused-other-app"

/**
 * One line, a "?" for the pairing help, and "Add a watch" (Android's chooser; no scan of our own). After a pairing of
 * another model ([refused]): the line that says which watches the app works with, above the button; after one of a watch
 * the app has ([already]): that it is here already.
 */
@Composable
private fun AddCard(knownModel: String, actions: DevicesActions, refused: String? = null, newer: Boolean = false, already: String? = null) {
    var help by remember { mutableStateOf(false) }
    // The way to the pairing steps is a full row above the button, not a small "?": a first watch is not found without them.
    io.github.excusemi.pulsesquared.ui.design.GroupCard(modifier = Modifier.testTag("add"), rows = listOf(
        {
            io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.device_pairing_how), subtitle = stringResource(R.string.device_pairing_how_sub),
                icon = Icons.AutoMirrored.Filled.HelpOutline, onClick = { help = true }, modifier = Modifier.testTag("pairing-how"))
        },
        {
            Column(Modifier.fillMaxWidth().padding(io.github.excusemi.pulsesquared.ui.design.Space.inner), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.device_pairing_then), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // A refusal is a marked note, with the way to the app that does support the watch.
                if (refused != null) {
                    io.github.excusemi.pulsesquared.ui.design.InfoNote("$refused: " + stringResource(R.string.watches_only), Modifier.testTag(REFUSED_TAG), signal = true)
                    val uri = androidx.compose.ui.platform.LocalUriHandler.current
                    io.github.excusemi.pulsesquared.ui.design.SwTextButton(stringResource(R.string.watches_open_other_app), {
                        val url = io.github.excusemi.pulsesquared.watch.WatchSupport.OTHER_MODELS_APP_URL
                        actions.openUrl?.invoke(url) ?: runCatching { uri.openUri(url) }
                    }, Modifier.testTag(REFUSED_LINK_TAG))
                }
                if (refused != null && newer) UpdateHint()
                if (already != null) io.github.excusemi.pulsesquared.ui.design.InfoNote(stringResource(R.string.device_already, already), Modifier.testTag(ALREADY_TAG), signal = true)
                SwButton(stringResource(R.string.device_add_watch), actions.add, kind = ButtonKind.FILLED)
            }
        },
    ))
    if (help) PairingHelpSheet(knownModel, actions.openUrl) { help = false }
}

/** "A newer version is ready, it may support this watch": under a watch the app refuses while a build waits. */
@Composable
private fun UpdateHint(modifier: Modifier = Modifier) {
    Text(stringResource(R.string.device_update_newer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.testTag(UNSUPPORTED_UPDATE_TAG))
}

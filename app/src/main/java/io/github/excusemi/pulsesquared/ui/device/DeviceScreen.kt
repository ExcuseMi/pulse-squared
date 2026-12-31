package io.github.excusemi.pulsesquared.ui.device

import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.CondContext
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.session.SyncDay
import io.github.excusemi.pulsesquared.time.TimeSourceSettings
import io.github.excusemi.pulsesquared.time.TimeSyncRecord
import io.github.excusemi.pulsesquared.time.TimeSyncStatus
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.ui.common.LocalWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.ActionTile
import io.github.excusemi.pulsesquared.ui.design.TileGrid
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.LoadLine
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.devices.LastSeenRow
import io.github.excusemi.pulsesquared.ui.devices.ManualLink
import io.github.excusemi.pulsesquared.ui.devices.OpenUrl
import io.github.excusemi.pulsesquared.ui.devices.WatchManual
import io.github.excusemi.pulsesquared.ui.devices.WatchPicture
import io.github.excusemi.pulsesquared.ui.devices.manualOpener
import io.github.excusemi.pulsesquared.ui.devices.rememberFamilyProfiles
import io.github.excusemi.pulsesquared.ui.time.HomeSnapshotStore
import io.github.excusemi.pulsesquared.ui.time.TimeAction
import io.github.excusemi.pulsesquared.ui.time.TimeViewModel
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.LastSeenAndroid
import io.github.excusemi.pulsesquared.watch.LastSeenPoint
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid
import io.github.excusemi.pulsesquared.watch.WatchModels
import androidx.compose.runtime.getValue

/** Where each Device row goes. */
class DeviceLinks(
    val watches: () -> Unit = {},
    /** The Alarms page: wake-up alarms, and the alarms stored on the watch. */
    val alarms: () -> Unit = {},
    /** Opens a settings catalog category ([SettingsCatalog]) by its id. */
    val category: (String) -> Unit = {},
    /** Workouts on the watch: which ones, their order, and each one's settings. */
    val workouts: () -> Unit = {},
    val phoneNotifications: () -> Unit = {},
    /** The full Recent screen ("All" of Latest). */
    val recent: () -> Unit = {},
    /** Opens a web page; null opens it in the browser. */
    val openUrl: OpenUrl? = null,
    /** The Time page: the phone's time, the last set, "Send time now" and the time source. */
    val time: () -> Unit = {},
    /** Alert patterns: how the watch alerts, for every app and routine. */
    val patterns: () -> Unit = {},
    /** The Battery page: the level over time and how long it lasts. */
    val battery: () -> Unit = {},
    /** The Watch temperature page. */
    val temperature: () -> Unit = {},
    /** On the watch: what fills each content slot. */
    val onTheWatch: () -> Unit = {},
    /** Watch sound and vibration (watches that show phone notifications). */
    val watchSound: () -> Unit = {},
    /** Send a test notification. */
    val testNotification: () -> Unit = {},
    /** Watch settings: light, heart rate, face, time and widgets in one page. */
    val watchSettings: () -> Unit = {},
    /** Places and waypoints: the waypoints saved with the watch button live there. */
    val waypoints: () -> Unit = {},
    /** The Timer page: the watch's countdown timer. */
    val timer: () -> Unit = {},
    /** A routine's page (Watch button). */
    val routine: (String) -> Unit = {},
)

/** What the watch card shows. */
data class DeviceUi(
    val name: String = "",
    val battery: Int? = null,
    val connected: Boolean = true,
    val refreshing: Boolean = false,
    /** Where and when the phone last had it, shown while it is not connected. */
    val lastSeen: LastSeenPoint? = null,
    /** Where the time sent to the watch comes from, and the last send. */
    val timeSource: TimeSourceSettings = TimeSourceSettings(),
    val lastTimeSync: TimeSyncRecord? = null,
    /** The model as the app shows it ([WatchModels]); [name] is the watch's own name. */
    val model: String = "",
    /** The watch's id: its picture and picked model. Blank in previews (the drawing). */
    val watchKey: String = "",
    /** The battery with its history: its colour step and how long it lasts. */
    val batteryNow: BatteryNow? = null,
    /** Today's automatic syncs ([io.github.excusemi.pulsesquared.session.Syncs]); no line before the first one. */
    val syncs: SyncDay? = null,
    /** The watch values (battery, name, home time) could not be read: the page says so, with "Try again". */
    val load: Load = Load.Ready,
    /** The sections of the catalog's Watch settings this model shows ([displaySections]), for the row's line. */
    val displaySections: List<String> = displaySections(setOf(Capabilities.CODED_SETTINGS)),
    /** What the shown watch's model has: the rows of health, workouts and faces only where it has them. */
    val caps: io.github.excusemi.pulsesquared.TabCaps = io.github.excusemi.pulsesquared.TabCaps(),
    /** The Automatic group ([AutomaticRows]): what the app sets on this watch by itself and why; empty hides it. */
    val automatic: List<AutoRow> = emptyList(),
    /** The person's places, for a rule's reason that names one. */
    val places: List<io.github.excusemi.pulsesquared.phoneevents.Place> = emptyList(),
    /** On the watch: the row's line; null hides the row (the family has no slot the app fills). */
    val onTheWatch: String? = null,
    /** The picked colour version of [model] (null: none picked), for the header's drawing. */
    val look: io.github.excusemi.pulsesquared.catalog.VariantColors? = null,
)

/**
 * The sections of the catalog's Watch settings the watch shows: one with a row this model has (on the page, capabilities and the
 * rules that hide), and Light always (Auto light after dark is the app's own).
 */
fun displaySections(capabilities: Set<String>): List<String> {
    val ctx = CondContext(capabilities = capabilities)
    return SettingsCatalog.WATCH.sections.filter { sec ->
        sec.id == "light" || sec.settings.any { it.onPage && Present.of(it, ctx).visible }
    }.map { it.id }
}

@Composable
fun DeviceScreen(links: DeviceLinks, connected: Boolean, actions: @Composable RowScope.() -> Unit) {
    val time: TimeViewModel = hiltViewModel()
    io.github.excusemi.pulsesquared.ui.design.WhileShown(time.reads)
    val s by time.state.collectAsState()
    val events by Events.events.collectAsState()
    val context = LocalContext.current
    // Several watches: the opened one picked in the chip's sheet while this tab shows. Everything below follows it.
    val opened by io.github.excusemi.pulsesquared.session.OpenedWatch.address.collectAsState()
    LaunchedEffect(opened) { time.watchOpened() }
    val seenVersion by io.github.excusemi.pulsesquared.watch.LastSeenAndroid.changed.collectAsState()
    val lastSeen = remember(connected, opened, seenVersion) {
        runCatching { LastSeenAndroid.store(context).last(CurrentWatch.keyOrLast(context)) }.getOrNull()
    }
    // The source as stored, or as just chosen on the Time page.
    val chosenSource by TimeSourceChoice.changed.collectAsState()
    val timeSource = chosenSource ?: remember { LocalDataStorage.getTimeSource(context) }
    val lastAll by TimeSyncStatus.last.collectAsState()
    val lastByWatch by TimeSyncStatus.byWatch.collectAsState()
    val lastSync = TimeSyncStatus.shown(lastByWatch, lastAll)
    LaunchedEffect(Unit) { TimeSyncStatus.load(context) }
    val key = remember(connected, opened) { runCatching { CurrentWatch.keyOrLast(context) }.getOrDefault("") }
    val picks by WatchModelAndroid.changes.collectAsState()
    // One lookup for the model line and the drawing's colour version, so the header never shows another version than the Model row.
    // No read and no snapshot yet (a link away, a restore): the name the watch is stored with, never the bare "Watch".
    val storedName = remember(key) {
        runCatching {
            io.github.excusemi.pulsesquared.session.ScreenWatch.name()
                .ifBlank { io.github.excusemi.pulsesquared.battery.WatchBattery.nameOf(context, key) }
                .ifBlank {
                    val address = io.github.excusemi.pulsesquared.session.ScreenWatch.address { LocalDataStorage.get(context, "LastDeviceAddress", "").orEmpty() }
                    LocalDataStorage.getDeviceName(context, address).orEmpty()
                }
        }.getOrDefault("")
    }
    val watchName = s.watchName.ifBlank { storedName }
    val resolved = remember(key, watchName, picks) { WatchModelAndroid.of(context, key, watchName) }
    val model = resolved.name
    val batteries by WatchBattery.byWatch.collectAsState()
    val lastBattery by WatchBattery.now.collectAsState()
    val batteryNow = WatchBattery.shown(batteries, lastBattery)
    val allSyncs by io.github.excusemi.pulsesquared.session.Syncs.today.collectAsState()
    val syncsByWatch by io.github.excusemi.pulsesquared.session.Syncs.byWatch.collectAsState()
    val syncs = io.github.excusemi.pulsesquared.session.Syncs.shown(syncsByWatch, allSyncs)
    LaunchedEffect(connected) { io.github.excusemi.pulsesquared.session.Syncs.refresh() }
    val features = LocalWatchFeatureManager.current
    val sections = remember(connected, opened, s.watchName) {
        displaySections(runCatching { watchCapabilities(features) }.getOrDefault(emptySet()))
    }
    val waypointVersion by io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.version.collectAsState()
    val waypointCount = remember(waypointVersion) { runCatching { io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.store(context).count() }.getOrDefault(0) }
    // Only for someone who uses them: some saved, or a routine saves them.
    val byRoutine = io.github.excusemi.pulsesquared.ui.settings.waypointsByRoutine()
    val waypoints = waypointCount.takeIf { io.github.excusemi.pulsesquared.waypoints.WaypointsSection.visible(it, byRoutine) }
    val temperatureKept by io.github.excusemi.pulsesquared.battery.WatchTemperature.kept.collectAsState()
    val temperature by androidx.compose.runtime.produceState(false, key, temperatureKept) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.excusemi.pulsesquared.battery.WatchTemperature.readings(context, key).isNotEmpty() }
    }
    // The watch's countdown timer (H5600 family): its start time as last read, for the Timer link row.
    val hasTimer = remember(s.watchName) { io.github.excusemi.pulsesquared.ui.alarms.smartAlarmShownFor(io.github.excusemi.pulsesquared.session.ScreenWatch.name()) }
    val timerStart by androidx.compose.runtime.produceState<Int?>(null, key, s.watchName, connected) {
        value = if (!hasTimer) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find("countdown_timer")?.let { t ->
                (io.github.excusemi.pulsesquared.catalog.CatalogStore.cached(context, listOf(t)).first[t.id] as? Number)?.toInt() } }.getOrNull()
        }
    }
    // What the app fills on this watch (On the watch's row line); no row when it fills nothing.
    val slotKinds by androidx.compose.runtime.produceState(emptyList<io.github.excusemi.pulsesquared.providers.core.SlotKind>(), key, s.watchName) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.rows(io.github.excusemi.pulsesquared.session.ScreenWatch.key(), io.github.excusemi.pulsesquared.session.ScreenWatch.name()).map { it.slot.kind }.distinct() }.getOrDefault(emptyList())
        }
    }
    val onTheWatchLine = slotKinds.takeIf { it.isNotEmpty() }?.let { io.github.excusemi.pulsesquared.ui.routines.slotsLine(it) }
    // What a press of the watch's button does: the routines that start with it, read again on the way back from one.
    val rowsVm: io.github.excusemi.pulsesquared.ui.routine.RoutineRowsViewModel = hiltViewModel()
    androidx.lifecycle.compose.LifecycleResumeEffect(key) { rowsVm.refresh(); onPauseOrDispose { } }
    val rows by rowsVm.ui.collectAsState()
    val hasButton = remember(connected, opened, s.watchName) { 
        // As search tells it: the H5600 family sends its presses over the link it keeps.
        io.github.excusemi.pulsesquared.session.WatchModelOverride.isAlwaysConnected(io.github.excusemi.pulsesquared.session.ScreenWatch.name().ifBlank { s.watchName })
    }
    val button by androidx.compose.runtime.produceState<WatchButtonUi?>(null, rows, hasButton) {
        val env = rows.first
        value = if (!hasButton || env == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            WatchButtonUi.of(rows.second, env.catalog, runCatching { context.appEntry().pluginHub().buttonPluginNames() }.getOrDefault(emptyList()))
        }
    }
    val phoneRows = remember(rows) { rows.first?.let { env -> PhoneRowsUi.of(rows.second, env.catalog, env.notificationAccess, env.callsHeard) } }
    fun startLinks(idea: String, trigger: String) = StartLinks(links.routine,
        idea = { rows.first?.catalog?.suggestions()?.firstOrNull { it.key == idea }?.let { rowsVm.take(it, links.routine) } },
        create = { rowsVm.create(trigger, links.routine) })
    val buttonLinks = startLinks(Builtin.FIND_PHONE, Builtin.BUTTON)
    DeviceContent(
        DeviceUi(watchName, s.batteryLevel.takeIf { it in 0..100 && !(s.fromStore && it == 0) }, connected, s.updating, lastSeen,
            timeSource, lastSync, model, key, batteryNow?.takeIf { it.watch == key }, syncs,
            HomeSnapshotStore.load(s, connected), sections,
            // The opened watch's own model (by its stored name), never the connected watch's.
            remember(s.watchName) { io.github.excusemi.pulsesquared.TabCaps.of(io.github.excusemi.pulsesquared.session.ScreenWatch.name().ifBlank { s.watchName }) },
            onTheWatch = onTheWatchLine, look = resolved.variant?.colors),
        links,
        onRefresh = { time.onAction(TimeAction.RefreshState) },
        actions = actions,
        waypoints = waypoints,
        temperature = temperature,
        timer = if (hasTimer) TimerLink(timerStart) else null,
        insights = { io.github.excusemi.pulsesquared.ui.settings.InsightsSettingsCard() },
        button = button, buttonLinks = buttonLinks,
        watchReset = { io.github.excusemi.pulsesquared.ui.watchreset.WatchResetHost() },
        phone = phoneRows, appsLinks = startLinks(Builtin.PHONE_IDEA, Builtin.NOTIFICATION), callsLinks = startLinks(Builtin.CALLS_IDEA, Builtin.CALL),
    )
}

private typealias Builtin = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines

@Composable
fun DeviceContent(
    ui: DeviceUi,
    links: DeviceLinks,
    onRefresh: () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    latest: List<Event> = emptyList(),
    /** How many waypoints are saved, for their row; null hides it (nobody uses them). */
    waypoints: Int? = null,
    /** The watch gave its own temperature: the row to its page; a watch without that value has none. */
    temperature: Boolean = false,
    /** The watch's countdown timer, for its link row; null hides it (a watch without one). */
    timer: TimerLink? = null,
    /** Morning readiness and the week's insights: messages to the watch, under Messages to the watch. */
    insights: (@Composable () -> Unit)? = null,
    /** What the watch's button does, at the top; null hides the row (not read yet, or a watch without the button). */
    button: WatchButtonUi? = null,
    buttonLinks: StartLinks = StartLinks(),
    /** What of the phone's notifications and calls reaches the watch, first under Messages to the watch; null: not read yet. */
    phone: PhoneRowsUi? = null,
    appsLinks: StartLinks = StartLinks(),
    callsLinks: StartLinks = StartLinks(),
    /** The question after a reset of the watch ([io.github.excusemi.pulsesquared.ui.watchreset.WatchResetCard]), under the watch; null: none. */
    watchReset: (@Composable () -> Unit)? = null,
) {
    // "Watch": this tab is about the watch, App settings about the app.
    SwScreen(stringResource(R.string.device_title), refreshing = ui.refreshing, onRefresh = onRefresh, actions = actions) {
        // The read of the watch values timed out or failed: said here, never passed over (the values below are stored ones).
        LoadLine(ui.load, onRetry = onRefresh)
        // The watch, its status and battery, and the paired watches in one card.
        GroupCard(rows = listOfNotNull({ CardBlock {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // A narrow phone with large text: a smaller drawing leaves the model and the connection their one line each.
                val config = androidx.compose.ui.platform.LocalConfiguration.current
                val narrow = config.screenWidthDp / config.fontScale < 340f
                WatchPicture(ui.watchKey, ui.name, size = if (narrow) 48.dp else 72.dp, picked = ui.look)
                Spacer(Modifier.width(if (narrow) 12.dp else 16.dp))
                WatchHeaderText(ui, links.battery, Modifier.weight(1f))
            }
            LinkBatteryNote(ui.connected, ui.batteryNow)
            if (!ui.connected) ui.lastSeen?.let { LastSeenRow(it) }
        } }, {
            SwListRow(stringResource(R.string.device_switch_watch), icon = Icons.Filled.SwapHoriz, opens = true, onClick = links.watches, modifier = Modifier.testTag(SWITCH_WATCH_TAG).searchTarget("device/switch"))
        }, if (!temperature) null else {
            {
                SwListRow(stringResource(R.string.battery_temperature_title), icon = Icons.Filled.Thermostat, opens = true, onClick = links.temperature,
                    modifier = Modifier.testTag(TEMPERATURE_ROW_TAG))
            }
        }))
        watchReset?.invoke()
        button?.let { WatchButtonRow(it, buttonLinks) }
        // Alarms first, then the watch's own settings in one page and what the app fills on it; then what reaches the
        // watch. Routines are under Routines; workouts on the watch under Workouts.
        // Tiles, two beside each other: these pages are peers ([TileGrid]).
        TileGrid(listOfNotNull(
            ActionTile(stringResource(R.string.alarms_title), Icons.Filled.Alarm, links.alarms, subtitle = stringResource(R.string.wakealarm_device_sub),
                modifier = Modifier.testTag(ALARMS_ROW_TAG).searchTarget("device/alarms")),
            // The watch's countdown timer: its own page, the start time in the line.
            timer?.let { tl ->
                ActionTile(stringResource(R.string.alarms_timer_section), Icons.Filled.Timer, links.timer,
                    subtitle = tl.start?.let { stringResource(R.string.device_timer_sub, io.github.excusemi.pulsesquared.ui.alarms.timerMinSec(it)) }
                        ?: stringResource(R.string.timer_start_on_watch),
                    modifier = Modifier.testTag(TIMER_ROW_TAG))
            },
            ActionTile(stringResource(R.string.rt_watch_settings), Icons.Filled.Tune, links.watchSettings, subtitle = watchSettingsLine(ui.caps.health),
                modifier = Modifier.testTag(WATCH_SETTINGS_ROW_TAG).searchTarget("device/settings")),
            // What it fills is listed on its page; the tile keeps to one short line.
            ui.onTheWatch?.let {
                ActionTile(stringResource(R.string.content_title), Icons.Filled.Dashboard, links.onTheWatch, subtitle = stringResource(R.string.content_tile_sub),
                    modifier = Modifier.testTag(ON_THE_WATCH_ROW_TAG).searchTarget("device/on_the_watch"))
            },
            waypoints?.let { n ->
                ActionTile(stringResource(R.string.wp_title), Icons.Filled.Place, links.waypoints,
                    subtitle = if (n == 0) stringResource(R.string.wp_row_empty) else pluralStringResource(R.plurals.wp_row_count, n, n),
                    modifier = Modifier.testTag(WAYPOINTS_ROW_TAG).searchTarget("device/waypoints"))
            },
        ))
        // What reaches the watch: notifications, how it alerts, its sound, a test, and the morning messages.
        SectionLabel(stringResource(R.string.rt_group_reaches), Modifier.padding(top = 4.dp))
        phone?.let { PhoneRowsCard(it, appsLinks, callsLinks) }
        TileGrid(listOfNotNull(
            ActionTile(stringResource(R.string.bz_title), Icons.Filled.Vibration, links.patterns, subtitle = stringResource(R.string.bz_sub),
                modifier = Modifier.testTag(WATCH_PATTERNS_ROW_TAG).searchTarget("device/buzz_patterns")),
            if (ui.caps.notifications) ActionTile(stringResource(R.string.notify_tile_title), Icons.AutoMirrored.Filled.VolumeUp, links.watchSound,
                subtitle = stringResource(R.string.notify_page_sub), modifier = Modifier.testTag(WATCH_SOUND_ROW_TAG).searchTarget("device/watch_sound")) else null,
            ActionTile(stringResource(R.string.testnotif_page), Icons.AutoMirrored.Filled.Send, links.testNotification, subtitle = stringResource(R.string.testnotif_page_sub),
                modifier = Modifier.testTag(TEST_NOTIFICATION_ROW_TAG).searchTarget("device/test_notification")),
        ))
        insights?.invoke()
        // About this watch: always shown, never folded.
        SectionLabel(stringResource(R.string.device_about_watch), Modifier.testTag(ABOUT_WATCH_TAG).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.DEVICE_ABOUT))
        if (ui.watchKey.isNotBlank()) WatchIdentityRows(ui.watchKey, ui.name)
        if (ui.watchKey.isNotBlank()) WatchFirmwareRow(ui.watchKey)
        AboutWatch(ui.name, links.openUrl)
    }
}

/** "Light, heart rate, face, time": what Watch settings holds for this watch. */
@Composable
internal fun watchSettingsLine(face: Boolean): String = stringResource(if (face) R.string.rt_watch_settings_sub_face else R.string.rt_watch_settings_sub)

/** The test tags of the Device tab's action rows and of the Time page's "Send time now". */
const val TEMPERATURE_ROW_TAG = "device-temperature"
const val SWITCH_WATCH_TAG = "device-switch-watch"
const val WATCH_PATTERNS_ROW_TAG = "device-patterns"
const val ON_THE_WATCH_ROW_TAG = "device-on-the-watch"
const val WATCH_SOUND_ROW_TAG = "device-watch-sound"
const val TEST_NOTIFICATION_ROW_TAG = "device-test-notification"
const val SEND_TIME_TAG = "device-send-time"
const val TIME_ROW_TAG = "device-time"
const val SYNCS_TAG = "device-syncs"
const val WATCH_HEADER_NAME_TAG = "watch-header-name"

const val BATTERY_TAG = "device-battery"
const val ALARMS_ROW_TAG = "device-alarms"
const val TIMER_ROW_TAG = "device-timer"

/** The Watch tab's Timer row: the start time as last read, null when never read. */
data class TimerLink(val start: Int?)
const val BUTTON_ROW_TAG = "device-watch-button"
const val ON_THE_WATCH_TAG = "device-on-the-watch"
const val WATCH_SETTINGS_ROW_TAG = "device-watch-settings"
const val WAYPOINTS_ROW_TAG = "device-waypoints"
const val ABOUT_WATCH_TAG = "device-about-watch"

/** The padded part of a card that also holds rows ([GroupCard]): the card's inner space, the row gap. */
@Composable
internal fun CardBlock(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(Space.inner), verticalArrangement = Arrangement.spacedBy(Space.row), content = content)
}

/** The watch's manual: one row for a known family, else the hint and the module field. */
@Composable
private fun AboutWatch(name: String, openUrl: OpenUrl?) {
    val module = WatchManual.moduleFor(name, rememberFamilyProfiles())
    if (module == null) {
        SwCard {
            Text(stringResource(R.string.device_module_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ManualLink(null, open = openUrl)
        }
        return
    }
    val openManual = manualOpener(openUrl)
    GroupCard(rows = listOf {
        SwListRow(stringResource(R.string.device_manual_module, module), subtitle = stringResource(R.string.device_opens_in_browser), icon = Icons.AutoMirrored.Filled.MenuBook,
            onClick = { openManual(module) })
    })
}

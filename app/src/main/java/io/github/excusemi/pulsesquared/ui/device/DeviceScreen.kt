package io.github.excusemi.pulsesquared.ui.device

import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BeachAccess
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryLevel
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryTexts
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.CondContext
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.services.ConnectionProblems
import io.github.excusemi.pulsesquared.session.LinkDrops
import io.github.excusemi.pulsesquared.session.SyncDay
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.time.ReferenceClock
import io.github.excusemi.pulsesquared.time.TimeSource
import io.github.excusemi.pulsesquared.time.TimeSourceSettings
import io.github.excusemi.pulsesquared.time.TimeSyncRecord
import io.github.excusemi.pulsesquared.time.TimeSyncStatus
import io.github.excusemi.pulsesquared.time.WatchTime
import io.github.excusemi.pulsesquared.ui.battery.batteryColor
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings
import io.github.excusemi.pulsesquared.ui.catalog.categoryColor
import io.github.excusemi.pulsesquared.ui.catalog.vector
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.ui.common.LocalWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.LoadLine
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.ui.devices.LastSeenRow
import io.github.excusemi.pulsesquared.ui.devices.ManualLink
import io.github.excusemi.pulsesquared.ui.devices.OpenUrl
import io.github.excusemi.pulsesquared.ui.devices.WatchManual
import io.github.excusemi.pulsesquared.ui.devices.WatchPicture
import io.github.excusemi.pulsesquared.ui.devices.manualOpener
import io.github.excusemi.pulsesquared.ui.devices.rememberFamilyProfiles
import io.github.excusemi.pulsesquared.ui.recent.RecentText
import io.github.excusemi.pulsesquared.ui.settings.holidayLine
import io.github.excusemi.pulsesquared.ui.time.HomeSnapshotStore
import io.github.excusemi.pulsesquared.ui.time.TimeAction
import io.github.excusemi.pulsesquared.ui.time.TimeViewModel
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.LastSeenAndroid
import io.github.excusemi.pulsesquared.watch.LastSeenPoint
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid
import io.github.excusemi.pulsesquared.watch.WatchModels
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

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
    /** "Weekends and holidays", from the holiday line. */
    val freeDays: () -> Unit = {},
    /** The full Recent screen ("All" of Latest). */
    val recent: () -> Unit = {},
    /** Opens a web page; null opens it in the browser. */
    val openUrl: OpenUrl? = null,
    /** The Time page: the phone's time, the last set, "Send time now" and the time source. */
    val time: () -> Unit = {},
    /** The Watch button page, the one editor of what a press does. */
    val watchButton: () -> Unit = {},
    /** Notifications: what may send to the watch (phone apps, calendars, the rest). */
    val sources: () -> Unit = {},
    /** Alert patterns: how the watch alerts, for every app and routine. */
    val patterns: () -> Unit = {},
    /** Automations: the triggers and their actions. */
    val bindings: () -> Unit = {},
    /** The Battery page: the level over time and how long it lasts. */
    val battery: () -> Unit = {},
    /** On the watch: what fills each content slot. */
    val onTheWatch: () -> Unit = {},
    /** Watch sound and vibration (watches that show phone notifications). */
    val watchSound: () -> Unit = {},
    /** Send a test notification. */
    val testNotification: () -> Unit = {},
    /** Watch settings: light, face, time, button and sound in one page. */
    val watchSettings: () -> Unit = {},
    /** Places and waypoints: the waypoints saved with the watch button live there. */
    val waypoints: () -> Unit = {},
    /** The Timer page: the watch's countdown timer. */
    val timer: () -> Unit = {},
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
    /** Holiday mode while it is on: the Device tab says so in one line. */
    val holiday: io.github.excusemi.pulsesquared.notifications.Holiday? = null,
    /** Today's automatic syncs ([io.github.excusemi.pulsesquared.session.Syncs]); no line before the first one. */
    val syncs: SyncDay? = null,
    /** The watch values (battery, name, home time) could not be read: the page says so, with "Try again". */
    val load: Load = Load.Ready,
    /** The sections of Light and time this model shows ([displaySections]), for the row's line. */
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
    /** The kinds of notification that are on for this watch (phone apps counted as one), for the Notifications row. */
    val notificationsOn: Int = 0,
)

/**
 * The sections of Light and time the watch shows: one with a row this model has (on the page, capabilities and the
 * rules that hide), and Light always (Auto light after dark is the app's own).
 */
fun displaySections(capabilities: Set<String>): List<String> {
    val ctx = CondContext(capabilities = capabilities)
    return SettingsCatalog.WATCH.sections.filter { sec ->
        sec.id == "light" || sec.settings.any { it.onPage && Present.of(it, ctx).visible }
    }.map { it.id }
}

/** "Light, units and time": the line of Light and time, from the sections shown. */
@Composable
internal fun displayLine(sections: List<String>): String {
    val words = sections.mapNotNull {
        when (it) {
            "light" -> R.string.device_part_light
            "units" -> R.string.device_part_units
            "time" -> R.string.device_part_time
            "power" -> R.string.device_part_power
            else -> null
        }
    }.map { stringResource(it) }
    val locale = LocalConfiguration.current.locales[0]
    val line = when (words.size) {
        0 -> stringResource(R.string.device_part_light)
        1 -> words[0]
        else -> stringResource(R.string.device_parts_and, words.dropLast(1).joinToString(", "), words.last())
    }
    return line.replaceFirstChar { it.titlecase(locale) }
}

@Composable
fun DeviceScreen(links: DeviceLinks, connected: Boolean, actions: @Composable RowScope.() -> Unit) {
    val time: TimeViewModel = hiltViewModel()
    val s by time.state.collectAsState()
    val events by Events.events.collectAsState()
    val drops by LinkDrops.banner.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { ConnectionProblems.refreshBanner(context) }
    val lastSeen = remember(connected) {
        runCatching { LastSeenAndroid.store(context).last(CurrentWatch.keyOrLast(context)) }.getOrNull()
    }
    // The source as stored, or as just chosen on the Time page.
    val chosenSource by TimeSourceChoice.changed.collectAsState()
    val timeSource = chosenSource ?: remember { LocalDataStorage.getTimeSource(context) }
    val lastAll by TimeSyncStatus.last.collectAsState()
    val lastByWatch by TimeSyncStatus.byWatch.collectAsState()
    val lastSync = TimeSyncStatus.shown(lastByWatch, lastAll)
    LaunchedEffect(Unit) { TimeSyncStatus.load(context) }
    val key = remember(connected) { runCatching { CurrentWatch.keyOrLast(context) }.getOrDefault("") }
    val picks by WatchModelAndroid.changes.collectAsState()
    // One lookup for the model line and the drawing's colour version, so the header never shows another version than the Model row.
    val resolved = remember(key, s.watchName, picks) { WatchModelAndroid.of(context, key, s.watchName) }
    val model = resolved.name
    val batteries by WatchBattery.byWatch.collectAsState()
    val lastBattery by WatchBattery.now.collectAsState()
    val batteryNow = WatchBattery.shown(batteries, lastBattery)
    val allSyncs by io.github.excusemi.pulsesquared.session.Syncs.today.collectAsState()
    val syncsByWatch by io.github.excusemi.pulsesquared.session.Syncs.byWatch.collectAsState()
    val syncs = io.github.excusemi.pulsesquared.session.Syncs.shown(syncsByWatch, allSyncs)
    LaunchedEffect(connected) { io.github.excusemi.pulsesquared.session.Syncs.refresh() }
    val holiday = remember(connected) { runCatching { AppStores.holiday(context).active(LocalDate.now()) }.getOrNull() }
    val features = LocalWatchFeatureManager.current
    val sections = remember(connected, s.watchName) {
        displaySections(runCatching { watchCapabilities(features) }.getOrDefault(emptySet()))
    }
    val button = watchButtonUi(s.watchName)
    val waypointVersion by io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.version.collectAsState()
    val waypointCount = remember(waypointVersion) { runCatching { io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.store(context).count() }.getOrDefault(0) }
    // Only for someone who uses them: some saved, or the button saves them.
    val waypoints = waypointCount.takeIf {
        io.github.excusemi.pulsesquared.waypoints.WaypointsSection.visible(it, button?.steps?.contains(io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Waypoint) == true)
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
    // The kinds of notification that are on for this watch.
    val notificationsOn by androidx.compose.runtime.produceState(0, key, s.watchName) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { io.github.excusemi.pulsesquared.ui.routines.RoutinesCounts.load(context, io.github.excusemi.pulsesquared.session.ScreenWatch.key(), io.github.excusemi.pulsesquared.session.ScreenWatch.name(), false).notificationsOn }.getOrDefault(0)
        }
    }
    DeviceContent(
        DeviceUi(s.watchName, s.batteryLevel.takeIf { it in 0..100 && !(s.fromStore && it == 0) }, connected, s.updating, lastSeen,
            timeSource, lastSync, model, key, batteryNow?.takeIf { it.watch == key }, holiday, syncs,
            HomeSnapshotStore.load(s, connected), sections,
            // The opened watch's own model (by its stored name), never the connected watch's.
            remember(s.watchName) { io.github.excusemi.pulsesquared.TabCaps.of(io.github.excusemi.pulsesquared.session.ScreenWatch.name().ifBlank { s.watchName }) },
            onTheWatch = onTheWatchLine, look = resolved.variant?.colors, notificationsOn = notificationsOn),
        links,
        onRefresh = { time.onAction(TimeAction.RefreshState) },
        actions = actions,
        drops = drops,
        onKeepConnected = { ConnectionProblems.keepConnected(context) },
        onNotNow = { ConnectionProblems.notNow(context) },
        button = button,
        waypoints = waypoints,
        timer = if (hasTimer) TimerLink(timerStart) else null,
        insights = { io.github.excusemi.pulsesquared.ui.settings.InsightsSettingsCard() },
    )
}

@Composable
fun DeviceContent(
    ui: DeviceUi,
    links: DeviceLinks,
    onRefresh: () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    latest: List<Event> = emptyList(),
    /** The link drops while the connection problem lasts ([LinkDrops]); null for none. */
    drops: Int? = null,
    onKeepConnected: () -> Unit = {},
    onNotNow: () -> Unit = {},
    /** What the watch button does, for its row; null for a family without the phone-finder button. */
    button: WatchButtonUi? = null,
    /** How many waypoints are saved, for their row; null hides it (nobody uses them). */
    waypoints: Int? = null,
    /** The watch's countdown timer, for its link row; null hides it (a watch without one). */
    timer: TimerLink? = null,
    /** Morning readiness and the week's insights: messages to the watch, under Messages to the watch. */
    insights: (@Composable () -> Unit)? = null,
) {
    // "Watch": this tab is about the watch, App settings about the app.
    SwScreen(stringResource(R.string.device_title), refreshing = ui.refreshing, onRefresh = onRefresh, actions = actions) {
        drops?.let { ConnectionBanner(it, onKeepConnected, onNotNow) }
        // The read of the watch values timed out or failed: said here, never passed over (the values below are stored ones).
        LoadLine(ui.load, onRetry = onRefresh)
        ui.holiday?.let { h ->
            GroupCard(rows = listOf { SwListRow(holidayLine(h), icon = Icons.Filled.BeachAccess, onClick = links.freeDays, modifier = Modifier.testTag("holiday-line")) })
        }
        // The watch, its status and battery, and the paired watches in one card.
        GroupCard(rows = listOf({ CardBlock {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // A narrow phone with large text: a smaller drawing leaves the model and the connection their one line each.
                val config = androidx.compose.ui.platform.LocalConfiguration.current
                val narrow = config.screenWidthDp / config.fontScale < 340f
                WatchPicture(ui.watchKey, ui.name, size = if (narrow) 48.dp else 64.dp, picked = ui.look)
                Spacer(Modifier.width(if (narrow) 12.dp else 16.dp))
                WatchHeaderText(ui, Modifier.weight(1f))
                // The battery opens its page: the level over time.
                Column(
                    Modifier.clip(MaterialTheme.shapes.small)
                        .clickable(onClickLabel = stringResource(R.string.battery_open_page), onClick = links.battery)
                        .padding(horizontal = 8.dp, vertical = 4.dp).testTag(BATTERY_TAG),
                    horizontalAlignment = Alignment.End,
                ) {
                    val percent = ui.batteryNow?.percent ?: ui.battery
                    val level = percent?.let { BatteryLevel.of(it, ui.batteryNow?.family?.low) }
                    // No level yet: "…" while it is being read, "--" only when there is none.
                    Text(ui.batteryNow?.let { BatteryTexts.percent(LocalContext.current.resources, it) } ?: percent?.let { "$it%" } ?: if (ui.refreshing && ui.connected) "…" else "--", style = SwType.medium,
                        color = level?.let { batteryColor(it) } ?: MaterialTheme.colorScheme.onSurface)
                    val left = ui.batteryNow?.let { BatteryTexts.life(LocalContext.current.resources, it.life) }
                    Text(left ?: stringResource(R.string.device_battery_line), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!ui.connected) ui.lastSeen?.let { LastSeenRow(it) }
        } }, {
            SwListRow(stringResource(R.string.device_switch_watch), icon = Icons.Filled.SwapHoriz, onClick = links.watches, modifier = Modifier.testTag(SWITCH_WATCH_TAG).searchTarget("device/switch"))
        }))
        // Alarms first, then the watch's own settings in one page and what the app fills on it; then what reaches the
        // watch. Routines are under Routines; workouts on the watch under Workouts.
        GroupCard(rows = listOfNotNull<@Composable () -> Unit>(
            {
                SwListRow(stringResource(R.string.alarms_title), subtitle = stringResource(R.string.wakealarm_device_sub), icon = Icons.Filled.Alarm,
                    onClick = links.alarms, modifier = Modifier.testTag(ALARMS_ROW_TAG).searchTarget("device/alarms"))
            },
            // The watch's countdown timer: its own page, the start time in the line.
            timer?.let { tl ->
                @Composable {
                    SwListRow(stringResource(R.string.alarms_timer_section),
                        subtitle = tl.start?.let { stringResource(R.string.device_timer_sub, io.github.excusemi.pulsesquared.ui.alarms.timerMinSec(it)) }
                            ?: stringResource(R.string.timer_start_on_watch),
                        icon = Icons.Filled.Timer, onClick = links.timer,
                        modifier = Modifier.testTag(TIMER_ROW_TAG))
                }
            },
            {
                SwListRow(stringResource(R.string.rt_watch_settings), subtitle = watchSettingsLine(ui.caps.health, button != null), icon = Icons.Filled.Tune,
                    onClick = links.watchSettings, modifier = Modifier.testTag(WATCH_SETTINGS_ROW_TAG).searchTarget("device/settings"))
            },
            ui.onTheWatch?.let { line ->
                @Composable {
                    SwListRow(stringResource(R.string.content_title), subtitle = line, icon = Icons.Filled.Widgets,
                        onClick = links.onTheWatch, modifier = Modifier.testTag(ON_THE_WATCH_ROW_TAG).searchTarget("device/on_the_watch"))
                }
            },
        ) + listOfNotNull<@Composable () -> Unit>(waypoints?.let { n ->
            @Composable {
                SwListRow(stringResource(R.string.wp_title), subtitle = if (n == 0) stringResource(R.string.wp_row_empty) else pluralStringResource(R.plurals.wp_row_count, n, n),
                    icon = Icons.Filled.Place, onClick = links.waypoints, modifier = Modifier.testTag(WAYPOINTS_ROW_TAG).searchTarget("device/waypoints"))
            }
        }))
        // What reaches the watch: notifications, how it alerts, its sound, a test, and the morning messages.
        SectionLabel(stringResource(R.string.rt_group_reaches))
        GroupCard(rows = listOfNotNull(
            {
                SwListRow(stringResource(R.string.rt_notifications), subtitle = io.github.excusemi.pulsesquared.ui.routines.onLine(ui.notificationsOn), icon = Icons.Filled.Notifications,
                    onClick = links.sources, modifier = Modifier.testTag(WATCH_NOTIFICATIONS_ROW_TAG).searchTarget("device/notifications"))
            },
            {
                SwListRow(stringResource(R.string.bz_title), subtitle = stringResource(R.string.bz_sub), icon = Icons.Filled.Vibration,
                    onClick = links.patterns, modifier = Modifier.testTag(WATCH_PATTERNS_ROW_TAG).searchTarget("device/buzz_patterns"))
            },
            if (ui.caps.notifications) ({
                SwListRow(stringResource(R.string.notify_page_title), subtitle = stringResource(R.string.notify_page_sub), subtitleLines = 3, icon = Icons.AutoMirrored.Filled.VolumeUp,
                    onClick = links.watchSound, modifier = Modifier.testTag(WATCH_SOUND_ROW_TAG).searchTarget("device/watch_sound"))
            }) else null,
            {
                SwListRow(stringResource(R.string.testnotif_page), subtitle = stringResource(R.string.testnotif_page_sub), subtitleLines = 3, icon = Icons.AutoMirrored.Filled.Send,
                    onClick = links.testNotification, modifier = Modifier.testTag(TEST_NOTIFICATION_ROW_TAG).searchTarget("device/test_notification"))
            },
        ))
        insights?.invoke()
        // About this watch: always shown, never folded.
        SectionLabel(stringResource(R.string.device_about_watch), Modifier.testTag(ABOUT_WATCH_TAG).searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.DEVICE_ABOUT))
        if (ui.watchKey.isNotBlank()) WatchIdentityRows(ui.watchKey, ui.name)
        if (ui.watchKey.isNotBlank()) WatchFirmwareRow(ui.watchKey)
        AboutWatch(ui.name, links.openUrl)
    }
}

/** "Light, face, time, button": what Watch settings holds for this watch. */
@Composable
internal fun watchSettingsLine(face: Boolean, button: Boolean): String = stringResource(when {
    face && button -> R.string.rt_watch_settings_sub_all
    face -> R.string.rt_watch_settings_sub_face
    button -> R.string.rt_watch_settings_sub_button
    else -> R.string.rt_watch_settings_sub
})

/** The test tags of the Device tab's action rows and of the Time page's "Send time now". */
const val SWITCH_WATCH_TAG = "device-switch-watch"
/** Notifications and Alert patterns (on the Routines tab before, "routines-notifications" and "routines-patterns"). */
const val WATCH_NOTIFICATIONS_ROW_TAG = "device-notifications"
const val WATCH_PATTERNS_ROW_TAG = "device-patterns"
const val ON_THE_WATCH_ROW_TAG = "device-on-the-watch"
const val WATCH_SOUND_ROW_TAG = "device-watch-sound"
const val TEST_NOTIFICATION_ROW_TAG = "device-test-notification"
const val SEND_TIME_TAG = "device-send-time"
const val TIME_ROW_TAG = "device-time"
const val BINDINGS_ROW_TAG = "device-bindings"
const val SYNCS_TAG = "device-syncs"
const val WATCH_HEADER_NAME_TAG = "watch-header-name"

/**
 * The words beside the watch in the Watch tab's header, at most three lines on a narrow phone with large text: the
 * model on one line ("GBX-H5600KI-5", else the family "GBX-H5600": a model number never breaks), then the connection
 * with "Syncs today: 65 of 81" beside it when it fits, else a shorter count beside it or on its own line.
 */
@Composable
private fun WatchHeaderText(ui: DeviceUi, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val max = constraints.maxWidth
        fun width(text: String, style: androidx.compose.ui.text.TextStyle) = measurer.measure(text, style, softWrap = false, maxLines = 1).size.width
        val titleStyle = MaterialTheme.typography.titleMedium
        val family = WatchModels.familyName(ui.name)
        val full = ui.model.ifBlank { family }.ifBlank { stringResource(R.string.device_watch) }
        val name = if (width(full, titleStyle) <= max || family.isBlank()) full else family
        val status = linkStatusNow(ui.connected)
        val syncStyle = MaterialTheme.typography.labelSmall
        val day = ui.syncs?.takeIf { it.total > 0 }
        val syncs = day?.let { d ->
            listOf(
                stringResource(R.string.device_syncs_today, d.ok, d.total),
                androidx.compose.ui.res.pluralStringResource(R.plurals.device_syncs_today_short, d.total, d.ok, d.total),
                androidx.compose.ui.res.pluralStringResource(R.plurals.device_syncs_shortest, d.total, d.ok, d.total),
            )
        }.orEmpty()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val dot = with(density) { (LINK_DOT + LINK_DOT_GAP).roundToPx() }
        val statusWidth = dot + width(status, MaterialTheme.typography.labelMedium)
        val beside = syncs.firstOrNull { statusWidth + width(SYNC_SEPARATOR + it, syncStyle) <= max }
        val below = if (beside == null) syncs.firstOrNull { width(it, syncStyle) <= max } ?: syncs.lastOrNull() else null
        Column {
            Text(name, style = titleStyle, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag(WATCH_HEADER_NAME_TAG))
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
const val BATTERY_TAG = "device-battery"
const val ALARMS_ROW_TAG = "device-alarms"
const val TIMER_ROW_TAG = "device-timer"

/** The Watch tab's Timer row: the start time as last read, null when never read. */
data class TimerLink(val start: Int?)
const val BUTTON_ROW_TAG = "device-watch-button"
const val SOURCES_TAG = "device-sources"
const val ON_THE_WATCH_TAG = "device-on-the-watch"
const val WATCH_SETTINGS_ROW_TAG = "device-watch-settings"
const val WAYPOINTS_ROW_TAG = "device-waypoints"
const val ABOUT_WATCH_TAG = "device-about-watch"

/** "From the phone, last set 1:40 PM", or "From the phone, not set yet": the Time row's line on the Device tab. */
@Composable
internal fun timeLine(source: TimeSourceSettings, last: TimeSyncRecord?): String =
    stringResource(if (last == null) R.string.device_time_line_never else R.string.device_time_line,
        stringResource(if (source.source == TimeSource.NTP) R.string.device_time_from_internet else R.string.device_time_from_phone),
        lastSetWhen(last))

/** The Time page: the clock the watch should read, when it was last set, "Send time now", and where the time comes from. */
@Composable
fun TimeScreen(onBack: () -> Unit) {
    val time: TimeViewModel = hiltViewModel()
    val s by time.state.collectAsState()
    val context = LocalContext.current
    var timeSource by remember { mutableStateOf(LocalDataStorage.getTimeSource(context)) }
    val lastAll by TimeSyncStatus.last.collectAsState()
    val lastByWatch by TimeSyncStatus.byWatch.collectAsState()
    val lastSync = TimeSyncStatus.shown(lastByWatch, lastAll)
    val scope = rememberCoroutineScope()
    // What a sync adds to the time: a solar time.
    val extraMs = s.timeOffset
    // The reference clock: asked again when the page opens with an internet time older than a minute, read every second.
    val reference by androidx.compose.runtime.produceState(ReferenceClock(extraMs), timeSource, extraMs) {
        val watchTime = WatchTime.source ?: return@produceState
        value = watchTime.reference(extraMs)
        launch { watchTime.refresh(WatchTime.SCREEN_AGE_MS) }
        while (true) {
            delay(1_000)
            value = watchTime.reference(extraMs)
        }
    }
    TimeContent(timeSource, lastSync, s.isSendingTime, onBack, onSendTime = { time.onAction(TimeAction.SendTimeToWatch) }, onTimeSource = { chosen ->
        timeSource = chosen
        TimeSourceChoice.changed.value = chosen
        scope.launch { LocalDataStorage.setTimeSource(context, chosen) }
    }, reference = reference)
}

/** The time source chosen on the Time page in this run of the app, so the Device tab's row follows it at once. */
internal object TimeSourceChoice {
    val changed = MutableStateFlow<TimeSourceSettings?>(null)
}

@Composable
fun TimeContent(
    source: TimeSourceSettings,
    last: TimeSyncRecord?,
    sending: Boolean = false,
    onBack: () -> Unit = {},
    onSendTime: () -> Unit = {},
    onTimeSource: (TimeSourceSettings) -> Unit = {},
    /** The clock to hold the watch next to. */
    reference: ReferenceClock = ReferenceClock(),
    /** The phone's clock (a fixed one in a picture). */
    nowMs: () -> Long = System::currentTimeMillis,
) {
    val internet = source.source == TimeSource.NTP
    SwScreen(stringResource(R.string.device_time), onBack = onBack) {
        GroupCard(rows = listOf({ CardBlock { ReferenceClockBlock(reference, nowMs) } }, { CardBlock {
            Text(stringResource(if (internet) R.string.device_time_note_internet else R.string.device_time_note), style = MaterialTheme.typography.bodyMedium)
        } }, {
            SwListRow(stringResource(R.string.device_send_time), subtitle = if (sending) stringResource(R.string.device_sending) else null,
                icon = Icons.Filled.Schedule, onClick = onSendTime.takeIf { !sending }, modifier = Modifier.testTag(SEND_TIME_TAG))
        }))
        AccuracyGroup(last)
        // Where the time comes from, shown plainly: internet time or the phone, a server of one's own, and the
        // milliseconds (the round trip of internet time, how far the phone's clock is off, the last set).
        GroupCard(title = stringResource(R.string.time_source_section), rows = listOf { CardBlock {
            TimeSourceRows(source, onTimeSource)
            listOfNotNull(referenceDetail(reference), lastSentDetail(last)).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } })
    }
}

/** The padded part of a card that also holds rows ([GroupCard]): the card's inner space, the row gap. */
@Composable
internal fun CardBlock(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(Space.inner), verticalArrangement = Arrangement.spacedBy(Space.row), content = content)
}

/** The banner while the link keeps dropping: the question and its two answers, as the notification asks it. */
@Composable
private fun ConnectionBanner(count: Int, onKeep: () -> Unit, onNotNow: () -> Unit) {
    SwCard(Modifier.testTag("connection-banner")) {
        Text(pluralStringResource(R.plurals.device_link_drops, count, count), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            SwTextButton(stringResource(R.string.device_not_now), onNotNow)
            SwTextButton(stringResource(R.string.device_turn_on), onKeep)
        }
    }
}

/** A row that opens a catalog category: its title, line, icon and colour from the catalog. */
@Composable
private fun CategoryRow(c: Category, subtitle: String? = null, onClick: () -> Unit) {
    val t = catalogStrings()
    SwListRow(t.title(c), subtitle = subtitle ?: t.subtitle(c), icon = c.icon.vector(), iconTint = categoryColor(c.color), onClick = onClick)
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

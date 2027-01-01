package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.Icons
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.Space

import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import AppSwitch
import AppText
import AppTextLarge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.LoadLine
import io.github.excusemi.pulsesquared.ui.design.watchLoad
import io.github.excusemi.pulsesquared.ui.common.AppCard
import org.avmedia.gshockapi.io.ActivityListCodec
import org.avmedia.gshockapi.io.ActivityModels
import org.avmedia.gshockapi.io.HeartRateSettingCodec
import org.avmedia.gshockapi.io.ProgramTimerCodec
import org.avmedia.gshockapi.io.TrainingAlertCodec

/**
 * Set up workouts, one page: the sports on the watch (a switch each to take it on or off the watch, a tap opens its
 * settings), the heart rate zones, and distance (the phone's GPS, the stride).
 */
@Composable
fun WorkoutSettingsListScreen(
    onBack: () -> Unit,
    onOpen: (Int) -> Unit,
    onZones: (() -> Unit)? = null,
    listVm: WorkoutSettingsListViewModel = hiltViewModel(),
) {
    val ui by listVm.ui.collectAsState()
    val waiting by listVm.waiting.collectAsState()
    val stride by listVm.stride.collectAsState()
    // Opened while the watch was away: read again once it is back, while the page is on screen.
    io.github.excusemi.pulsesquared.ui.design.RereadOnReconnect(ui.needsRead, ui.working, listVm::refresh, listVm.reads)
    val miles by io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var allowed by remember { mutableStateOf(true) }
    val asked by io.github.excusemi.pulsesquared.runlocation.PhoneDistanceAsk.wanted.collectAsState()
    // Checked again on each return to the page (the person may have allowed it in Android's settings).
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        allowed = io.github.excusemi.pulsesquared.runlocation.PhoneDistanceAsk.permitted(context)
        io.github.excusemi.pulsesquared.runlocation.PhoneDistanceAsk.refresh(context)
        onPauseOrDispose {}
    }
    val zoneChanges by io.github.excusemi.pulsesquared.zones.ZoneStore.changed.collectAsState()
    val zones by androidx.compose.runtime.produceState<io.github.excusemi.pulsesquared.zones.Zones?>(null, zoneChanges) {
        value = runCatching { io.github.excusemi.pulsesquared.zones.ZoneStore(context).zones(context, io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context)) }.getOrNull()
    }
    // The phone's location shows on only once it can work: the watch's own on without location all the time stays off
    // here until the person turns it on (then the row that asks for the permission shows).
    var turnedOn by remember { mutableStateOf(false) }
    val shown = ui.copy(phoneLocation = ui.phoneLocation?.let { it && (allowed || asked || turnedOn) })
    androidx.compose.runtime.CompositionLocalProvider(LocalZonesNow provides zones) {
    WorkoutSettingsListContent(shown, onBack, listVm::refresh, onOpen, listVm::setEnabled, listVm::move, waiting, onZones,
        onPhoneLocation = { on -> turnedOn = on; listVm.setPhoneLocation(on) },
        onResetStride = listVm::resetStride,
        stride = stride,
        miles = miles,
        askLocation = !allowed && (asked || turnedOn),
        onAllowLocation = {
            runCatching {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", context.packageName, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })
    }
}

/** While a read waits for a health transfer to end; nothing otherwise. */
@Composable
internal fun WaitingForWatch(waiting: Boolean) {
    if (waiting) InfoNote(stringResource(R.string.workoutset_waiting))
}


@Composable
internal fun WorkoutSettingsListContent(
    ui: WorkoutListUi,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (Int) -> Unit,
    onEnable: (Int, Boolean) -> Unit = { _, _ -> },
    onMove: (Int, Int) -> Unit = { _, _ -> },
    waiting: Boolean = false,
    onZones: (() -> Unit)? = null,
    onPhoneLocation: (Boolean) -> Unit = {},
    /** "Use the phone's location" needs location all the time and does not have it: the row that asks. */
    askLocation: Boolean = false,
    onAllowLocation: () -> Unit = {},
    onResetStride: () -> Unit = {},
    /** The stride's trend and reset hint from the stored workouts. */
    stride: io.github.excusemi.pulsesquared.history.StrideUi = io.github.excusemi.pulsesquared.history.StrideUi(),
    miles: Boolean = false,
) {
    val family = ActivityModels.H5600
    SwScreen(stringResource(R.string.workoutset_title), onBack = onBack, refreshing = ui.working, onRefresh = onRefresh,
        readingLabel = stringResource(R.string.load_reading)) {
        WaitingForWatch(waiting)
        val all = ui.activities
        if (all != null) {
            val on = ActivityModels.visible(family, all)
            val off = ActivityModels.offered(family).filter { it !in on }
            val can = !ui.working
            GroupCard(title = stringResource(R.string.workoutset_order), note = stringResource(R.string.workoutset_order_note),
                rows = on.mapIndexed<Int, @Composable () -> Unit> { i, code -> { WorkoutRow(code, i + 1, true, i > 0, i < on.size - 1, can, onMove, onEnable) { if (can) onOpen(code) } } } +
                    off.map { code -> { WorkoutRow(code, null, false, false, false, can, onMove, onEnable, null) } })
        }
        if (onZones != null) HeartZonesRow(onZones)
        // Distance: the phone's GPS for the workout's distance, and the stride the watch counts with without it.
        run {
            var asking by remember { mutableStateOf(false) }
            // From the workout page's hint: the question opens once the reset can be sent.
            val fromWorkout by StrideStore.askReset.collectAsState()
            LaunchedEffect(fromWorkout, all != null) { if (fromWorkout && all != null) { StrideStore.askReset.value = false; asking = true } }
            GroupCard(title = stringResource(R.string.workoutset_distance), rows = listOfNotNull<@Composable () -> Unit>(
                ui.phoneLocation?.let { on -> { SwitchLine(stringResource(R.string.workoutset_phone_location), on, !ui.working, stringResource(R.string.workoutset_phone_location_sub)) { onPhoneLocation(it) } } },
                if (askLocation && ui.phoneLocation != null) ({
                    SwListRow(stringResource(R.string.workoutset_phone_location_allow),
                        subtitle = stringResource(R.string.workoutset_phone_location_allow_sub), onClick = onAllowLocation,
                        modifier = Modifier.testTag("allow-location"))
                }) else null,
                // The stride: its trend over the last runs (stored on the phone, shown without the watch), the hint when the
                // watch's distance keeps differing from GPS, and the reset back to the stride worked out from the height (asked first).
                { StrideTrendRow(stride.trend, miles) },
                stride.hint?.let { h -> { StrideHintBlock(h, null, Modifier.padding(Space.inner)) } },
                if (all != null) ({
                    SwListRow(stringResource(R.string.workoutset_stride_reset), subtitle = stringResource(R.string.workoutset_stride_reset_sub), subtitleLines = 3,
                        onClick = if (!ui.working) ({ asking = true }) else null, modifier = Modifier.testTag("stride-reset"))
                }) else null,
            ))
            if (asking) io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.workoutset_stride_reset_ask), { asking = false },
                confirm = stringResource(R.string.workoutset_stride_reset_do), onConfirm = { asking = false; onResetStride() },
                dismiss = stringResource(R.string.cancel)) {
                Text(stringResource(R.string.workoutset_stride_reset_sub), style = MaterialTheme.typography.bodyMedium)
            }
        }
        // Nothing read yet: reading, not connected, or why the read failed, in place of the list.
        val load = watchLoad(all != null, ui.working)
        if (load == Load.Ready) ui.message?.let { InfoNote(it) }
        else LoadLine(load, failed = ui.message ?: stringResource(R.string.load_failed), onRetry = onRefresh)
    }
}

/** The settings of one activity. */
@Composable
fun WorkoutActivityScreen(
    activity: Int,
    onBack: () -> Unit,
    activityVm: WorkoutActivityViewModel = hiltViewModel(),
) {
    LaunchedEffect(activity) { activityVm.load(activity) }
    val ui by activityVm.ui.collectAsState()
    io.github.excusemi.pulsesquared.ui.design.RereadOnReconnect(ui.needsRead, ui.working, activityVm::refresh, activityVm.reads)
    val waiting by activityVm.waiting.collectAsState()
    // The workout's screens on the watch: only a watch whose driver has them.
    val offered = remember { io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreens.offered(io.github.excusemi.pulsesquared.data.repository.Watches.name()) }
    val screensVm: io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreensViewModel = hiltViewModel()
    val connected = io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected.current
    // Read when the page opens with the watch there; after that only the watch's return to a page that shows no
    // screens (or whose last read failed) reads again, never the link's short gap after each transfer.
    if (offered) LaunchedEffect(activity) { screensVm.load(activity, connected) }
    val screensUi by screensVm.ui.collectAsState()
    if (offered) io.github.excusemi.pulsesquared.ui.design.RereadOnReconnect(screensUi.needsRead, screensUi.reading, { screensVm.refresh() }, screensVm.reads)
    WorkoutActivityContent(ui, onBack, activityVm, waiting, screens = if (offered) ({
        io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreensGroups(screensUi, onShow = screensVm::show, onItem = screensVm::setItem, onCancel = screensVm::cancel)
    }) else null, onRefreshScreens = { if (offered) screensVm.refresh() },
        screensSummary = screensUi.shown?.screens?.map { io.github.excusemi.pulsesquared.workoutscreens.screenName(it) }?.joinToString(", "))
}

@Composable
internal fun WorkoutActivityContent(
    ui: WorkoutActivityUi,
    onBack: () -> Unit,
    viewModel: WorkoutActivityViewModel,
    waiting: Boolean = false,
    /** The workout's screens on the watch ([io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreensGroups]); null: not on this watch. */
    screens: (@Composable () -> Unit)? = null,
    /** Reads the screens again with the rest of the page. */
    onRefreshScreens: () -> Unit = {},
    /** The screens the workout shows, by name, for the Screens row; null: not read yet. */
    screensSummary: String? = null,
    /** Tests: a page opened at the start ("screens", "time"). */
    startPicker: String? = null,
) {
    var picker by remember { mutableStateOf(startPicker) }
    val can = !ui.working
    SwScreen(io.github.excusemi.pulsesquared.i18n.LibraryNames.activity(ActivityModels.H5600, ui.activity), onBack = onBack, refreshing = ui.working, onRefresh = { viewModel.refresh(); onRefreshScreens() }) {
        WaitingForWatch(waiting)
        // Nothing read yet: one line that says so, no switch that looks off.
        val load = watchLoad(ui.hasData, ui.working || !ui.read)
        if (load != Load.Ready) {
            LoadLine(load, failed = ui.message ?: stringResource(R.string.workoutset_activity_no_answer), onRetry = viewModel::refresh)
            return@SwScreen
        }
        val run = ui.run
        // Auto lap and auto pause only where the watch has them (Running, Walking): as the watch's own setting list.
        if (WorkoutActivities.hasAutoPause(ui.activity)) GroupCard(title = stringResource(R.string.workoutset_auto), rows = if (run == null) listOf<@Composable () -> Unit>(
            { ValueLine(stringResource(R.string.workoutset_auto_lap), stringResource(R.string.workoutset_no_answer), false) },
        ) else listOfNotNull<@Composable () -> Unit>(
            { SwitchLine(stringResource(R.string.workoutset_auto_lap), run.autoLap, can) { viewModel.setAutoLap(it) } },
            if (run.autoLap) ({ ValueLine(stringResource(R.string.workoutset_lap_distance), lapText(run.lapDistanceRaw), can) { picker = "lap" } }) else null,
            { SwitchLine(stringResource(R.string.workoutset_auto_pause), run.autoPause, can) { viewModel.setAutoPause(it) } },
        ))
        val hr = ui.heartRate
        val flags = ui.heartRateFlags
        // Per workout the watch keeps only the zone alert and its zone (one row: off or the zone); the measurement is the Heart rate sensor setting.
        if (hr != null && flags != null) GroupCard(title = stringResource(R.string.workoutset_heart_rate), rows = listOf<@Composable () -> Unit>(
            { ValueLine(stringResource(R.string.workoutset_zone_alert), if (flags.zoneAlert) stringResource(R.string.workoutset_zone_n, hr.zone) else stringResource(R.string.workoutset_off),
                can, stringResource(R.string.workoutset_zone_alert_sub), modifier = Modifier.testTag("zone-alert")) { picker = "zone" } },
        ))
        val alerts = ui.alerts
        // The training alerts: the watch's switch for all of them, then each alert with its value; the time alert's two intervals on its own page.
        val alertsOn = run?.trainingAlerts != false
        GroupCard(title = stringResource(R.string.workoutset_alerts), rows = listOfNotNull<@Composable () -> Unit>(
            run?.let { r -> { SwitchLine(stringResource(R.string.workoutset_alerts_on), r.trainingAlerts, can, stringResource(R.string.workoutset_alerts_on_sub)) { viewModel.setTrainingAlerts(it) } } },
            if (alertsOn) ({
                ValueLine(stringResource(R.string.workoutset_time_alert), alerts?.timeRepeat?.takeIf(TrainingAlertCodec::validRepeat)?.let { io.github.excusemi.pulsesquared.i18n.LibraryNames.repeat(it) } ?: stringResource(R.string.workoutset_no_answer),
                    can && alerts?.timeRepeat?.let(TrainingAlertCodec::validRepeat) == true,
                    note = alerts?.takeIf { timeIntervalsShown(it) }?.let { stringResource(R.string.workoutset_time_every, minutesText(it.time1), minutesText(it.time2)) },
                    modifier = Modifier.testTag("time-alert")) { picker = "timepage" }
            }) else null,
            if (alertsOn && WorkoutActivities.hasDistance(ui.activity)) ({ ValueLine(stringResource(R.string.workoutset_distance_alert), alerts?.let { io.github.excusemi.pulsesquared.i18n.LibraryNames.repeat(it.distanceRepeat) } ?: stringResource(R.string.workoutset_no_answer), can && alerts != null, stringResource(R.string.workoutset_distance_on_watch)) { picker = "distance" } }) else null,
            if (alertsOn) ({ ValueLine(stringResource(R.string.workoutset_calories_alert), alerts?.let { io.github.excusemi.pulsesquared.i18n.LibraryNames.repeat(it.caloriesRepeat) } ?: stringResource(R.string.workoutset_no_answer), can && alerts != null, stringResource(R.string.workoutset_calories_on_watch)) { picker = "calories" } }) else null,
        ))
        // The Interval timer's own settings, in the watch's order: after the training alerts.
        if (WorkoutActivities.hasProgramTimer(ui.activity)) IntervalTimerGroup(ui, can) { picker = it }
        ui.message?.let { InfoNote(it) }
        // The workout's screens on the watch: one row with the screens shown, the list and their items on their own page.
        if (screens != null) GroupCard(rows = listOf {
            ValueLine(stringResource(R.string.workoutscreens_title), "", note = screensSummary ?: stringResource(R.string.workoutscreens_not_read),
                modifier = Modifier.testTag("screens-row")) { picker = "screens" }
        })
    }
    val close = { picker = null }
    val program = ui.programTimer
    val hr = ui.heartRate
    val alerts = ui.alerts
    when (picker) {
        "lap" -> ui.run?.let { r -> LapDistanceDialog(r.lapDistanceRaw, { close(); viewModel.setLapDistance(it) }, close) }
        "zone" -> if (hr != null) ChoiceDialog(stringResource(R.string.workoutset_zone_alert), listOf(stringResource(R.string.workoutset_off)) + (1..5).map { stringResource(R.string.workoutset_zone_n, it) },
            if (ui.heartRateFlags?.zoneAlert == true) hr.zone.coerceIn(1, 5) else 0, { close(); viewModel.setZoneAlertTo(it.takeIf { z -> z > 0 }) }, close)
        "screens" -> if (screens != null) SubPage(stringResource(R.string.workoutscreens_title), close) { screens() }
        "timepage", "time", "every:1", "every:2" -> SubPage(stringResource(R.string.workoutset_time_alert), close) {
            GroupCard(rows = listOfNotNull<@Composable () -> Unit>(
                { ValueLine(stringResource(R.string.workoutset_time_alert_repeat), alerts?.timeRepeat?.takeIf(TrainingAlertCodec::validRepeat)?.let { io.github.excusemi.pulsesquared.i18n.LibraryNames.repeat(it) } ?: stringResource(R.string.workoutset_no_answer),
                    can && alerts?.timeRepeat?.let(TrainingAlertCodec::validRepeat) == true) { picker = "time" } },
                alerts?.takeIf { timeIntervalsShown(it) }?.let { a -> {
                    ValueLine(stringResource(R.string.workoutset_time_interval_1), minutesText(a.time1), can, modifier = Modifier.testTag("time-interval:1")) { picker = "every:1" }
                } },
                alerts?.takeIf { timeIntervalsShown(it) }?.let { a -> {
                    ValueLine(stringResource(R.string.workoutset_time_interval_2), minutesText(a.time2), can, stringResource(R.string.workoutset_time_interval_2_sub),
                        modifier = Modifier.testTag("time-interval:2")) { picker = "every:2" }
                } },
            ))
        }
        "distance" -> if (alerts != null) io.github.excusemi.pulsesquared.i18n.LibraryNames.repeatChoices(alerts.distanceRepeat).let { values ->
            ChoiceDialog(stringResource(R.string.workoutset_distance_alert), values.map { io.github.excusemi.pulsesquared.i18n.LibraryNames.repeat(it) }, values.indexOf(alerts.distanceRepeat), { close(); viewModel.setDistanceRepeat(values[it]) }, close)
        }
        "calories" -> if (alerts != null) io.github.excusemi.pulsesquared.i18n.LibraryNames.repeatChoices(alerts.caloriesRepeat).let { values ->
            ChoiceDialog(stringResource(R.string.workoutset_calories_alert), values.map { io.github.excusemi.pulsesquared.i18n.LibraryNames.repeat(it) }, values.indexOf(alerts.caloriesRepeat), { close(); viewModel.setCaloriesRepeat(values[it]) }, close)
        }
        "repeat" -> if (program != null) ChoiceDialog(stringResource(R.string.workoutset_interval_repeat), ProgramTimerCodec.REPEAT_RANGE.map { repeatText(it) },
            ProgramTimerCodec.REPEAT_RANGE.indexOf(program.repeat), { close(); viewModel.setIntervalRepeat(ProgramTimerCodec.REPEAT_RANGE.first + it) }, close)
        else -> picker?.removePrefix("timer:")?.toIntOrNull()?.let { n ->
            if (program?.timers?.getOrNull(n - 1) != null) androidx.compose.ui.window.Dialog(onDismissRequest = close,
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    IntervalTimerPage(ui, n, close, onTime = { m, sec -> viewModel.setIntervalTimer(n, m, sec) }, onName = { viewModel.setTimerName(n, it) })
                }
            }
        }
    }
    val back = { picker = "timepage" }
    // The time alert's own pickers, over its page.
    when (picker) {
        "time" -> if (alerts != null) io.github.excusemi.pulsesquared.i18n.LibraryNames.repeatChoices(alerts.timeRepeat).let { values ->
            ChoiceDialog(stringResource(R.string.workoutset_time_alert_repeat), values.map { io.github.excusemi.pulsesquared.i18n.LibraryNames.repeat(it) }, values.indexOf(alerts.timeRepeat), { back(); viewModel.setTimeRepeat(values[it]) }, back)
        }
        "every:1", "every:2" -> if (alerts != null) {
            val n = picker!!.removePrefix("every:").toInt()
            TimeIntervalDialog(stringResource(if (n == 1) R.string.workoutset_time_interval_1 else R.string.workoutset_time_interval_2),
                if (n == 1) alerts.time1 else alerts.time2, { back(); viewModel.setTimeInterval(n, it) }, back)
        }
    }
}

/** A page of the workout's settings over it (the screens, the time alert), full screen; back closes it. */
@Composable
private fun SubPage(title: String, onBack: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onBack,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SwScreen(title, onBack = onBack, content = content) }
    }
}

/** Timer [n]'s title: its name as the watch shows it, "Timer N" while not read. */
@Composable
private fun timerTitle(ui: WorkoutActivityUi, n: Int): String = ui.timerNameShown(n) ?: stringResource(R.string.workoutset_interval_timer_n, n)

/**
 * One timer of the Interval timer: its name (what the watch shows while it runs; empty is the watch's own name) and its
 * time. A change is written at once; the name waits for the watch when it is not there.
 */
@Composable
internal fun IntervalTimerPage(ui: WorkoutActivityUi, n: Int, onBack: () -> Unit, onTime: (Int, Int) -> Unit, onName: (String) -> Unit) {
    var timePicker by remember { mutableStateOf(false) }
    val t = ui.programTimer?.timers?.getOrNull(n - 1)
    val can = !ui.working
    SwScreen(timerTitle(ui, n), onBack = onBack) {
        GroupCard(Modifier.testTag("timer-page:$n"), rows = listOfNotNull<@Composable () -> Unit>(
            {
                io.github.excusemi.pulsesquared.ui.design.SettingTextRow(RowText(stringResource(R.string.workoutset_timer_name), stringResource(R.string.workoutset_timer_name_sub)),
                    ui.timerName(n), onName, placeholder = org.avmedia.gshockapi.io.TimerNameCodec.default(n),
                    clean = org.avmedia.gshockapi.io.TimerNameCodec::clean, modifier = Modifier.testTag("timer-name:$n"))
            },
            t?.let { { ValueLine(stringResource(R.string.workoutset_timer_time), timerText(it.minutes, it.seconds), can, modifier = Modifier.testTag("timer-time:$n")) { timePicker = true } } },
        ))
        ui.message?.let { InfoNote(it) }
        if (!TimerNames.CHECKED) InfoNote(stringResource(R.string.workoutset_timer_not_checked), Modifier.testTag("timer-name-not-checked"))
    }
    if (timePicker && t != null) IntervalTimerDialog(timerTitle(ui, n), t.minutes, t.seconds, { m, sec -> timePicker = false; onTime(m, sec) }, { timePicker = false })
}

/**
 * Repeat and the five timers of the Interval timer (0x2A), each by its name (0x44); a tap opens the repeat's picker
 * ("repeat") or the timer's page ("timer:n").
 */
@Composable
private fun IntervalTimerGroup(ui: WorkoutActivityUi, can: Boolean, onPick: (String) -> Unit) {
    val program = ui.programTimer
    val none = stringResource(R.string.workoutset_no_answer)
    GroupCard(title = stringResource(R.string.workoutset_interval), modifier = Modifier.testTag("interval-timer"), rows = listOf<@Composable () -> Unit>(
        { ValueLine(stringResource(R.string.workoutset_interval_repeat), program?.let { repeatText(it.repeat) } ?: none, can && program != null) { onPick("repeat") } },
    ) + (1..ProgramTimerCodec.TIMERS).map { n ->
        {
            val t = program?.timers?.getOrNull(n - 1)
            ValueLine(timerTitle(ui, n), t?.let { timerText(it.minutes, it.seconds) } ?: none, can && t != null, modifier = Modifier.testTag("timer:$n")) { onPick("timer:$n") }
        }
    })
}

/** The time alert's intervals show while it is on. */
internal fun timeIntervalsShown(a: TrainingAlertCodec.Setting): Boolean = a.timeRepeat != 0 && TrainingAlertCodec.validRepeat(a.timeRepeat)

/** A time alert interval: "1 h 30 min", "1 h", "45 min"; "Not set" for 0. */
@Composable
internal fun minutesText(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        minutes <= 0 -> stringResource(R.string.workoutset_interval_not_set)
        h == 0 -> stringResource(R.string.workoutset_minutes, m)
        m == 0 -> stringResource(R.string.workoutset_hours, h)
        else -> stringResource(R.string.workoutset_hours_minutes, h, m)
    }
}

/** The typed hours (0 to 8) and minutes (0 to 59) as minutes, when they make 1 to 539; null otherwise. */
internal fun intervalPick(hours: String, minutes: String): Int? {
    val h = hours.toIntOrNull()?.takeIf { it in 0..TrainingAlertCodec.TIME_MAX / 60 } ?: return null
    val m = minutes.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return (h * 60 + m).takeIf { it in TrainingAlertCodec.TIME_RANGE }
}

/** Hours and minutes of one time alert interval; OK only with at least one minute. */
@Composable
internal fun TimeIntervalDialog(title: String, minutes: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    var hour by remember { mutableStateOf((minutes / 60).toString()) }
    var min by remember { mutableStateOf((minutes % 60).toString()) }
    val picked = intervalPick(hour, min)
    io.github.excusemi.pulsesquared.ui.design.SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { picked?.let(onConfirm) },
        dismiss = stringResource(R.string.cancel), confirmEnabled = picked != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TimerField(stringResource(R.string.workoutset_time_hours), hour, hour.toIntOrNull()?.takeIf { it in 0..TrainingAlertCodec.TIME_MAX / 60 } == null,
                Modifier.fillMaxWidth().testTag("time-interval-hours"), max = TrainingAlertCodec.TIME_MAX / 60) { hour = it }
            TimerField(stringResource(R.string.workoutset_interval_minutes), min, min.toIntOrNull()?.takeIf { it in 0..59 } == null,
                Modifier.fillMaxWidth().testTag("time-interval-minutes")) { min = it }
        }
    }
}

/** How often the timers run: "1 time", "3 times". */
@Composable
private fun repeatText(repeat: Int): String = androidx.compose.ui.res.pluralStringResource(R.plurals.alert_repeat_times, repeat, repeat)

/** A timer as minutes and seconds, "10:00"; an unused one is "0:00", as the watch shows it. */
internal fun timerText(minutes: Int, seconds: Int): String = "%d:%02d".format(minutes, seconds)

/** The typed minutes and seconds when both are 0 to 59; null otherwise. */
internal fun timerPick(minutes: String, seconds: String): Pair<Int, Int>? {
    val m = minutes.toIntOrNull()?.takeIf { it in ProgramTimerCodec.MINUTE_RANGE } ?: return null
    val s = seconds.toIntOrNull()?.takeIf { it in ProgramTimerCodec.SECOND_RANGE } ?: return null
    return m to s
}

/** Minutes and seconds of one timer, 0 to 59 each; OK only with both valid. */
@Composable
internal fun IntervalTimerDialog(title: String, minutes: Int, seconds: Int, onConfirm: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    var min by remember { mutableStateOf(minutes.toString()) }
    var sec by remember { mutableStateOf(seconds.toString()) }
    val picked = timerPick(min, sec)
    val m = min.toIntOrNull()?.takeIf { it in ProgramTimerCodec.MINUTE_RANGE }
    val s = sec.toIntOrNull()?.takeIf { it in ProgramTimerCodec.SECOND_RANGE }
    io.github.excusemi.pulsesquared.ui.design.SwDialog(title, onDismiss, confirm = stringResource(R.string.ok), onConfirm = { picked?.let { onConfirm(it.first, it.second) } },
        dismiss = stringResource(R.string.cancel), confirmEnabled = picked != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TimerField(stringResource(R.string.workoutset_interval_minutes), min, m == null, Modifier.fillMaxWidth().testTag("interval-minutes")) { min = it }
            TimerField(stringResource(R.string.workoutset_interval_seconds), sec, s == null, Modifier.fillMaxWidth().testTag("interval-seconds")) { sec = it }
        }
    }
}

@Composable
private fun TimerField(label: String, value: String, error: Boolean, modifier: Modifier, max: Int = 59, onChange: (String) -> Unit) {
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(2)) },
        modifier = modifier,
        singleLine = true,
        label = { Text(label) },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
        supportingText = { Text(stringResource(R.string.range_from_to, 0, max)) },
        isError = error,
    )
}

/**
 * One workout: its place and name ([place] null for one not on the watch), up and down while it is on, and its switch.
 * [onOpen] opens its settings (null for one not on the watch).
 */
@Composable
private fun WorkoutRow(
    code: Int, place: Int?, on: Boolean, canUp: Boolean, canDown: Boolean, enabled: Boolean,
    onMove: (Int, Int) -> Unit, onEnable: (Int, Boolean) -> Unit, onOpen: (() -> Unit)?,
) {
    val name = io.github.excusemi.pulsesquared.i18n.LibraryNames.activity(ActivityModels.H5600, code)
    SettingRowFrame(RowText(name, stringResource(when { !on -> R.string.workoutset_off_sub; WorkoutActivities.hasAutoPause(code) -> R.string.workoutset_auto_sub; else -> R.string.workoutset_one_sub })),
        onClick = onOpen, modifier = Modifier.testTag("workout:$code")) {
        // No order arrows: the watch lists its workouts with the last used first, whatever order is written.
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Switch(checked = on, onCheckedChange = { onEnable(code, it) }, enabled = enabled,
                modifier = Modifier.semantics { contentDescription = name })
        }
    }
}

/** The row to the heart rate zones page: the zones' range as they are now ([zones]; null: not known yet), Live while a workout is followed. */
@Composable
private fun HeartZonesRow(onOpen: () -> Unit, zones: io.github.excusemi.pulsesquared.zones.Zones? = LocalZonesNow.current) {
    val live by io.github.excusemi.pulsesquared.zones.LiveZones.state.collectAsState()
    GroupCard(title = stringResource(R.string.zones_title), rows = listOf {
        ValueLine(stringResource(R.string.zones_yours), if (live != null) stringResource(R.string.zones_live_running) else "",
            note = zones?.let { stringResource(R.string.zones_row_range, it.lower[0], it.range(io.github.excusemi.pulsesquared.zones.HeartZones.COUNT).last) } ?: stringResource(R.string.zones_row_note),
            onClick = onOpen, modifier = Modifier.testTag("zones-row"))
    })
}

/** The heart rate zones as they are now, for the settings page's zones row; the page's screen reads them, tests give their own. */
val LocalZonesNow = androidx.compose.runtime.compositionLocalOf<io.github.excusemi.pulsesquared.zones.Zones?> { null }

/** A lap distance in 0.1 km as "1.0 km". */
@Composable
internal fun lapText(tenthsKm: Int): String = stringResource(R.string.workoutset_km, "%d.%d".format(tenthsKm / 10, tenthsKm % 10))

/** The lap distances offered: 0.5 to 10 km in common steps, plus the watch's own value when it is another. */
internal fun lapChoices(current: Int): List<Int> =
    (listOf(5, 10, 15, 20, 25, 30, 40, 50, 100) + current).filter { it in org.avmedia.gshockapi.io.RunMeasurementCodec.LAP_RANGE }.distinct().sorted()

@Composable
private fun LapDistanceDialog(current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val values = lapChoices(current)
    ChoiceDialog(stringResource(R.string.workoutset_lap_distance), values.map { lapText(it) }, values.indexOf(current), { onPick(values[it]) }, onDismiss)
}

package io.github.excusemi.pulsesquared.ui.activities

import io.github.excusemi.pulsesquared.ui.recent.recentWords
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Watch
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.outlined.Info
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Pool
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import io.github.excusemi.pulsesquared.history.WorkoutChartModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.catalog.CategorySection
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModel
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsViewModel
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsPage
import io.github.excusemi.pulsesquared.utils.AppUnits

/**
 * Workouts: the last workout with its heart rate and route, this month, the five before it, All workouts, records
 * per sport and the settings ([onWatch]). A tap opens a workout with its charts and laps.
 */
@Composable
fun ActivitiesScreen(actions: @Composable RowScope.() -> Unit, onWatch: (() -> Unit)? = null, onZones: (() -> Unit)? = null, onOpenLive: (() -> Unit)? = null,
    onOpenPlugin: ((String) -> Unit)? = null) {
    val vm: WorkoutsViewModel = hiltViewModel()
    val ui by vm.ui.collectAsState()
    // The app kept alive for days: "This month" and "last 30 days" follow the date when the tab shows again.
    // The page shows: the watch is looked at for workouts now ([io.github.excusemi.pulsesquared.history.WorkoutLooks]).
    // A person opening this tab is the page's look (in the quiet night too); the app coming back to the front on it is the app's, which the night holds.
    androidx.lifecycle.compose.LifecycleResumeEffect(vm) { vm.resumed(); onPauseOrDispose { } }
    LaunchedEffect(Unit) { io.github.excusemi.pulsesquared.history.WorkoutLooks.opened(page = true) }
    val miles by AppUnits.miles.collectAsState()
    // A workout tapped in the timeline: opened as one picked here, once it is in the list.
    val asked by io.github.excusemi.pulsesquared.ui.today.TimelineOpen.workout.collectAsState()
    LaunchedEffect(asked, ui.workouts) {
        val (start, sport) = asked ?: return@LaunchedEffect
        val w = ui.workouts.firstOrNull { it.startMs == start && it.sport == sport } ?: return@LaunchedEffect
        io.github.excusemi.pulsesquared.ui.today.TimelineOpen.workout.value = null
        vm.events.onSelect(w)
    }
    if (ui.selected != null) BackHandler { vm.events.onSelect(null) }
    else if (ui.selection != null) BackHandler { vm.events.onCloseSelection() }
    else if (ui.page != WorkoutsPage.TAB) BackHandler { vm.events.onPage(WorkoutsPage.TAB) }
    val context = androidx.compose.ui.platform.LocalContext.current
    // Pull to refresh reads the watch as Today does: the read brings new workouts first, then the day's data.
    val health: io.github.excusemi.pulsesquared.ui.health.HealthViewModel = hiltViewModel()
    io.github.excusemi.pulsesquared.ui.design.WhileShown(health.reads)
    val hs by health.state.collectAsState()
    // The workout that runs now with the phone's GPS: followed only while this tab shows (and the app is in front).
    val live by remember { io.github.excusemi.pulsesquared.runlocation.LiveWorkout.snapshots() }.collectAsStateWithLifecycle(null)
    val following = live != null
    androidx.compose.runtime.DisposableEffect(following) {
        if (following) io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Workouts, "Active workout card: follows the phone's GPS session")
        onDispose { if (following) io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Workouts, "Active workout card: stops following") }
    }
    val powerSaving by io.github.excusemi.pulsesquared.runlocation.GpsPower.limited.collectAsStateWithLifecycle()
    // The plugins that draw a workout's route (Workout routes): their cards on the workout page and the live card.
    androidx.compose.runtime.CompositionLocalProvider(LocalWorkoutSlots provides rememberWorkoutSlots(onOpenPlugin)) {
    ActivitiesContent(ui, vm.events, miles, actions, live = live, onOpenLive = onOpenLive,
        powerSaving = powerSaving && live != null,
        onTurnOffPowerSaving = { io.github.excusemi.pulsesquared.runlocation.GpsPower.run { open(context, batterySaverIntent(context)) } },
        refreshing = hs.updating || hs.lifeLogLoading,
        onRefresh = { health.onAction(io.github.excusemi.pulsesquared.ui.health.HealthAction.RefreshState) },
        onSettings = onWatch,
        onResetStride = onWatch?.let { open -> { io.github.excusemi.pulsesquared.ui.watchhealth.StrideStore.askReset.value = true; open() } },
        sentToHealthConnect = { w -> io.github.excusemi.pulsesquared.ui.healthconnect.sentNow(context, io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.workoutKey(w)) })
    }
}

@Composable
fun ActivitiesContent(
    ui: WorkoutsUi,
    events: WorkoutEvents,
    miles: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    /** Whether the Health Connect plugin wrote the workout (its write ledger); false while it is off. */
    sentToHealthConnect: suspend (WorkoutRow) -> Boolean = { false },
    /** The row at the end: Set up workouts (the sports on the watch, heart rate zones, distance); null: none. */
    onSettings: (() -> Unit)? = null,
    refreshing: Boolean = false,
    /** Pull to refresh: reads the watch for new workouts; null: no pull. */
    onRefresh: (() -> Unit)? = null,
    /** The workout that runs now with the phone's GPS, and the time to show it at; null: none. */
    live: Pair<io.github.excusemi.pulsesquared.runlocation.LiveWorkout.Session, Long>? = null,
    /** A tap on the live card: its full screen page; null: the card opens nothing. */
    onOpenLive: (() -> Unit)? = null,
    /** Power saving limits the GPS of the live workout: its line on the card, [onTurnOffPowerSaving] opens Battery Saver. */
    powerSaving: Boolean = false,
    onTurnOffPowerSaving: () -> Unit = {},
    /** Tests: the opened workout's first plugin card starts full screen. */
    openMap: Boolean = false,
    /** The stride hint's button: Workouts on the watch, which asks the reset's question; null: no button. */
    onResetStride: (() -> Unit)? = null,
    /** Tests: in selection mode the action sheet starts open. */
    actionSheet: Boolean = false,
) {
    val open = ui.selected
    if (open != null) {
        WorkoutDetailContent(open, ui, miles, onBack = { events.onSelect(null) }, sent = sentToHealthConnect, openMap = openMap, onExport = events.onExportWorkout,
            onResetStride = onResetStride, onSaveFor = events.onSaveFor, shareSheet = actionSheet)
        return
    }
    if (ui.selection != null && ui.workouts.isNotEmpty()) {
        WorkoutSelectionContent(ui, events, miles, startSheet = actionSheet)
        return
    }
    // The effort bars and Record marks: each workout against the others of its own sport in the stored workouts.
    val marks = remember(ui.workouts) { WorkoutMarks.of(ui.workouts) }
    when (ui.page) {
        WorkoutsPage.ALL -> {
            var sort by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(io.github.excusemi.pulsesquared.history.WorkoutSort.NEWEST) }
            val sorted = remember(ui.workouts, sort, marks) { io.github.excusemi.pulsesquared.history.WorkoutCompare.sorted(ui.workouts, sort, marks.by) }
            SwScreen(stringResource(R.string.activities_all), onBack = { events.onPage(WorkoutsPage.TAB) }) {
                ui.uploadNote?.let { UploadNoteLine(it) }
                WorkoutSortRow(sort, marks.shares.isNotEmpty()) { sort = it }
                GroupCard(rows = sorted.map { w -> @Composable { WorkoutListRow(w, ui, events, miles, marks) } },
                    note = listOfNotNull(effortNote(marks.by).takeIf { marks.shares.isNotEmpty() }, stringResource(R.string.workouts_select_hint)).joinToString("\n"))
            }
            return
        }
        WorkoutsPage.OVERVIEW -> {
            SwScreen(stringResource(R.string.activities_overview), onBack = { events.onPage(WorkoutsPage.TAB) }) {
                io.github.excusemi.pulsesquared.ui.stats.WorkoutTotalsCard(ui.workouts, miles, ui.nowMs)
            }
            return
        }
        WorkoutsPage.TAB -> Unit
    }
    SwScreen(stringResource(R.string.activities_title), actions = actions, refreshing = refreshing, onRefresh = onRefresh) {
        ui.uploadNote?.let { UploadNoteLine(it) }
        val liveCard: (@Composable () -> Unit)? = live?.let { (session, now) -> { ActiveWorkoutCard(session, now, miles, onOpenLive, powerSaving, onTurnOffPowerSaving) } }
        if (ui.workouts.isEmpty()) liveCard?.invoke()
        if (!ui.loaded) {
            io.github.excusemi.pulsesquared.ui.design.StoredLoadLine(true)
        } else if (ui.workouts.isEmpty()) {
            io.github.excusemi.pulsesquared.ui.design.EmptyCard(Icons.Filled.DirectionsRun, stringResource(R.string.activities_no_workouts_yet))
        } else {
            WorkoutsTab(ui, events, miles, marks, shareSheet = actionSheet && ui.selection == null, live = liveCard)
            WorkoutRecordsCard(ui.workouts, miles, ui.zone) { events.onSelect(it) }
        }
        onSettings?.let { open ->
            GroupCard(rows = listOf {
                SwListRow(io.github.excusemi.pulsesquared.ui.catalog.catalogStrings().title(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.ACTIVITY), icon = Icons.Filled.Settings, opens = true, onClick = open, modifier = Modifier.testTag(WORKOUTS_SETTINGS_TAG))
            })
        }
    }
}

const val WORKOUTS_SETTINGS_TAG = "workouts-settings"
const val WORKOUTS_LAST_TAG = "workouts-last"
const val WORKOUTS_MONTH_TAG = "workouts-month"
const val WORKOUTS_ALL_TAG = "workouts-all"
const val WORKOUT_SPORT_ICON_TAG = "workout-sport-icon"
const val WORKOUT_DISTANCE_TAG = "workout-distance"

/** How many workouts the tab lists under the last one; the rest are on All workouts. */
const val WORKOUTS_ON_TAB = 5

/**
 * The tab: the last workout (its figures and heart rate, Share on its label, its route under it), this month in one
 * row (a tap: records and totals), the five before it and All workouts.
 */
@Composable
private fun WorkoutsTab(ui: WorkoutsUi, events: WorkoutEvents, miles: Boolean, marks: WorkoutMarks, shareSheet: Boolean = false,
    /** The workout running now with the phone's GPS: its card takes the last workout's place, which moves to Earlier. */
    live: (@Composable () -> Unit)? = null) {
    val newest = ui.workouts.first()
    if (live != null) {
        live()
        WorkoutMonthRow(ui, events, miles)
        WorkoutsEarlier(ui, events, miles, marks, ui.workouts)
        return
    }
    val d = ui.last?.takeIf { it.workout == newest }
    var sharing by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(shareSheet) }
    if (sharing) WorkoutShareSheet(1, d?.hasRoute == true, onSave = { sharing = false; events.onSaveLast(it) }, onExport = { sharing = false; events.onExportLast(it) },
        onDismiss = { sharing = false })
    SectionLabel(stringResource(R.string.activities_last), action = {
        androidx.compose.material3.IconButton(onClick = { sharing = true }, modifier = Modifier.size(36.dp).testTag(WORKOUT_SHARE_TAG)) {
            androidx.compose.material3.Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.workout_share), modifier = Modifier.size(20.dp))
        }
    })
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    SwCard(Modifier.testTag(WORKOUTS_LAST_TAG), onClick = { events.onSelect(newest) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(sportIcon(newest.sportName), contentDescription = null, tint = sportColor(newest.sportName), modifier = Modifier.size(24.dp))
            androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
            Text(io.github.excusemi.pulsesquared.i18n.LibraryNames.sport(newest.sport, newest.sportName), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(WorkoutText.start(newest.startMs, ui.zone, recentWords(), locale, io.github.excusemi.pulsesquared.i18n.hour24(), today = java.time.LocalDate.now(ui.zone)),
                style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        WorkoutFigures(newest, miles, SwType.value.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize))
        val hr = remember(d) { d?.let { WorkoutChartModel.of(it.samples, it.laps, it.workout.totalSec) }?.hr?.takeIf { l -> l.count { it != null } > 1 } }
        hr?.let { HeartLine(it) }
        savedLine(newest, ui.saved)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    // Its route (the Workout routes map); full screen is the workout's own page.
    WorkoutPluginCards(d?.route?.copy(zone = ui.zone)) { events.onSelect(newest) }
    WorkoutMonthRow(ui, events, miles)
    WorkoutsEarlier(ui, events, miles, marks, ui.workouts.drop(1))
}

/**
 * This month in one row: how many workouts and how far; a tap opens the totals per sport. A month without workouts
 * yet shows the month of the last workout instead, so the row never says none under a workout.
 */
@Composable
private fun WorkoutMonthRow(ui: WorkoutsUi, events: WorkoutEvents, miles: Boolean) {
    GroupCard(rows = listOf {
        val month = WorkoutMonth.of(ui.workouts, ui.nowMs, ui.zone)
        val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
        SwListRow(if (month.current) stringResource(R.string.activities_month) else month.name(locale, ui.nowMs, ui.zone),
            subtitle = pluralStringResource(R.plurals.activities_workouts_count, month.count, month.count) +
                (month.km.takeIf { it > 0.0 }?.let { ", " + io.github.excusemi.pulsesquared.utils.Distance.whole(it, miles) } ?: ""),
            icon = Icons.Filled.CalendarMonth, opens = true, onClick = { events.onPage(WorkoutsPage.OVERVIEW) },
            modifier = Modifier.testTag(WORKOUTS_MONTH_TAG))
    })
}

/** The [WORKOUTS_ON_TAB] newest of [rest], then All workouts when there are more. */
@Composable
private fun WorkoutsEarlier(ui: WorkoutsUi, events: WorkoutEvents, miles: Boolean, marks: WorkoutMarks, rest: List<WorkoutRow>) {
    val earlier = rest.take(WORKOUTS_ON_TAB)
    if (earlier.isNotEmpty()) GroupCard(title = stringResource(R.string.activities_earlier), note = effortNote(marks.by).takeIf { earlier.any { marks.share(it) != null } },
        rows = earlier.map { w -> @Composable { WorkoutListRow(w, ui, events, miles, marks) } } + if (rest.size > WORKOUTS_ON_TAB) listOf<@Composable () -> Unit> {
            SwListRow(stringResource(R.string.activities_all), subtitle = pluralStringResource(R.plurals.activities_workouts_count, ui.workouts.size, ui.workouts.size),
                opens = true, onClick = { events.onPage(WorkoutsPage.ALL) }, modifier = Modifier.testTag(WORKOUTS_ALL_TAG))
        } else emptyList())
}

/** The heart rate over the workout as one small line, no axes: the shape at a glance. */
@Composable
private fun HeartLine(values: List<Float?>) {
    val color = Sw.colors.heart
    val known = values.filterNotNull()
    val lo = known.min()
    val span = (known.max() - lo).coerceAtLeast(1f)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(40.dp)) {
        val step = size.width / (values.size - 1).coerceAtLeast(1)
        var path: androidx.compose.ui.graphics.Path? = null
        values.forEachIndexed { i, v ->
            if (v == null) { path?.let { drawPath(it, color, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())) }; path = null; return@forEachIndexed }
            val x = i * step
            val y = size.height * (1f - (v - lo) / span)
            path = (path ?: androidx.compose.ui.graphics.Path().also { it.moveTo(x, y) }).also { it.lineTo(x, y) }
        }
        path?.let { drawPath(it, color, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())) }
    }
}

/**
 * This calendar month's workouts: how many and their distance in km. Without any this month, the month of the
 * newest workout ([current] false). Pure.
 */
internal data class WorkoutMonth(val count: Int, val km: Double, val month: java.time.YearMonth? = null, val current: Boolean = true) {
    /** The month's name, with the year when it is not this year's. */
    fun name(locale: java.util.Locale, nowMs: Long, zone: java.time.ZoneId): String {
        val m = month ?: return ""
        val word = m.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
        return if (m.year == java.time.Instant.ofEpochMilli(nowMs).atZone(zone).year) word else "$word ${m.year}"
    }

    companion object {
        fun of(workouts: List<WorkoutRow>, nowMs: Long, zone: java.time.ZoneId): WorkoutMonth {
            val now = java.time.YearMonth.from(java.time.Instant.ofEpochMilli(nowMs).atZone(zone))
            fun monthOf(w: WorkoutRow) = java.time.YearMonth.from(java.time.Instant.ofEpochMilli(w.startMs).atZone(zone))
            val month = if (workouts.any { monthOf(it) == now }) now else workouts.maxByOrNull { it.startMs }?.let(::monthOf) ?: now
            val these = workouts.filter { monthOf(it) == month }
            return WorkoutMonth(these.size, these.sumOf { it.distance?.takeIf { d -> d > 0 } ?: 0.0 }, month, month == now)
        }
    }
}

/** An icon for the watch's sport name; a general one for the rest. */
fun sportIcon(sport: String): ImageVector = when {
    sport.contains("walk", true) || sport.contains("hik", true) -> Icons.Filled.DirectionsWalk
    sport.contains("run", true) || sport.contains("treadmill", true) -> Icons.Filled.DirectionsRun
    sport.contains("bik", true) || sport.contains("cycl", true) -> Icons.Filled.DirectionsBike
    sport.contains("swim", true) -> Icons.Filled.Pool
    else -> Icons.Filled.FitnessCenter
}

/** The sport's fixed activity colour, as in the charts: walking, cycling, running; any other sport is Other. */
@Composable
fun sportColor(sport: String): androidx.compose.ui.graphics.Color = when {
    sport.contains("walk", true) || sport.contains("hik", true) -> Sw.colors.actWalk
    sport.contains("run", true) || sport.contains("treadmill", true) -> Sw.colors.actRun
    sport.contains("bik", true) || sport.contains("cycl", true) -> Sw.colors.actCycle
    else -> Sw.colors.actOther
}

@Composable
private fun WorkoutDetailContent(d: WorkoutDetail, ui: WorkoutsUi, miles: Boolean, onBack: () -> Unit, sent: suspend (WorkoutRow) -> Boolean = { false },
    openMap: Boolean = false, onExport: (io.github.excusemi.pulsesquared.history.WorkoutFormat) -> Unit = {}, onResetStride: (() -> Unit)? = null,
    onSaveFor: (io.github.excusemi.pulsesquared.history.UploadSite) -> Unit = {}, shareSheet: Boolean = false) {
    val w: WorkoutRow = d.workout
    val grid = MaterialTheme.colorScheme.outline
    // The sport's icon by the title, as in the list.
    val sportMark: @Composable (Boolean) -> Unit = {
        androidx.compose.material3.Icon(sportIcon(w.sportName), contentDescription = null, tint = sportColor(w.sportName),
            modifier = Modifier.size(32.dp).testTag(WORKOUT_SPORT_ICON_TAG))
    }
    // A plugin's card (the route map) full screen after a tap on it, back to this page with back.
    val view = remember(d.route, ui.zone) { d.route?.copy(zone = ui.zone) }
    val slots = LocalWorkoutSlots.current
    var fullCard by androidx.compose.runtime.saveable.rememberSaveable(w.startMs, w.sport) {
        androidx.compose.runtime.mutableStateOf(if (openMap) view?.let { v -> slots.shown(v).firstOrNull()?.first?.id } else null)
    }
    val full = fullCard?.let { id -> slots.cards.firstOrNull { it.id == id } }
    if (full != null && view != null) {
        androidx.activity.compose.BackHandler { fullCard = null }
        io.github.excusemi.pulsesquared.ui.design.SwFrame {
            io.github.excusemi.pulsesquared.ui.design.SwTopBar(io.github.excusemi.pulsesquared.i18n.LibraryNames.sport(w.sport, w.sportName), onBack = { fullCard = null })
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().weight(1f)) { full.ui.WorkoutCard(view, full = true, onOpenFull = null) }
        }
        return
    }
    var sharing by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(shareSheet) }
    if (sharing) WorkoutShareSheet(1, d.hasRoute, onSave = { sharing = false; onSaveFor(it) }, onExport = { sharing = false; onExport(it) }, onDismiss = { sharing = false })
    SwScreen(io.github.excusemi.pulsesquared.i18n.LibraryNames.sport(w.sport, w.sportName), onBack = onBack, titleTrailing = sportMark, actions = {
        androidx.compose.material3.IconButton(onClick = { sharing = true }, modifier = Modifier.testTag(WORKOUT_SHARE_TAG)) {
            androidx.compose.material3.Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.workout_share))
        }
    }) {
        ui.uploadNote?.let { UploadNoteLine(it) }
        val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
        WorkoutHeader(w, ui, miles, sent)
        // A sport whose record layout is not known (treadmill, motion sensor): read with its running or walking layout.
        if (org.avmedia.gshockapi.io.WorkoutSportFamily.isInferred(w.sport)) {
            Text(stringResource(R.string.workout_values_may_be_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().testTag(WORKOUT_GUESSED_TAG))
        }
        // Against the other workouts of its own sport: its place, its pace against the usual, a bar per figure.
        WorkoutCompareCard(w, ui.workouts, miles)
        // The newest of the runs on which the watch's distance kept differing from GPS: the hint to reset the stride.
        ui.strideHint?.takeIf { it.latestStartMs == w.startMs && it.latestSport == w.sport }?.let { h ->
            SwCard { io.github.excusemi.pulsesquared.ui.watchhealth.StrideHintBlock(h, onResetStride) }
        }
        // Where it went (the Workout routes plugin's map): the phone's GPS positions of the workout, else the watch's own.
        WorkoutPluginCards(view) { id -> fullCard = id }
        // The zones of the heart rate zones page; before they are known, the same calculation from the highest heart rate the watch had.
        val zoneContext = androidx.compose.ui.platform.LocalContext.current
        val zoneChanges by io.github.excusemi.pulsesquared.zones.ZoneStore.changed.collectAsState()
        val fromWatch = remember(w) { w.hrHighestSet?.let { io.github.excusemi.pulsesquared.zones.HeartZones.zones(it, io.github.excusemi.pulsesquared.zones.MaxSource.WATCH, io.github.excusemi.pulsesquared.zones.ZoneMethod.PERCENT_MAX, null) } }
        val zones by androidx.compose.runtime.produceState(fromWatch, w, zoneChanges) {
            value = runCatching { io.github.excusemi.pulsesquared.zones.ZoneStore(zoneContext).zones(zoneContext, io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(zoneContext)) }.getOrNull() ?: fromWatch
        }
        val ranges = io.github.excusemi.pulsesquared.history.WorkoutStats.heartRanges(d.samples, zones)
        // Heart rate and pace (speed on a bike) over the workout's own time; a pause or a hole is not drawn, each lap's end is a faint line,
        // each pause a light band named Paused (the same in every chart). The time per zone is one bar under the heart rate.
        val chart = remember(d) { WorkoutChartModel.of(d.samples, d.laps, w.totalSec) }
        val hasHr = chart?.hr?.any { it != null } == true
        val lapNote: @Composable () -> Unit = {
            if (chart != null && chart.lapMarks.isNotEmpty()) Text(stringResource(R.string.activities_lap_lines), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (chart != null && chart.pauses.isNotEmpty()) Text(stringResource(R.string.activities_pause_bands), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val pausedLabel = stringResource(R.string.activities_live_paused)
        // Pinch zooms the time axis; the heart rate, pace (speed) and cadence charts share one window, so all show the same minutes.
        val hrZoom = io.github.excusemi.pulsesquared.ui.health.history.rememberChartZoom(w.startMs, w.sport)
        val paceZoom = remember(hrZoom) { hrZoom.linked() }
        val cadenceZoom = remember(hrZoom) { hrZoom.linked() }
        val zoomLabels: ((IntRange) -> List<String?>)? = chart?.let { c -> { view -> ChartLabels.elapsed(c.elapsed, view) } }
        if (hasHr || ranges != null) {
            SwCard {
                SectionLabel(stringResource(R.string.activities_heart_rate), dot = Sw.colors.heart)
                if (chart != null && hasHr) HistoryChart(listOf(ChartSeries(chart.hr, Sw.colors.heart)), ChartKind.LINES, ChartAxes("bpm", ChartLabels.elapsed(chart.elapsed)), grid = grid,
                    gapColor = grid, dots = false, vLines = chart.lapMarks, spans = chart.pauses, spanLabel = pausedLabel, zoom = hrZoom, zoomLabels = zoomLabels,
                    modifier = Modifier.testTag(WORKOUT_HR_CHART_TAG))
                ranges?.let { io.github.excusemi.pulsesquared.ui.stats.ZoneBar(it) }
                if (hasHr) lapNote()
            }
        }
        val moved = WorkoutText.hasDistance(w)
        val unit = io.github.excusemi.pulsesquared.utils.Distance.unit(miles)
        val perUnit = if (miles) io.github.excusemi.pulsesquared.utils.Distance.KM_PER_MILE.toFloat() else 1f
        val speedShown = chart != null && moved && !WorkoutChartModel.showsPace(w.sport) && chart.speed.any { it != null }
        val paceShown = !speedShown && chart != null && moved && chart.pace.any { it != null }
        if (speedShown && chart != null) {
            SwCard {
                SectionLabel(stringResource(R.string.activities_speed), dot = Sw.colors.steps)
                HistoryChart(listOf(ChartSeries(chart.speed.map { it?.div(perUnit) }, Sw.colors.steps)), ChartKind.LINES, ChartAxes(io.github.excusemi.pulsesquared.utils.Distance.speedUnit(miles, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), ChartLabels.elapsed(chart.elapsed)),
                    grid = grid, gapColor = grid, dots = false, vLines = chart.lapMarks, spans = chart.pauses, spanLabel = pausedLabel, zoom = paceZoom, zoomLabels = zoomLabels)
                if (!hasHr) lapNote()
            }
        } else if (paceShown && chart != null) {
            SwCard {
                SectionLabel(stringResource(R.string.activities_pace), dot = Sw.colors.steps)
                HistoryChart(
                    listOf(ChartSeries(chart.pace.map { it?.times(perUnit) }, Sw.colors.steps)), ChartKind.LINES,
                    ChartAxes("min/$unit", ChartLabels.elapsed(chart.elapsed), yFormat = { v, _ -> "%d:%02d".format(Math.round(v) / 60, Math.round(v) % 60) }),
                    grid = grid, gapColor = grid, dots = false, vLines = chart.lapMarks, spans = chart.pauses, spanLabel = pausedLabel, zoom = paceZoom, zoomLabels = zoomLabels,
                )
                if (!hasHr) lapNote()
            }
        }
        // Cadence over the workout, as the watch recorded it per sample; none when it recorded no cadence.
        if (chart != null && chart.cadence.any { it != null }) {
            SwCard {
                SectionLabel(stringResource(R.string.workout_cadence), dot = Sw.colors.steps)
                HistoryChart(listOf(ChartSeries(chart.cadence, Sw.colors.steps)), ChartKind.LINES, ChartAxes("spm", ChartLabels.elapsed(chart.elapsed)),
                    grid = grid, gapColor = grid, dots = false, vLines = chart.lapMarks, spans = chart.pauses, spanLabel = pausedLabel, zoom = cadenceZoom, zoomLabels = zoomLabels,
                    modifier = Modifier.testTag(WORKOUT_CADENCE_CHART_TAG))
                // The lap and pause note once: under the first chart that has the lines.
                if (!hasHr && !speedShown && !paceShown) lapNote()
            }
        }
        LapsCard(w, d.laps, stringResource(R.string.activities_laps), WORKOUT_ALL_LAPS_TAG, miles, fastestMark = true, allText = R.plurals.activities_all_laps)
        // A walking workout's one-minute laps, shown as its laps are.
        LapsCard(w, d.minuteLaps, stringResource(R.string.activities_minute_laps), WORKOUT_ALL_MINUTE_LAPS_TAG, miles, fastestMark = false, allText = R.plurals.activities_all_minute_laps)
        // The rest of the figures, said once: the basic ones, then the watch's own scores with what they mean behind the info mark.
        val words = recentWords()
        val kj = io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow()
        val more = WorkoutText.more(w, miles, words, kj, locale)
        val scores = WorkoutText.fromWatch(w, miles, words, kj, locale)
        if (more.isNotEmpty() || scores.isNotEmpty()) {
            SwCard(Modifier.testTag(WORKOUT_MORE_TAG)) {
                SectionLabel(stringResource(R.string.workout_more))
                more.forEach { (k, v) -> StatRow(k, v) }
                if (scores.isNotEmpty()) {
                    var about by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
                    val labels = scores.map { it.first }.toSet()
                    val abouts = listOf(R.string.workout_cardio_load to R.string.workout_cardio_load_about, R.string.workout_training_effect to R.string.workout_training_effect_about,
                        R.string.workout_running_index to R.string.workout_running_index_about).map { (l, a) -> stringResource(l) to stringResource(a) }.filter { it.first in labels }
                    SectionLabel(stringResource(R.string.workout_from_watch), Modifier.padding(top = 8.dp), action = if (abouts.isEmpty()) null else ({
                        androidx.compose.material3.IconButton(onClick = { about = true }, modifier = Modifier.size(32.dp).testTag(WORKOUT_ABOUT_TAG)) {
                            androidx.compose.material3.Icon(Icons.Outlined.Info, contentDescription = stringResource(R.string.workout_from_watch_about), modifier = Modifier.size(20.dp))
                        }
                    }))
                    scores.forEach { (k, v) -> StatRow(k, v) }
                    if (about) io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.workout_from_watch), { about = false },
                        confirm = stringResource(R.string.ok), onConfirm = { about = false }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            abouts.forEach { (l, a) -> Text(l, style = MaterialTheme.typography.titleSmall); Text(a, style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            }
        }
    }
}

/** The workout's first card: when, then time, distance, pace (speed on a bike) and average heart rate; where it was sent or saved. */
@Composable
private fun WorkoutHeader(w: WorkoutRow, ui: WorkoutsUi, miles: Boolean, sent: suspend (WorkoutRow) -> Boolean) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    SwCard {
        Text(WorkoutText.start(w.startMs, ui.zone, recentWords(), locale, io.github.excusemi.pulsesquared.i18n.hour24()), style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant)
        WorkoutFigures(w, miles)
        val inHc by androidx.compose.runtime.produceState(false, w) { value = sent(w) }
        io.github.excusemi.pulsesquared.ui.healthconnect.SentNote(inHc)
        savedLine(w, ui.saved)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Time, distance, pace (speed on a bike) and average heart rate side by side; what does not fit goes on the next line. */
@Composable
internal fun WorkoutFigures(w: WorkoutRow, miles: Boolean, style: androidx.compose.ui.text.TextStyle = SwType.big) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val label: @Composable (FigureIcon, Int) -> Unit = { icon, res -> FigureLabel(icon, stringResource(res)) }
    val moved = WorkoutText.hasDistance(w)
    val dist = io.github.excusemi.pulsesquared.utils.Distance
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.Bottom) {
        Column { Metric(WorkoutText.duration(w.totalSec, recentWords()), "", MaterialTheme.colorScheme.onSurface, style); label(FigureIcon.TIME, R.string.activities_time) }
        if (moved) w.distance?.let { km ->
            Column(Modifier.testTag(WORKOUT_DISTANCE_TAG)) { Metric("%.2f".format(locale, dist.value(km, miles)), dist.unit(miles), style = style); label(FigureIcon.DISTANCE, R.string.activities_distance) }
        }
        if (moved) io.github.excusemi.pulsesquared.history.WorkoutCompare.speed(w)?.let { kmh ->
            val text = WorkoutText.speed(kmh, w.sport, miles, locale)
            Column { Metric(text.substringBefore(' '), text.substringAfter(' ', ""), style = style)
                label(FigureIcon.SPEED, if (WorkoutChartModel.showsPace(w.sport)) R.string.activities_live_pace else R.string.activities_live_speed) }
        }
        w.hrAvg?.let { Column { Metric("$it", "bpm", style = style); label(FigureIcon.HEART, R.string.activities_average) } }
    }
}

const val LAPS_SHOWN = 6
const val WORKOUT_ALL_LAPS_TAG = "workout-all-laps"
const val WORKOUT_ALL_MINUTE_LAPS_TAG = "workout-all-minute-laps"
const val WORKOUT_GUESSED_TAG = "workout-guessed"
const val WORKOUT_MORE_TAG = "workout-more"
const val WORKOUT_ABOUT_TAG = "workout-about"
const val WORKOUT_SHARE_TAG = "workout-share"
const val WORKOUT_HR_CHART_TAG = "workout-hr-chart"
const val WORKOUT_CADENCE_CHART_TAG = "workout-cadence-chart"

/**
 * A list of laps ([laps], numbered from 0): the first [LAPS_SHOWN], then a row ([allText] with the count of this list only)
 * that opens all of them in place. Nothing without laps.
 */
@Composable
private fun LapsCard(w: WorkoutRow, laps: List<io.github.excusemi.pulsesquared.history.WorkoutLapRow>, title: String, allTag: String, miles: Boolean, fastestMark: Boolean,
    @androidx.annotation.PluralsRes allText: Int) {
    if (laps.isEmpty()) return
    var allLaps by androidx.compose.runtime.saveable.rememberSaveable(w.startMs, w.sport, title) { androidx.compose.runtime.mutableStateOf(false) }
    SwCard {
        SectionLabel(title)
        val fastest = if (fastestMark) io.github.excusemi.pulsesquared.history.WorkoutStats.fastestLap(laps) else null
        // A tap on a lap shows its other values under it (one lap at a time); a lap without any is not tappable.
        var open by androidx.compose.runtime.saveable.rememberSaveable(w.startMs, w.sport, title) { androidx.compose.runtime.mutableStateOf(-1) }
        val words = recentWords()
        (if (allLaps) laps else laps.take(LAPS_SHOWN)).forEach { l ->
            val more = WorkoutText.lapMore(l, miles, words)
            Column(Modifier.fillMaxWidth().then(if (more.isEmpty()) Modifier else Modifier.clickable(onClickLabel = stringResource(R.string.activities_lap_details)) {
                open = if (open == l.idx) -1 else l.idx
            }).testTag("workout-lap-${l.idx}")) {
                Row(Modifier.fillMaxWidth()) {
                    Text(if (l.manual) stringResource(R.string.activities_lap_manual, l.idx + 1) else "${l.idx + 1}", style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(0.3f))
                    Text(WorkoutText.lapLine(l, miles, words).let { if (l.idx == fastest) stringResource(R.string.stats_lap_fastest, it) else it }, style = SwType.value, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                if (open == l.idx && more.isNotEmpty()) Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(0.3f))
                    Text(more, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).testTag("workout-lap-more"))
                }
            }
        }
    }
    if (!allLaps && laps.size > LAPS_SHOWN) GroupCard(rows = listOf {
        SwListRow(pluralStringResource(allText, laps.size, laps.size), onClick = { allLaps = true }, modifier = Modifier.testTag(allTag))
    })
}

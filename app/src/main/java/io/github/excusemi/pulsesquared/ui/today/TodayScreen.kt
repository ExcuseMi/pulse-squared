package io.github.excusemi.pulsesquared.ui.today

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryLevel
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.catalog.Hint
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.history.DayHeartRate
import io.github.excusemi.pulsesquared.history.HistorySeries
import io.github.excusemi.pulsesquared.history.NightEvening
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.battery.LowBatteryCard
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.HintLine
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.LoadLine
import io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.ProgressBar
import io.github.excusemi.pulsesquared.ui.design.ProgressRing
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SignalLine
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.StoredLoadLine
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.health.HealthAction
import io.github.excusemi.pulsesquared.ui.health.HealthViewModel
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.ui.health.history.HistoryRange
import io.github.excusemi.pulsesquared.ui.health.history.HistoryViewModel
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsViewModel
import io.github.excusemi.pulsesquared.ui.health.history.text
import io.github.excusemi.pulsesquared.ui.plugins.PluginTodayCard
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.history.HourProfiles
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.stats.CardioLoadRow
import io.github.excusemi.pulsesquared.ui.stats.StepGoalLine
import io.github.excusemi.pulsesquared.ui.stats.TrendsCard
import io.github.excusemi.pulsesquared.ui.time.TimeViewModel
import io.github.excusemi.pulsesquared.utils.AppUnits
import io.github.excusemi.pulsesquared.utils.Distance
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The start screen: a low watch battery first, today's steps and heart rate, the day hour by hour, the last night and workout, then trends. */
@Composable
fun TodayScreen(
    onOpenSleep: () -> Unit,
    onOpenActivities: () -> Unit,
    onOpenCategory: (String) -> Unit = {},
    onOpenDevice: () -> Unit = {},
    /** A plugin's card was tapped: the plugin that gave it, and the card. */
    onOpenPluginCard: (String, PluginCard) -> Unit = { _, _ -> },
    actions: @Composable RowScope.() -> Unit,
    /** Connect on an empty Today: the watches, where one is connected or added. */
    onConnect: () -> Unit = onOpenDevice,
    /** The first run's apps step: the apps that notify the watch. */
    onOpenPhoneNotifications: () -> Unit = {},
    /** The alarm line: the wake-up alarms. */
    onOpenAlarms: () -> Unit = {},
    /** A trend chart: its measure's history. */
    onOpenDetail: (io.github.excusemi.pulsesquared.ui.detail.Measure) -> Unit = {},
    /** The Tide card's tap (a watch with tide): the tide page; null: no Tide card. */
    onOpenTide: (() -> Unit)? = null,
) {
    val health: HealthViewModel = hiltViewModel()
    // Sync now from Watch controls: the same read as the sync button here.
    val syncAsked by io.github.excusemi.pulsesquared.ui.device.SyncNowAsk.asked.collectAsState()
    LaunchedEffect(syncAsked) {
        if (syncAsked) { io.github.excusemi.pulsesquared.ui.device.SyncNowAsk.consumed(); health.onAction(HealthAction.RefreshState) }
    }
    val time: TimeViewModel = hiltViewModel()
    val history: HistoryViewModel = hiltViewModel()
    val workouts: WorkoutsViewModel = hiltViewModel()
    val hs by health.state.collectAsState()
    val ts by time.state.collectAsState()
    val hi by history.ui.collectAsState()
    val wo by workouts.ui.collectAsState()
    val miles by AppUnits.miles.collectAsState()
    val batteries by WatchBattery.byWatch.collectAsState()
    val lastBattery by WatchBattery.now.collectAsState()
    val battery = WatchBattery.shown(batteries, lastBattery)

    LaunchedEffect(Unit) { health.onAction(HealthAction.ScreenOpened) }
    // The age of the heart rate now (and a gap until now) moves on while Today stays open.
    var clock by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(CLOCK_MS)
            clock = LocalDateTime.now()
        }
    }
    val ui = TodayModel.of(hs, ts.batteryLevel.takeIf { !ts.fromStore || it > 0 }, hi.nights, wo.workouts.firstOrNull(), hi.days, hours = hi.recentHours,
        storageRead = hi.loaded && wo.loaded, connected = LocalWatchConnected.current).copy(hrRanges = hi.hrRanges)
    val context = LocalContext.current
    val hints = remember(hs) {
        runCatching {
            val hub = context.appEntry().pluginHub()
            MeasurementHintSource.forCurrentWatch(context, hub)
        }.getOrElse { { _: String -> null } }
    }
    val hrMeasurement = remember(hs) {
        runCatching {
            val hub = context.appEntry().pluginHub()
            MeasurementHintSource.settingsOfCurrentWatch(hub)["hr_measurement"] as? String
        }.getOrNull()
    }
    // Who made the last change of it, from the kept events (none older than the store keeps).
    val hrBy = remember(hs, hrMeasurement) {
        runCatching {
            val hub = context.appEntry().pluginHub()
            SettingChangedBy.of(Events.events.value, io.github.excusemi.pulsesquared.session.ScreenWatch.key(), "hr_measurement", hrMeasurement, hub::isOn)
        }.getOrNull()
    }
    val hrSensor by HrSensor.mode.collectAsState()
    val hrMissed by HrSensor.missed.collectAsState()
    // The cards of the plugins that run (a JS plugin's blocks): read here so their Compose state recomposes this.
    val hub = remember { runCatching { context.appEntry().pluginHub() }.getOrNull() }
    val pluginStates = hub?.runtime?.states?.collectAsState()?.value.orEmpty()
    val pluginCards = TodayModel.pluginCards(hub?.runtime?.ids().orEmpty().filter { pluginStates[it] == PluginState.Active }.map { id ->
        id to runCatching { hub?.runtime?.plugin(id)?.let { p -> p.ui?.todayCards().orEmpty().map { c -> if (p.beta) c.copy(beta = true) else c } }.orEmpty() }.getOrDefault(emptyList())
    })
    // This watch's layout of the cards: read once per watch, each change written at once.
    val layoutWatch = io.github.excusemi.pulsesquared.session.ScreenWatch.key().ifBlank { CurrentWatch.keyOrLast(context) }
    val layoutStore = remember { runCatching { TodayLayoutStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)) }.getOrNull() }
    var layout by remember(layoutWatch) { mutableStateOf(runCatching { layoutStore?.load(layoutWatch) }.getOrNull()) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    TodayContent(
        layout = layout,
        onLayout = { changed ->
            layout = changed
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { if (changed == null) layoutStore?.reset(layoutWatch) else layoutStore?.save(layoutWatch, changed) }
                    .onFailure { timber.log.Timber.w(it, "Today layout not saved for %s", layoutWatch) }
                timber.log.Timber.i("Today layout for %s: %s", layoutWatch, changed?.encode() ?: "standard")
            }
        },
        pluginCards = pluginCards,
        onOpenPluginCard = onOpenPluginCard,
        hints = hints,
        hrMeasurement = hrMeasurement,
        hrBy = hrBy,
        hrSensor = hrSensor,
        hrMissed = hrMissed,
        onOpenSetting = { id -> MeasurementHintSource.categoryOf(id)?.let(onOpenCategory) },
        ui = ui,
        miles = miles,
        onRefresh = { health.onAction(HealthAction.RefreshState) },
        onOpenSleep = onOpenSleep,
        onOpenActivities = onOpenActivities,
        actions = actions,
        battery = remember(battery) { battery?.takeIf { it.watch == CurrentWatch.keyOrLast(context) } },
        onOpenDevice = onOpenDevice,
        onConnect = onConnect,
        firstRun = { FirstRunCard(onOpenProfile = { onOpenCategory(SettingsCatalog.HEALTH.id) }, onOpenApps = onOpenPhoneNotifications, connected = ui.connected) },
        readiness = { io.github.excusemi.pulsesquared.ui.sleep.readinessOf(it) },
        weekInsight = { InsightCards(readiness = false) },
        alarm = todayAlarm(),
        onOpenAlarms = onOpenAlarms,
        // The watch face is a routine: its state and pin live on the watch face page, not on Today.
        face = null,
        onOpenFace = { onOpenCategory(SettingsCatalog.FACES.id) },
        onPinFace = { f -> io.github.excusemi.pulsesquared.watchface.FacePin.pin(context, io.github.excusemi.pulsesquared.watchface.FacePin.end(f, java.time.ZonedDateTime.now())) },
        onUnpinFace = { io.github.excusemi.pulsesquared.watchface.FacePin.unpin(context) },
        now = clock,
        onOpenDetail = onOpenDetail,
        tide = onOpenTide?.let { open -> { io.github.excusemi.pulsesquared.ui.tide.TideTodayCard(open) } },
        bedNow = io.github.excusemi.pulsesquared.ui.sleep.sleepLeftNow(),
    )
}

/** How often Today's clock moves on (the age of the heart rate now is shown in minutes). */
private const val CLOCK_MS = 30_000L

@Composable
fun TodayContent(
    ui: TodayUi,
    miles: Boolean = false,
    today: LocalDate = LocalDate.now(),
    onRefresh: () -> Unit = {},
    onOpenSleep: () -> Unit = {},
    onOpenActivities: () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    hints: (String) -> Hint? = { null },
    onOpenSetting: (String) -> Unit = {},
    /** The watch's hr_measurement as read last ("off", "activities", "always"); null: not read. Explains a gap in the heart rate chart. */
    hrMeasurement: String? = null,
    /** Who made the last change of hrMeasurement, and when; null: not known. */
    hrBy: SettingChangedBy? = null,
    /** Heart rate sensor's choice: in Automatic a gap in the day is meant. */
    hrSensor: HrSensor.Mode? = null,
    /** Automatic: the switch to Always did not land before tonight's night window ([HrSensor.missed]). */
    hrMissed: Boolean = false,
    /** Now, for a gap from the last reading until now. */
    now: LocalDateTime = LocalDateTime.now(),
    /** The watch battery: a card at the top while it must be charged; the top bar shows it otherwise. */
    battery: BatteryNow? = null,
    onOpenDevice: () -> Unit = {},
    /** The plugins' cards ([TodayModel.pluginCards]), under the app's own cards of today. */
    pluginCards: List<TodayPluginCard> = emptyList(),
    onOpenPluginCard: (String, PluginCard) -> Unit = { _, _ -> },
    /** Connect, under the line of an empty Today while the watch is not connected; null: no button. */
    onConnect: (() -> Unit)? = null,
    /** The first run's three steps ([FirstRunCard]), at the top until done or skipped. */
    firstRun: (@Composable () -> Unit)? = null,
    /** The app's readiness of a morning: merged with the watch's recovery into the last night tile's verdict. */
    readiness: @Composable (String) -> io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad = { io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Done(null) },
    /** The week's insight, under More at the bottom. */
    weekInsight: @Composable () -> Unit = {},
    /** The next alarm, a chip beside the title; null: no chip. */
    alarm: TodayAlarm? = null,
    onOpenAlarms: () -> Unit = {},
    /** The watch face, a chip beside the title; null: not read, no chip. */
    face: TodayFace? = null,
    onOpenFace: () -> Unit = {},
    onPinFace: (io.github.excusemi.pulsesquared.watchface.FacePin.For) -> Unit = {},
    onUnpinFace: () -> Unit = {},
    /** A trend chart was tapped: its measure's history. */
    onOpenDetail: (io.github.excusemi.pulsesquared.ui.detail.Measure) -> Unit = {},
    /** The Tide card (a watch with tide): today's highs and lows; null: none. */
    tide: (@Composable () -> Unit)? = null,
    /** In the evening: sleep left if going to bed now; null outside the window. */
    bedNow: io.github.excusemi.pulsesquared.sleepleft.SleepLeftNow? = null,
    /** This watch's layout of the cards ([TodayLayoutStore]); null: the standard one. */
    layout: TodayLayout? = null,
    /** A changed layout (null: back to the standard one); null: no Edit Today. */
    onLayout: ((TodayLayout?) -> Unit)? = null,
    /** Opens in edit mode (a test's picture). */
    editing: Boolean = false,
) {
    var range by remember { mutableStateOf(HistoryRange.WEEK) }
    var edit by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(editing) }
    // The next alarm and the watch face: two small chips beside the title; a tap opens their page.
    val chips: (@Composable (Boolean) -> Unit)? = if (alarm == null && face == null) null else { compact ->
        alarm?.let { AlarmChip(it, onOpenAlarms, compact) }
        face?.let { FaceChip(it, onOpenFace, compact, onPin = onPinFace, onUnpin = onUnpinFace) }
    }
    // The read named as the health view model names it: one operation in the header, not two.
    val reading = stringResource(if (ui.readingLifeLog) R.string.today_reading_lifelog else R.string.today_reading_steps)
    SwScreen(stringResource(R.string.today), refreshing = ui.refreshing, onRefresh = onRefresh, actions = actions, titleTrailing = chips, readingLabel = reading) {
        battery?.takeIf { it.level == BatteryLevel.CRITICAL }
            ?.let { LowBatteryCard(it, onOpenDevice) }
        firstRun?.invoke()
        bedNow?.let { io.github.excusemi.pulsesquared.ui.sleep.BedNowLine(it) }
        val problem = TodayModel.problem(ui.backgroundLine, recentWords(), hour24(), readFailed = ui.readFailed)
        // First use: one card that says what to do, the two cards the first sync fills, and nothing that only says "no data".
        // The stored days are still being read: nothing is known yet, so nothing is shown as a value.
        if (!ui.stored) {
            StoredLoadLine(true)
            return@SwScreen
        }
        val first = ui.nothingYet
        if (first) {
            // Nothing ever read: while the read runs, or while the watch is away, one line says so and no card shows "--".
            val load = Load.of(false, ui.refreshing, ui.connected)
            if (load != Load.Failed) {
                LoadLine(load, notConnected = stringResource(R.string.today_connect))
                if (load == Load.NotConnected && onConnect != null) {
                    SwButton(stringResource(R.string.today_connect_button), onConnect, Modifier.fillMaxWidth().testTag("today-connect"),
                        kind = ButtonKind.FILLED)
                }
                problem?.let { SignalLine(it) }
                return@SwScreen
            }
            FirstSyncCard(problem, ui.refreshing, onRefresh)
        } else problem?.let { SignalLine(it) }
        // A card whose values are read again keeps them under a thin moving line; values not the watch's now are in the stale ink.
        // The usual steps per hour (an average day of the last 30) as ghost bars behind the steps of each hour.
        val usual = remember(ui.hours, today) { HourProfiles.of(ui.hours, today, USUAL_DAYS)?.average }
        // The first sync fills these two: they show as they are, the layout comes once there is more.
        if (first) {
            StepsCard(ui, miles, hints, onOpenSetting, today, reading = ui.refreshing, usual = usual)
            HeartCard(ui, hints, onOpenSetting, historyLine = false, gap = TodayModel.hrGap(hrMeasurement, ui.slots, now, hrSensor?.id), gapBy = hrBy, missed = hrMissed,
                nowMs = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), today = today,
                reading = ui.readingLifeLog)
            return@SwScreen
        }
        // The cards as this watch's layout has them: the order, the hidden ones left out, two half cards side by side.
        val pluginsById = pluginCards.associateBy { TodayCards.plugin(it.plugin, it.card.userPlugin, it.card.id) }
        val available = TodayCards.STANDARD.filter { it != TodayCards.TIDE || tide != null } + pluginsById.keys
        val fullOnly: (String) -> Boolean = { id ->
            id in TodayCards.FULL_ONLY || pluginsById[id]?.card?.blocks?.any { it is io.github.excusemi.pulsesquared.plugin.api.UiBlock.Chart } == true
        }
        val complete = TodayCards.complete(layout, available)
        if (edit && onLayout != null) {
            TodayEditList(complete, available, fullOnly, { todayCardInfo(it, pluginsById) }, onLayout = { onLayout(it) },
                onReset = { onLayout(null) }, onDone = { edit = false })
            return@SwScreen
        }
        // The battery is in the top bar of every tab (and a card above while it must be charged): no tile of its own here.
        // Trends only once a day has a value: charts that say "no data" tell nothing.
        val hasDays = ui.days.any { it.steps != null || it.hrRest != null || it.hrMax != null }
        TodayRows(TodayCards.rows(TodayCards.shown(complete, available), fullOnly), fullOnly) { id, half ->
            when (id) {
                TodayCards.STEPS -> StepsCard(ui, miles, hints, onOpenSetting, today, reading = ui.refreshing, usual = usual)
                TodayCards.HEART -> HeartCard(ui, hints, onOpenSetting, historyLine = true, gap = TodayModel.hrGap(hrMeasurement, ui.slots, now, hrSensor?.id), gapBy = hrBy, missed = hrMissed,
                    nowMs = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), today = today, reading = ui.readingLifeLog)
                TodayCards.NIGHT -> NightTile(ui, today, now, readiness, onOpenSleep, half)
                TodayCards.DAY -> DayCard(ui.activity)
                TodayCards.WORKOUT -> LastWorkoutCard(ui, miles, onOpenActivities, half)
                TodayCards.TIDE -> tide?.invoke()
                TodayCards.TRENDS -> if (hasDays) Column(verticalArrangement = Arrangement.spacedBy(io.github.excusemi.pulsesquared.ui.design.Space.gap)) {
                    SectionLabel(stringResource(R.string.today_trends), Modifier.testTag("today-trends"), action = {
                        Row {
                            HistoryRange.entries.forEach { r -> LabelAction(r.text(), { range = r }, selected = r == range) }
                        }
                    })
                    StepsTrendCard(ui.days, today, range.days) { onOpenDetail(Measure.STEPS) }
                    HeartTrendCard(ui.days, today, range.days, ui.hrRanges) { onOpenDetail(if (it == HeartTrend.CARDIO_LOAD) Measure.CARDIO else Measure.HEART) }
                    ActivityTrendCard(ui.activity, ui.days, today, range.days) { onOpenDetail(Measure.ACTIVITY) }
                    EnergyTrendCard(ui.days, today, range.days, ui.dayline) { onOpenDetail(Measure.ENERGY) }
                    // Distance: a row to its history, so the trends stay short.
                    TrendLinksCard(listOf(Measure.DISTANCE), ui.days, emptyList(), today, range.days, onOpenDetail)
                }
                // The table of the period against the one before, shown as it is.
                TodayCards.TABLE -> MoreSection { if (hasDays) TrendsCard(ui.days, today, range.days, miles) }
                TodayCards.INSIGHT -> weekInsight()
                else -> pluginsById[id]?.let { c -> PluginTodayCard(c.card) { onOpenPluginCard(c.plugin, c.card) } }
            }
        }
        if (onLayout != null) {
            // A quiet row at the end, as the settings rows: the icon its one colored mark, so it never outweighs the cards.
            io.github.excusemi.pulsesquared.ui.design.GroupCard(rows = listOf {
                io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.today_edit), Modifier.testTag("today-edit").searchTarget(TODAY_EDIT_KEY),
                    subtitle = stringResource(R.string.today_edit_sub), icon = Icons.Filled.Tune,
                    iconTint = MaterialTheme.colorScheme.primary, onClick = { edit = true })
            })
        }
    }
}

/** The search key of Edit Today. */
const val TODAY_EDIT_KEY = "today/edit"

/** Last night: its length, the night's one verdict and score; named by its evening when the newest night is older. */
@Composable
private fun NightTile(ui: TodayUi, today: LocalDate, now: LocalDateTime, readiness: @Composable (String) -> io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad, onOpenSleep: () -> Unit, half: Boolean) {
    // The newest night is older than last night (the watch sent none since): the card names it by its evening.
    val olderNight = ui.lastNight?.let { NightEvening.noNightSince(listOf(it), today) }
    val nightTitle = olderNight?.let { stringResource(R.string.today_night_of, it.format(DateText.pattern(androidx.compose.ui.platform.LocalConfiguration.current.locales[0], DateText.WEEKDAY_DAY_MONTH))) }
        ?: stringResource(R.string.today_last_night)
    val nightScore = ui.lastNight?.score?.let { stringResource(R.string.today_score, it) }
    // The night's one verdict (the watch's recovery or the app's readiness), as the Sleep page's recovery card has it.
    // While the readiness is read and the watch gave no status: "Reading last night…" in its place, the line's height kept.
    val verdict = ui.lastNight?.let { n ->
        val load = readiness(n.date)
        val ready = (load as? io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Done)?.result
        io.github.excusemi.pulsesquared.ui.sleep.VerdictModel.of(io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.of(n), ready)
            ?.let { v -> io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.status(v.status)?.let { stringResource(it) } }
            ?: stringResource(R.string.recovery_reading).takeIf { load is io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Loading }
    }
    val nightSub = when {
        // In the morning last night is most likely still on the watch: it sends it once processed, at once when
        // Nightly Recharge is opened there.
        olderNight != null && TodayModel.nightMayWait(now) -> stringResource(R.string.today_last_night_waiting)
        olderNight != null -> listOfNotNull(nightScore, stringResource(R.string.today_last_night_missing)).joinToString(" · ")
        ui.lastNight == null -> stringResource(R.string.today_no_night_yet)
        else -> listOfNotNull(verdict, nightScore).joinToString(" · ").ifEmpty { stringResource(R.string.today_no_night_yet) }
    }
    // The same line as the Sleep tab's last night: better or worse than usual (only for last night itself).
    val vsUsual = ui.lastNightVsUsual?.takeIf { olderNight == null }?.let { io.github.excusemi.pulsesquared.ui.sleep.sleepVsUsualText(it) }
    Tile(nightTitle, TodayModel.hours(ui.lastNight?.totalMin, recentWords()), "", Sw.colors.sleep, nightSub,
        Modifier.fillMaxWidth().testTag("today-night"), onClick = onOpenSleep, extra = vsUsual, lines = if (half) HALF_LINES else 1)
}

/** A half card's text lines before it is cut: the width is half, so a line takes more. */
private const val HALF_LINES = 4

/** The days of the usual steps per hour on the steps chart. */
private const val USUAL_DAYS = 30

/** The card of a watch that has not synced yet: what to do, the sync itself as a button, and why the last one failed. */
@Composable
private fun FirstSyncCard(problem: String?, syncing: Boolean, onSync: () -> Unit) {
    SwCard(Modifier.testTag("today-first-sync")) {
        Text(stringResource(R.string.today_first_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.today_first_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        problem?.let { SignalLine(it) }
        SwButton(stringResource(if (syncing) R.string.reading_from_watch else R.string.read_now), onSync,
            kind = ButtonKind.FILLED, enabled = !syncing)
    }
}

@Composable
internal fun StepsCard(ui: TodayUi, miles: Boolean, hints: (String) -> Hint?, onOpenSetting: (String) -> Unit, today: LocalDate, reading: Boolean = false, usual: List<Float?>? = null) {
    val c = Sw.colors.steps
    SwCard(reading = reading, stale = ui.stale) {
        SectionLabel(stringResource(R.string.steps), dot = c)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val fraction = (ui.steps ?: 0) / ui.goal.toFloat()
            ProgressRing(fraction, c, size = 116.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${(fraction * 100).toInt().coerceAtMost(999)}%", style = SwType.medium, color = MaterialTheme.colorScheme.onSurface)
                    Text(stringResource(R.string.today_of_goal), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Metric(TodayModel.steps(ui.steps), stringResource(R.string.today_unit_steps))
                Text(stringResource(R.string.today_goal, TodayModel.steps(ui.goal)), style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                StatRow(stringResource(R.string.distance), ui.distanceKm?.let { Distance.text(it.toDouble(), miles) } ?: "--")
                StatRow(stringResource(R.string.today_energy), ui.kcal?.let { io.github.excusemi.pulsesquared.utils.Energy.text(it, io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow(), androidx.compose.ui.platform.LocalConfiguration.current.locales[0]) } ?: "--")
                StatRow(stringResource(R.string.today_active), ui.activeMin?.let { "$it min" } ?: "--")
            }
        }
        // Today per hour, with the usual day behind it.
        ui.dayline?.let { DayStepsChart(it, usual, hour24(), onOpenSetting) }
        StepGoalLine(ui.days, today, ui.goal)
        EmptyHints(listOf(stringResource(R.string.steps) to "steps".takeIf { ui.steps == null }, stringResource(R.string.today_energy) to "energy".takeIf { ui.kcal == null && ui.steps != null }), hints, onOpenSetting)
    }
}

/** One [HintLine] per empty value that has a hint; nothing when none has. */
@Composable
private fun EmptyHints(rows: List<Pair<String, String?>>, hints: (String) -> Hint?, onOpenSetting: (String) -> Unit) {
    val shown = rows.mapNotNull { (label, id) -> id?.let(hints)?.let { label to it } }.distinctBy { it.second }
    shown.forEach { (label, hint) -> HintLine(label, hint, onOpenSetting) }
}

/** The age of the heart rate now, in whole minutes ("under 1 min ago", "4 min ago"). */
@Composable
private fun ageMinutesText(ageMs: Long): String {
    val min = (ageMs / 60_000L).coerceAtLeast(0)
    return if (min < 1) stringResource(R.string.today_hr_age_under_min) else stringResource(R.string.today_hr_age_min, min.toInt())
}

@Composable
private fun HeartCard(
    ui: TodayUi, hints: (String) -> Hint?, onOpenSetting: (String) -> Unit, historyLine: Boolean = true, gap: HrGap? = null, gapBy: SettingChangedBy? = null, missed: Boolean = false,
    nowMs: Long = System.currentTimeMillis(),
    today: LocalDate = LocalDate.now(),
    reading: Boolean = false,
) {
    val c = Sw.colors.heart
    SwCard(Modifier.testTag("today-heart"), reading = reading, stale = ui.stale) {
        SectionLabel(stringResource(R.string.today_heart_rate), dot = c)
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Metric(ui.hrNow?.toString() ?: "--", "bpm")
                // The value is the newest 2-minute slot: its age, not "now", when it is known.
                val age = ui.hrNowAtMs?.let { ageMinutesText(nowMs - it) } ?: stringResource(R.string.today_now)
                Text(age, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("today-hr-age"))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MiniStat(stringResource(R.string.today_rest), ui.hrRest)
                MiniStat(stringResource(R.string.today_low), ui.hrMin)
                MiniStat(stringResource(R.string.today_high), ui.hrMax)
            }
        }
        val hrHint = hints("heart_rate").takeIf { ui.hrNow == null && ui.slots.isEmpty() }
        if (hrHint != null) {
            HintLine(null, hrHint, onOpenSetting)
        } else if (ui.slots.size < MIN_CHART_SLOTS) {
            // One value is no curve: the sparkline shows the heart rate from the next read on.
            if (historyLine) EmptyLine(stringResource(R.string.today_hr_history_next_read))
        } else {
            ui.dayline?.let { DayHeartChart(it, hour24()) }
            gap?.let { HrGapLine(it, gapBy) { onOpenSetting(HrSensor.SETTING_ID) } }
        }
        if (missed) Text(stringResource(R.string.hr_sensor_missed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().testTag("today-hr-missed").padding(vertical = 4.dp))
        // The watch's cardio load of the last days, as one row of this card.
        CardioLoadRow(ui.days, today)
    }
}

/**
 * Why the heart rate chart has a gap: one muted line that opens Heart rate sensor; in Automatic that the gaps are meant,
 * else with who made the last change and when where known ([by]), after a shorter reason so it stays within two lines.
 */
@Composable
private fun HrGapLine(gap: HrGap, by: SettingChangedBy?, onOpen: () -> Unit) {
    val text = if (gap == HrGap.AUTO) stringResource(R.string.today_hr_gap_auto)
    else if (by == null) stringResource(if (gap == HrGap.OFF) R.string.today_hr_gap_off else R.string.today_hr_gap_activities)
    else {
        val why = stringResource(if (gap == HrGap.OFF) R.string.today_hr_gap_off_short else R.string.today_hr_gap_activities_short)
        val locale = LocalConfiguration.current.locales[0]
        val day = DateText.pattern(locale, DateText.WEEKDAY_DAY_MONTH)
            .format(Instant.ofEpochMilli(by.atMs).atZone(runCatching { ZoneId.of(by.zone) }.getOrDefault(ZoneId.systemDefault()))).replace(".", "")
        val name = when (by.name) {
            "Wake-up" -> stringResource(R.string.wakeup_title)
            HrSensor.ACTOR -> stringResource(R.string.catalog_set_phone_hr_sensor_title)
            else -> io.github.excusemi.pulsesquared.flavor.Flavor.support.actorLabel(androidx.compose.ui.platform.LocalContext.current, by.name) ?: by.name
        }
        when {
            by.who == SettingChangedBy.Who.WATCH -> stringResource(R.string.today_hr_gap_on_watch, why, day)
            by.who == SettingChangedBy.Who.YOU -> stringResource(R.string.today_hr_gap_by_you, why, day)
            by.pluginOff -> stringResource(R.string.today_hr_gap_by_plugin_off, why, name, day)
            else -> stringResource(R.string.today_hr_gap_by, why, name, day)
        }
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().testTag("today-hr-gap").clickable(onClick = onOpen).padding(vertical = 4.dp),
    )
}

/** The day's heart rate curve needs at least this many readings. */
internal const val MIN_CHART_SLOTS = 2

@Composable
private fun MiniStat(label: String, value: Int?) {
    Column(horizontalAlignment = Alignment.End) {
        Text(value?.toString() ?: "--", style = SwType.value)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Tile(label: String, value: String, unit: String, dot: Color, line: String, modifier: Modifier, onClick: (() -> Unit)? = null, extra: String? = null, lines: Int = 1) {
    SwCard(modifier, onClick = onClick) {
        SectionLabel(label, dot = dot)
        Metric(value, unit, style = SwType.medium)
        extra?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag(io.github.excusemi.pulsesquared.ui.sleep.SLEEP_VS_USUAL_TAG)) }
        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LastWorkoutCard(ui: TodayUi, miles: Boolean, onOpen: () -> Unit, half: Boolean = false) {
    val w = ui.lastWorkout
    SwCard(Modifier.testTag("today-workout"), onClick = onOpen) {
        SectionLabel(stringResource(R.string.today_last_workout))
        if (w == null) {
            EmptyLine(stringResource(R.string.today_no_workout_yet))
        } else {
            val sport = LibraryNames.sport(w.sport, w.sportName)
            val start = WorkoutText.start(w.startMs, ZoneId.systemDefault(), recentWords(), LocalConfiguration.current.locales[0], hour24(), today = java.time.LocalDate.now())
            // Half as wide: the start under the sport, not beside it.
            if (half) {
                Text(sport, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(start, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sport, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(start, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(WorkoutText.line(w, miles, recentWords(), io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow(), androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (half) HALF_LINES else 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "6,420 avg" ([text] with the rounded mean) over the days that have a value; "no data" when none has. */
@Composable
internal fun average(values: List<Float?>, @StringRes text: Int): String {
    val v = values.filterNotNull()
    if (v.isEmpty()) return stringResource(R.string.today_no_data)
    return stringResource(text, NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(Math.round(v.average())))
}

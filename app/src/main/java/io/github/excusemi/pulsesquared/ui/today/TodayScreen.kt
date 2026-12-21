package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryLevel
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.catalog.Hint
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.ui.battery.LowBatteryCard
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.LoadLine
import io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SignalLine
import io.github.excusemi.pulsesquared.ui.design.StoredLoadLine
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.health.HealthAction
import io.github.excusemi.pulsesquared.ui.health.HealthViewModel
import io.github.excusemi.pulsesquared.ui.health.history.HistoryRange
import io.github.excusemi.pulsesquared.ui.health.history.HistoryViewModel
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsViewModel
import io.github.excusemi.pulsesquared.ui.health.history.text
import io.github.excusemi.pulsesquared.ui.plugins.PluginTodayCard
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.history.HourProfiles
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.stats.TrendsCard
import io.github.excusemi.pulsesquared.ui.time.TimeViewModel
import io.github.excusemi.pulsesquared.utils.AppUnits
import io.github.excusemi.pulsesquared.utils.Distance
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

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
    /** Today's notice of a missing permission: the Permissions page. */
    onOpenPermissions: () -> Unit = {},
) {
    val health: HealthViewModel = hiltViewModel()
    io.github.excusemi.pulsesquared.ui.design.WhileShown(health.reads)
    // Sync now from Watch controls: the same read as the sync button here.
    val syncAsked by io.github.excusemi.pulsesquared.ui.device.SyncNowAsk.asked.collectAsState()
    LaunchedEffect(syncAsked) {
        if (syncAsked) { io.github.excusemi.pulsesquared.ui.device.SyncNowAsk.consumed(); health.onAction(HealthAction.RefreshState) }
    }
    val time: TimeViewModel = hiltViewModel()
    io.github.excusemi.pulsesquared.ui.design.WhileShown(time.reads)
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
        storageRead = hi.loaded && wo.loaded, connected = LocalWatchConnected.current, storedSpo2 = hi.recentSpo2).copy(hrRanges = hi.hrRanges)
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
        permissions = { io.github.excusemi.pulsesquared.ui.settings.PermissionsNoticeHost(onOpenPermissions) },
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
    /** The one notice of a permission missing for something that is on ([io.github.excusemi.pulsesquared.ui.settings.PermissionsNotice]); null: none. */
    permissions: (@Composable () -> Unit)? = null,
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
    // The title greets by the time of day (plain "Today" in the small hours), today's date in full under it.
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val greeting = stringResource(when (now.hour) { in 5..11 -> R.string.today_greeting_morning; in 12..17 -> R.string.today_greeting_afternoon; in 18..23 -> R.string.today_greeting_evening; else -> R.string.today })
    val dateLine = today.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.LONG_WEEKDAY_DAY_MONTH))
        .replaceFirstChar { it.titlecase(locale) }
    SwScreen(greeting, refreshing = ui.refreshing, onRefresh = onRefresh, actions = actions, titleTrailing = chips, readingLabel = reading, subtitle = dateLine) {
        battery?.takeIf { it.level == BatteryLevel.CRITICAL }
            ?.let { LowBatteryCard(it, onOpenDevice) }
        permissions?.invoke()
        // Once there are values the setup steps come under the hero, so they do not take the top of the screen.
        val firstRunUnderHero = ui.stored && !ui.nothingYet
        if (!firstRunUnderHero) firstRun?.invoke()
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
        // Breathing only with an exercise of the last 7 days ([io.github.excusemi.pulsesquared.history.BreathingShown.SHOWN_DAYS]).
        val available = TodayCards.STANDARD.filter { (it != TodayCards.TIDE || tide != null) && (it != TodayCards.BREATHING || ui.breathing != null) } + pluginsById.keys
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
        val shown = TodayCards.shown(complete, available)
        // The screen's one big number: today's steps on the hero card at the top, while the Steps card is shown.
        val hero = shown.any { it.id == TodayCards.STEPS } && ui.steps != null
        if (hero) {
            StepsHero(ui, reading = ui.refreshing)
            StepsStatTiles(ui, miles)
        }
        if (firstRunUnderHero) firstRun?.invoke()
        TodayRows(TodayCards.rows(shown, fullOnly), fullOnly) { id, half ->
            when (id) {
                TodayCards.STEPS -> StepsCard(ui, miles, hints, onOpenSetting, today, reading = ui.refreshing, usual = usual, hero = hero)
                TodayCards.HEART -> HeartCard(ui, hints, onOpenSetting, historyLine = true, gap = TodayModel.hrGap(hrMeasurement, ui.slots, now, hrSensor?.id), gapBy = hrBy, missed = hrMissed,
                    nowMs = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), today = today, reading = ui.readingLifeLog)
                TodayCards.BREATHING -> BreathingCard(ui.breathing, today, reading = ui.readingLifeLog)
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
            // A quiet row at the end, as the settings rows: the accent badge its one colored mark, so it never outweighs the cards.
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

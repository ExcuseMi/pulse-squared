package io.github.excusemi.pulsesquared.ui.sleep

import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import java.time.LocalDate
import io.github.excusemi.pulsesquared.i18n.DateText
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.HistorySeries
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.NightEvening
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightHeartRateModel
import io.github.excusemi.pulsesquared.history.HypnogramModel
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.catalog.Hint
import io.github.excusemi.pulsesquared.ui.today.MeasurementHintSource
import io.github.excusemi.pulsesquared.ui.design.LabelAction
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
import io.github.excusemi.pulsesquared.ui.health.history.HistoryRange
import io.github.excusemi.pulsesquared.ui.health.history.HistoryViewModel
import io.github.excusemi.pulsesquared.ui.health.history.text
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import io.github.excusemi.pulsesquared.i18n.ClockText

/** Sleep: last night (time asleep, score, stages) and the nights before. */
@Composable
fun SleepScreen(actions: @Composable RowScope.() -> Unit, onOpenDetail: (io.github.excusemi.pulsesquared.ui.detail.Measure) -> Unit = {}, onOpenCategory: (String) -> Unit = {}) {
    val vm: HistoryViewModel = hiltViewModel()
    val ui by vm.ui.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val hints = remember(ui.nights) {
        runCatching {
            val hub = context.appEntry().pluginHub()
            MeasurementHintSource.forCurrentWatch(context, hub)
        }.getOrElse { { _: String -> null } }
    }
    // Night starts and Night ends of Profile and goals, on their own card here.
    val windowVm: io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModel = hiltViewModel(key = "sleep-window")
    androidx.compose.runtime.LaunchedEffect(Unit) { windowVm.open(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.HEALTH.id) }
    io.github.excusemi.pulsesquared.ui.design.WhileShown(windowVm.reread)
    val window by windowVm.ui.collectAsState()
    // The automatic night window of the opened watch (off by default), with that watch's key: read again when it changed
    // (a tap, a new plan, another watch) and as time passes, so a plan of last night does not stay "tonight".
    val autoStore = remember { io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Store.of(context) }
    var auto by remember { mutableStateOf<Pair<String, AutoWindowUi>?>(null) }
    val autoChanged by io.github.excusemi.pulsesquared.nightwindow.AutoNightWindowRunner.changed.collectAsState()
    val openedWatch by io.github.excusemi.pulsesquared.session.OpenedWatch.address.collectAsState()
    val nowMs = io.github.excusemi.pulsesquared.ui.common.rememberNowMs()
    fun autoNow(watch: String) = AutoWindowUi.of(autoStore, watch, java.time.LocalDateTime.now(), io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(watch) != null)
    androidx.compose.runtime.LaunchedEffect(openedWatch, autoChanged, nowMs) {
        auto = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { io.github.excusemi.pulsesquared.session.ScreenWatch.key() }.getOrDefault("").takeIf { it.isNotBlank() }?.let { it to autoNow(it) }
        }
    }
    // Out of bed after each alarm morning ([io.github.excusemi.pulsesquared.wakeup.OutOfBed]), read again with the nights.
    val outOfBed by androidx.compose.runtime.produceState(emptyList<io.github.excusemi.pulsesquared.wakeup.OutOfBedDay>(), ui.nights) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpStore(context).outOfBed() }.getOrDefault(emptyList()) }
    }
    SleepContent(ui.nights, io.github.excusemi.pulsesquared.ui.common.rememberToday(), actions, hints, heartRate = vm::nightHeart, loading = !ui.loaded, outOfBed = outOfBed,
        sleepWindow = {
            SleepWindowCard(window, auto?.second, onAuto = { on ->
                auto?.let { (watch, was) ->
                    // At once as the store will have it: no plan of before.
                    auto = watch to was.turned(on, java.time.LocalDateTime.now())
                    io.github.excusemi.pulsesquared.nightwindow.AutoNightWindowRunner.turn(context, watch, on)
                }
            }, onChange = windowVm::change)
        },
        readiness = { readinessOf(it) },
        onOpenDetail = onOpenDetail,
        sentToHealthConnect = { n -> io.github.excusemi.pulsesquared.ui.healthconnect.sentNow(context, io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.nightKey(n.date)) },
        bedNow = sleepLeftNow(),
    ) { id -> MeasurementHintSource.categoryOf(id)?.let(onOpenCategory) }
}

@Composable
fun SleepContent(
    nights: List<NightRow>,
    today: LocalDate = LocalDate.now(),
    actions: @Composable RowScope.() -> Unit = {},
    hints: (String) -> Hint? = { null },
    /** The stored heart rate slots around a night (the days it runs over); the card keeps the ones inside the night. */
    heartRate: suspend (NightRow) -> List<HrSlotRow> = { emptyList() },
    /** The stored nights are still being read: said in place of "no night yet". */
    loading: Boolean = false,
    /** Whether the Health Connect plugin wrote the night (its write ledger); false while it is off. */
    sentToHealthConnect: suspend (NightRow) -> Boolean = { false },
    /** The night window settings card ([SleepWindowCard]), at the bottom. */
    sleepWindow: @Composable () -> Unit = {},
    /** The app's readiness of a night's morning ([readinessOf]); merged into the recovery card. */
    readiness: @Composable (NightRow) -> ReadinessLoad = { ReadinessLoad.Done(null) },
    /** The nights' history ([io.github.excusemi.pulsesquared.ui.detail.Measure.SLEEP]), from the Nights card. */
    onOpenDetail: ((io.github.excusemi.pulsesquared.ui.detail.Measure) -> Unit)? = null,
    /** In the evening: sleep left if going to bed now, at the top; null outside the window. */
    bedNow: io.github.excusemi.pulsesquared.sleepleft.SleepLeftNow? = null,
    /** Out of bed after the alarm mornings, newest first: a row on the night's card and the trend. */
    outOfBed: List<io.github.excusemi.pulsesquared.wakeup.OutOfBedDay> = emptyList(),
    /** Now: before 04:00 last night is still the one before; in the morning a night not in yet is on the watch. */
    now: java.time.LocalDateTime = java.time.LocalDateTime.now(),
    onOpenSetting: (String) -> Unit = {},
) {
    var range by remember { mutableStateOf(HistoryRange.WEEK) }
    var opened by remember { mutableStateOf<String?>(null) }
    val sorted = NightEvening.newestFirst(nights)
    // The watch sent no night ending today: said above the card, which then names the older night by its date.
    val since = NightEvening.noNightSince(nights, TodayModel.nightDay(today, now))
    val onWatch = TodayModel.lastNightState(sorted.firstOrNull(), today, now) == io.github.excusemi.pulsesquared.ui.today.LastNightState.ON_WATCH
    val shown = sorted.firstOrNull { it.date == opened } ?: sorted.firstOrNull()
    // A night picked in the history or the compare card shows at the top: the page goes back up to it.
    val scroll = androidx.compose.foundation.rememberScrollState()
    var picks by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(picks) { if (picks > 0) scroll.animateScrollTo(0) }
    val open = { date: String? -> opened = date; picks++ }
    // A night tapped in the timeline: opened as one picked here, once it is in the list.
    val asked by io.github.excusemi.pulsesquared.ui.today.TimelineOpen.night.collectAsState()
    androidx.compose.runtime.LaunchedEffect(asked, nights) {
        val date = asked ?: return@LaunchedEffect
        if (date == io.github.excusemi.pulsesquared.ui.today.TimelineOpen.NEWEST) {
            io.github.excusemi.pulsesquared.ui.today.TimelineOpen.night.value = null
            open(null)
            return@LaunchedEffect
        }
        if (nights.none { it.date == date }) return@LaunchedEffect
        io.github.excusemi.pulsesquared.ui.today.TimelineOpen.night.value = null
        open(date)
    }
    SwScreen(stringResource(R.string.sleep_title), actions = actions, scrollState = scroll, refreshing = loading, readingLabel = stringResource(R.string.load_loading_nights)) {
        bedNow?.let { BedNowLine(it) }
        if (shown == null && loading) {
            io.github.excusemi.pulsesquared.ui.design.StoredLoadLine(true)
            return@SwScreen
        }
        if (shown == null) {
            // The line says what to do; no "How?" that only repeats it.
            io.github.excusemi.pulsesquared.ui.design.EmptyCard(androidx.compose.material.icons.Icons.Filled.Bedtime, stringResource(R.string.sleep_no_night_yet), tint = Sw.colors.sleep)
            // The sleep recording hours and the usual times are set here also before the first night.
            sleepWindow()
            return@SwScreen
        }
        if (since != null) SwCard(Modifier.testTag("sleep-no-night-since")) {
            // In the morning last night is most likely still on the watch: said as last night, with what to do.
            if (onWatch) {
                SectionLabel(stringResource(R.string.sleep_last_night), dot = Sw.colors.sleep)
                LastNightNotIn(onWatch = true)
            } else EmptyLine(stringResource(R.string.sleep_no_night_since, since.format(DateText.pattern(androidx.compose.ui.platform.LocalConfiguration.current.locales[0], DateText.WEEKDAY_DAY_MONTH))))
            // What a night takes and when it can come: general, not why this one is not here.
            Text(stringResource(R.string.sleep_no_night_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("sleep-no-night-help"))
            Text(stringResource(R.string.sleep_older_nights_below), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // An older night (and its recovery and advice) only shows at the top when picked in the history below:
        // with no night ending today, the top shows no old report as if it were today's.
        val picked = opened != null && shown.date == opened
        if (since == null || picked) {
            val isLast = !picked && since == null
            NightCard(shown, isLast = isLast, heartRate = heartRate,
                picked = if (picked) Picked(backToLast = since == null) { opened = null } else null, sent = sentToHealthConnect,
                vsUsual = if (isLast) remember(nights, shown) { io.github.excusemi.pulsesquared.history.SleepVsUsual.of(nights, shown) } else null,
                outOfBed = outOfBedOn(outOfBed, shown.date))
            RecoveryCard(shown, isLast = shown == sorted.first() && runCatching { java.time.LocalDate.parse(shown.date) }.getOrNull() == today, readiness = readiness(shown))
        }
        SectionLabel(stringResource(R.string.sleep_history), action = { Row { HistoryRange.entries.forEach { r -> LabelAction(r.text(), { range = r }, r == range) } } })
        // One card of the nights: a bar per night, its time asleep and score; a tap shows that night at the top.
        SleepCompareCard(nights, today, range.days, opened = shown.date, cap = if (range == HistoryRange.MONTH) MONTH_ROWS else null,
            onOpenHistory = onOpenDetail?.let { { it(io.github.excusemi.pulsesquared.ui.detail.Measure.SLEEP) } }) { open(it) }
        // The heart rate variability of the period's nights against the usual.
        HrvTrendCard(nights, today, range.days)
        // The sleep score and the night values (heart rate, breathing, nervous system) per night.
        SleepScoreTrendCard(nights, today, range.days, onOpenDetail?.let { { it(io.github.excusemi.pulsesquared.ui.detail.Measure.SLEEP_SCORE) } })
        NightValuesTrendCard(nights, today, range.days, onOpen = onOpenDetail)
        // Minutes from the alarm to out of bed over the last alarm mornings (not the range: mornings, not days).
        OutOfBedTrendCard(outOfBed)
        // The averages of the period (time asleep, score) and the usual times.
        io.github.excusemi.pulsesquared.ui.stats.SleepRhythmCard(nights, today, range.days)
        sleepWindow()
    }
}

/** The rows of the nights card for a month before "Show all". */
private const val MONTH_ROWS = 10

/**
 * Last night is not in yet: where it is (still on the watch, or not received) in ink, and on the watch the one thing
 * to do, in full. Today's sleep card and the Sleep page say it alike.
 */
@Composable
internal fun LastNightNotIn(onWatch: Boolean) {
    Text(stringResource(if (onWatch) R.string.sleep_night_on_watch else R.string.sleep_night_not_received), style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("last-night-not-in"))
    if (onWatch) Text(stringResource(R.string.sleep_night_open_on_watch), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A night picked in the history: [backToLast] names the way back "last night" (else "newest night"), [onBack] goes there. */
internal class Picked(val backToLast: Boolean, val onBack: () -> Unit)

/**
 * A night: its hours, score and span on the hero card, its stages and heart rate on the card below (none without either).
 * [recoveryBelow]: a [RecoveryCard] of the night follows, which has the averages that have a usual value; else they are here.
 */
@Composable
internal fun NightCard(n: NightRow, isLast: Boolean, heartRate: suspend (NightRow) -> List<HrSlotRow>, picked: Picked? = null, sent: suspend (NightRow) -> Boolean = { false },
    vsUsual: io.github.excusemi.pulsesquared.history.SleepVsUsual? = null, outOfBed: io.github.excusemi.pulsesquared.wakeup.OutOfBedDay? = null,
    recoveryBelow: Boolean = true) {
    // The page's one big number: the time asleep on the hero card, the score beside it; the night's chart on the card below.
    io.github.excusemi.pulsesquared.ui.design.SwHeroCard(Modifier.testTag("sleep-hero")) { inks ->
        if (picked != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.sleep_picked_night, dayName(n)), style = MaterialTheme.typography.titleSmall, color = inks.text, modifier = Modifier.weight(1f).testTag("sleep-picked"))
            Text(stringResource(if (picked.backToLast) R.string.sleep_back_to_last else R.string.sleep_picked_close), style = MaterialTheme.typography.labelLarge, color = inks.number,
                modifier = Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = picked.onBack).padding(horizontal = 8.dp, vertical = 4.dp))
        }
        else io.github.excusemi.pulsesquared.ui.design.HeroLabel(if (isLast) stringResource(R.string.sleep_last_night) else dayName(n), androidx.compose.material.icons.Icons.Filled.Bedtime, inks)
        // The score goes under the hours where both do not fit (a large font), so neither is cut.
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.Bottom) {
            // The watch's own time asleep, named: the night's span below is longer by the time awake in it.
            Column(Modifier.padding(end = 12.dp)) {
                io.github.excusemi.pulsesquared.ui.design.WholeNumber(TodayModel.hours(n.totalMin, recentWords()), SwType.hero, inks.number, modifier = Modifier.testTag("sleep-hero-hours"))
                Text(stringResource(R.string.sleep_asleep_label), style = MaterialTheme.typography.labelMedium, color = inks.text, modifier = Modifier.padding(top = 4.dp))
            }
            // The score with its scale; a tap says what it means.
            n.score?.let {
                var explain by remember { mutableStateOf(false) }
                Column(Modifier.clip(MaterialTheme.shapes.small).clickable(onClickLabel = stringResource(R.string.sleep_score_what_title)) { explain = true }.testTag("sleep-score"),
                    horizontalAlignment = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) Alignment.Start else Alignment.End) {
                    Text("$it", style = SwType.big, color = inks.text)
                    Text(stringResource(R.string.sleep_score_label), style = MaterialTheme.typography.labelMedium, color = inks.text, modifier = Modifier.padding(top = 4.dp))
                }
                if (explain) io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.sleep_score_what_title), { explain = false },
                    confirm = stringResource(R.string.ok), onConfirm = { explain = false }) { Text(stringResource(R.string.sleep_score_what), style = MaterialTheme.typography.bodyMedium) }
            }
        }
        // Last night against your usual of the nights before (nothing with too few nights).
        vsUsual?.let { Text(sleepVsUsualText(it), style = MaterialTheme.typography.bodyMedium, color = inks.text, modifier = Modifier.padding(top = 4.dp).testTag(SLEEP_VS_USUAL_TAG)) }
        // From falling asleep to waking up, as the watch gives them, and how long that is.
        if (n.fellAsleep != null) Text(nightSpan(n.fellAsleep, n.wokeUp, n.inBedMinutes()), style = SwType.value, color = inks.text,
            modifier = Modifier.testTag("sleep-span"))
    }
    val hypno = HypnogramModel.of(n)
    val totals = listOf("deep" to n.deepMin, "light" to n.lightMin, "rem" to n.remMin, "awake" to n.awakeAllMin()).filter { it.second != null }
    val inHc by androidx.compose.runtime.produceState(false, n) { value = sent(n) }
    // The watch's one value for the night of each: an average. With its usual value the recovery card under this one shows it: not twice.
    val recovery = if (recoveryBelow) RecoveryModel.of(n) else null
    val heart = n.hr.takeIf { recovery?.heartUsual == null }
    val breathing = n.breathing.takeIf { recovery?.breathingUsual == null }
    // Never an empty card under a night without its stages: only for what it really shows.
    if (hypno != null || totals.isNotEmpty() || heart != null || breathing != null || outOfBed != null || inHc) SwCard(Modifier.testTag("sleep-night-parts")) {
        // That morning's alarm: when you were out of bed.
        outOfBed?.let { OutOfBedLine(it) }
        val slots by androidx.compose.runtime.produceState(emptyList<HrSlotRow>(), n) { value = heartRate(n) }
        val hr = hypno?.let { remember(hypno, slots) { NightHeartRateModel.of(hypno.start, hypno.endMin, slots, hypno.startAt) } }
        if (hypno != null) SleepHypnogram(hypno, hr, averageBpm = n.hr)
        else totals.forEach { (st, m) -> StatRow(stageName(st), "$m min", stageColor(st)) }
        // The heart rate's average sits in the chart's label when the chart draws the line.
        if (hr == null) heart?.let { StatRow(stringResource(R.string.sleep_heart_average), "$it bpm", Sw.colors.heart) }
        breathing?.let { StatRow(stringResource(R.string.sleep_breathing_average), "%.1f /min".format(LocalConfiguration.current.locales[0], it)) }
        // The night's recovery (status, nervous system, usual values, tips) is the card under this one.
        io.github.excusemi.pulsesquared.ui.healthconnect.SentNote(inHc)
    }
}

private fun clock(iso: String) = iso.substringAfter('T').take(5)

/** "23:10 to 07:05"; "?" for a wake-up time that is not known. */
@Composable
private fun fromTo(fellAsleep: String, wokeUp: String?): String = io.github.excusemi.pulsesquared.i18n.hour24().let { h -> stringResource(R.string.sleep_from_to, ClockText.time(clock(fellAsleep), h), wokeUp?.let { ClockText.time(clock(it), h) } ?: "?") }

/** "Night 03:04 to 08:59 (5 h 55)"; without a wake-up time only the start. [minutes]: time passed ([NightRow.inBedMinutes]). */
@Composable
private fun nightSpan(fellAsleep: String, wokeUp: String?, minutes: Int?): String {
    val span = fromTo(fellAsleep, wokeUp)
    return minutes?.takeIf { it > 0 }?.let { stringResource(R.string.sleep_night_span, span, TodayModel.hours(it, recentWords())) }
        ?: stringResource(R.string.sleep_night_span_open, span)
}

/** "Fri 27 Nov": the night's evening ([NightEvening]). */
@androidx.compose.runtime.Composable
private fun dayName(n: NightRow): String =
    NightEvening.of(n)?.format(DateText.pattern(androidx.compose.ui.platform.LocalConfiguration.current.locales[0], DateText.WEEKDAY_DAY_MONTH)) ?: n.date

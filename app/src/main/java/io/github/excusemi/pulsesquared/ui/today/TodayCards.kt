package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.Icons
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.catalog.Hint
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.HintLine
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.ProgressRing
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SignalLine
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwHeroCard
import io.github.excusemi.pulsesquared.ui.design.HeroProgress
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.Schedule
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.health.history.text
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.ui.stats.CardioLoadRow
import io.github.excusemi.pulsesquared.ui.stats.StepGoalLine
import io.github.excusemi.pulsesquared.utils.Distance
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText

/**
 * Last night: its length, the night's one verdict and score. When last night is not in yet, the card is still last
 * night, with where it is (on the watch, or not received) and what to do; the older night stays on the Sleep page. Of an
 * earlier day ([past]): the night that ended that morning.
 */
@Composable
internal fun NightTile(ui: TodayUi, today: LocalDate, now: LocalDateTime, readiness: @Composable (NightRow) -> io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad, onOpenSleep: (() -> Unit)?, past: Boolean = false) {
    val title = stringResource(if (past) R.string.sleep_title else R.string.today_last_night)
    val none = stringResource(if (past) R.string.today_nothing_read_for_day else R.string.today_no_night_yet)
    val state = TodayModel.lastNightState(ui.lastNight, today, now)
    if (state == LastNightState.ON_WATCH || state == LastNightState.NOT_RECEIVED) {
        SwCard(Modifier.fillMaxWidth().testTag("today-night"), onClick = onOpenSleep) {
            SectionLabel(title, dot = Sw.colors.sleep, icon = Icons.Filled.Bedtime)
            io.github.excusemi.pulsesquared.ui.sleep.LastNightNotIn(onWatch = state == LastNightState.ON_WATCH)
        }
        return
    }
    val nightScore = ui.lastNight?.score?.let { stringResource(R.string.today_score, it) }
    // The night's one verdict (the watch's recovery or the app's readiness), as the Sleep page's recovery card has it.
    // While the readiness is read and the watch gave no status: "Reading last night..." in its place, the line's height kept.
    val verdict = ui.lastNight?.let { n ->
        val load = readiness(n)
        val ready = (load as? io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Done)?.result
        io.github.excusemi.pulsesquared.ui.sleep.VerdictModel.of(io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.of(n), ready)
            ?.let { v -> io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.status(v.status)?.let { stringResource(it) } }
            ?: stringResource(R.string.recovery_reading).takeIf { load is io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Loading }
    }
    val nightSub = if (ui.lastNight == null) none
        else listOfNotNull(verdict, nightScore).joinToString(" · ").ifEmpty { none }
    // The same line as the Sleep tab's last night: better or worse than usual.
    val vsUsual = ui.lastNightVsUsual?.let { io.github.excusemi.pulsesquared.ui.sleep.sleepVsUsualText(it) }
    Tile(title, TodayModel.hours(ui.lastNight?.totalMin, recentWords()), "", Sw.colors.sleep, nightSub,
        Modifier.fillMaxWidth().testTag("today-night"), onClick = onOpenSleep, extra = vsUsual)
}

/** The days of the usual steps per hour on the steps chart. */
internal const val USUAL_DAYS = 30

/** The card of a watch that has not synced yet: what to do, the sync itself as a button, and why the last one failed. */
@Composable
internal fun FirstSyncCard(problem: String?, syncing: Boolean, onSync: () -> Unit) {
    SwCard(Modifier.testTag("today-first-sync")) {
        Text(stringResource(R.string.today_first_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.today_first_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        problem?.let { SignalLine(it) }
        SwButton(stringResource(if (syncing) R.string.reading_from_watch else R.string.read_now), onSync,
            kind = ButtonKind.FILLED, enabled = !syncing)
    }
}

@Composable
internal fun StepsCard(ui: TodayUi, miles: Boolean, hints: (String) -> Hint?, onOpenSetting: ((String) -> Unit)?, today: LocalDate, reading: Boolean = false, usual: List<Float?>? = null,
    /** The steps and the goal are in the [StepsHero] above: this card keeps the distance, energy, active time and the day. */
    hero: Boolean = false,
    /** [today] is an earlier day; [counted]: the day the goal's days in a row are counted to. */
    past: Boolean = false, counted: LocalDate = today,
    /** Under the [hero]: the distance, energy and active time that are stored, for a place without cards of their own. */
    stats: Boolean = false) {
    val c = Sw.colors.steps
    SwCard(reading = reading, stale = ui.stale) {
        SectionLabel(stringResource(R.string.steps), dot = c, icon = Icons.AutoMirrored.Filled.DirectionsWalk)
        // With the hero the distance, energy and active time are cards of their own: this card is the day per hour.
        if (!hero) Row(verticalAlignment = Alignment.CenterVertically) {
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
                StepsStats(ui, miles)
            }
        }
        if (hero && stats) StepsStats(ui, miles, missing = false)
        // Today per hour, with the usual day behind it.
        // An earlier day without steps is empty: its usual steps alone would look like a day.
        if (past && ui.dayline?.hasSteps != true) EmptyLine(stringResource(R.string.today_nothing_read_for_day))
        else ui.dayline?.let { androidx.compose.runtime.key(today) { DayStepsChart(it, usual, hour24(), onOpenSetting) } }
        StepGoalLine(ui.days, counted, ui.goalNow ?: ui.goal)
        EmptyHints(listOf(stringResource(R.string.steps) to "steps".takeIf { ui.steps == null }, stringResource(R.string.today_energy) to "energy".takeIf { ui.kcal == null && ui.steps != null }), hints, onOpenSetting ?: {})
    }
}

/** Distance, energy and active time of today, one row each; one without a value reads "--", or is left out without [missing]. */
@Composable
private fun StepsStats(ui: TodayUi, miles: Boolean, missing: Boolean = true) {
    if (missing || ui.distanceKm != null) StatRow(stringResource(R.string.distance), ui.distanceKm?.let { Distance.text(it.toDouble(), miles) } ?: "--")
    if (missing || ui.kcal != null) StatRow(stringResource(R.string.today_energy), ui.kcal?.let { io.github.excusemi.pulsesquared.utils.Energy.text(it, io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow(), androidx.compose.ui.platform.LocalConfiguration.current.locales[0]) } ?: "--")
    if (missing || ui.activeMin != null) StatRow(stringResource(R.string.today_active), ui.activeMin?.let { "$it min" } ?: "--")
}

/**
 * Today's one big number at the top: the steps of today on the accent hero card, a bar to the step goal and
 * "48% of your 8,000 step goal". Steps kept from an earlier read carry the small clock beside the number.
 */
@Composable
internal fun StepsHero(ui: TodayUi, reading: Boolean = false, past: Boolean = false, onOpen: (() -> Unit)? = null) {
    val steps = ui.steps ?: return
    val goal = ui.goal.coerceAtLeast(1)
    val percent = (steps.toLong() * 100 / goal).toInt().coerceAtMost(999)
    SwHeroCard(Modifier.testTag("today-hero"), reading = reading, onClick = onOpen) { inks ->
        io.github.excusemi.pulsesquared.ui.design.HeroLabel(stringResource(if (past) R.string.steps else R.string.today_hero_steps), androidx.compose.material.icons.Icons.AutoMirrored.Filled.DirectionsWalk, inks)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(TodayModel.steps(steps), style = SwType.hero, color = inks.number, maxLines = 1, modifier = Modifier.testTag("today-hero-steps"))
            if (ui.stale) {
                Spacer(Modifier.width(8.dp))
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Schedule, contentDescription = stringResource(R.string.stale_mark),
                    tint = inks.text, modifier = Modifier.size(18.dp).testTag("stale-mark"))
            }
        }
        HeroProgress(steps / goal.toFloat(), inks, Modifier.padding(top = 6.dp, bottom = 2.dp))
        Text(stringResource(R.string.today_hero_goal, percent, TodayModel.steps(goal)), style = MaterialTheme.typography.bodyMedium, color = inks.text)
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
internal fun ageMinutesText(ageMs: Long): String {
    val min = (ageMs / 60_000L).coerceAtLeast(0)
    return if (min < 1) stringResource(R.string.today_hr_age_under_min) else stringResource(R.string.today_hr_age_min, min.toInt())
}

/** The time of day of a heart rate ("at 14:32"), as the home screen widget has it. */
@Composable
private fun heartTimeText(atMs: Long): String = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()).let {
    stringResource(R.string.widget_heart_at, io.github.excusemi.pulsesquared.i18n.ClockText.time(it.hour, it.minute, hour24(), LocalConfiguration.current.locales[0]))
}

@Composable
internal fun HeartCard(
    ui: TodayUi, hints: (String) -> Hint?, onOpenSetting: (String) -> Unit, historyLine: Boolean = true, gap: HrGap? = null, gapBy: SettingChangedBy? = null,
    nowMs: Long = System.currentTimeMillis(),
    today: LocalDate = LocalDate.now(),
    reading: Boolean = false,
    /** Now by the wall clock, for the day's chart. */
    now: LocalDateTime = LocalDateTime.now(),
    /** The heart rate's own page; null: the card opens nothing. */
    onOpen: (() -> Unit)? = null,
    /** The range it opens with (a test's picture). */
    initial: HeartRange = HeartRange.TODAY,
    /** The cardio load and the blood oxygen as rows of this card: while they have no card of their own on the page. */
    cardio: Boolean = true,
    oxygen: Boolean = true,
    /** [today] is an earlier day: its resting heart rate in place of the one now, and no line of now in its chart. */
    past: Boolean = false,
    /** The heart rate with its time of day in place of its age, and the lowest and highest with theirs where a reading has them; a small value that is missing is left out. */
    clockTime: Boolean = false,
) {
    val c = Sw.colors.heart
    var range by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(initial) }
    SwCard(Modifier.testTag("today-heart"), onClick = onOpen, reading = reading, stale = ui.stale) {
        SectionLabel(stringResource(R.string.today_heart_rate), dot = c, icon = Icons.Filled.Favorite, action = if (onOpen == null) null else { { OpenHint() } })
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth()) {
            HeartRange.entries.forEach { r -> io.github.excusemi.pulsesquared.ui.design.LabelAction(stringResource(if (past && r == HeartRange.TODAY) R.string.today_this_day else r.label), { range = r }, selected = r == range) }
        }
        if (range == HeartRange.TODAY) HeartToday(ui, hints, onOpenSetting, historyLine, gap, gapBy, nowMs, today, now, past, clockTime)
        else HeartPeriod(ui, range.period!!, today)
        // The watch's cardio load of the last days, as one row of this card.
        if (cardio) CardioLoadRow(io.github.excusemi.pulsesquared.ui.stats.cardioDays(ui.days, today, past), today)
        // The newest blood oxygen reading of the last 24 hours, as one row of this card.
        if (oxygen) io.github.excusemi.pulsesquared.ui.stats.BloodOxygenRow(ui.spo2, today)
    }
}

/** What the heart rate card shows: today in full detail, or a period per day as its page has it. */
enum class HeartRange(@StringRes val label: Int, val period: io.github.excusemi.pulsesquared.ui.detail.DetailRange?) {
    TODAY(R.string.today, null),
    WEEK(R.string.today_range_week, io.github.excusemi.pulsesquared.ui.detail.DetailRange.WEEK),
    MONTH(R.string.today_range_month, io.github.excusemi.pulsesquared.ui.detail.DetailRange.MONTH),
    YEAR(R.string.detail_range_year, io.github.excusemi.pulsesquared.ui.detail.DetailRange.YEAR),
}

/** A small value of the heart rate card, with the minute of the day it is of where that is shown. */
private data class HeartStat(val label: String, val value: Int?, val minute: Int? = null)

/** The big value and the small ones beside it; under it where they have no room (a large font size). */
@Composable
private fun HeartNumbers(big: @Composable () -> Unit, stats: List<HeartStat>) {
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.Bottom) {
        big()
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            stats.forEach { MiniStat(it) }
        }
    }
}

/** The last [period] days: the resting heart rate and each day's lowest to highest, the same values as the heart rate's page. */
@Composable
private fun HeartPeriod(ui: TodayUi, period: io.github.excusemi.pulsesquared.ui.detail.DetailRange, today: LocalDate) {
    val n = period.days
    val p = io.github.excusemi.pulsesquared.ui.detail.DetailPeriod.of(period, today)
    val measure = io.github.excusemi.pulsesquared.ui.detail.Measure.HEART
    val rest = remember(ui.days, p) { io.github.excusemi.pulsesquared.ui.detail.DetailModel.values(measure, ui.days, emptyList(), p) }
    val average = remember(ui.days, p) { io.github.excusemi.pulsesquared.ui.detail.DetailModel.average(measure, ui.days, emptyList(), p, today) }
    val (low, high) = remember(ui.hrRanges, p) { heartBand(ui.hrRanges, today, n) }
    HeartNumbers({
        Column {
            Metric(average?.let { Math.round(it).toString() } ?: "--", "bpm")
            Text(stringResource(R.string.today_hr_rest_average), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, listOf(HeartStat(stringResource(R.string.today_low), low.filterNotNull().minOrNull()?.toInt()), HeartStat(stringResource(R.string.today_high), high.filterNotNull().maxOrNull()?.toInt())))
    if (rest.all { it.value == null } && high.all { it == null }) {
        EmptyLine(stringResource(R.string.today_hr_period_empty))
        return
    }
    val grid = MaterialTheme.colorScheme.outline
    val labels = io.github.excusemi.pulsesquared.ui.health.history.ChartLabels.days(today, n, LocalConfiguration.current.locales[0],
        every = io.github.excusemi.pulsesquared.ui.detail.DetailModel.labelEvery(n))
    io.github.excusemi.pulsesquared.ui.health.history.HistoryChart(
        listOf(io.github.excusemi.pulsesquared.ui.health.history.ChartSeries(rest.map { it.value }, Sw.colors.heart)),
        io.github.excusemi.pulsesquared.ui.health.history.ChartKind.LINES, io.github.excusemi.pulsesquared.ui.health.history.ChartAxes("bpm", labels),
        Modifier.testTag("today-heart-period"), grid = grid, gapColor = grid, dots = n <= 31,
        bands = listOf(io.github.excusemi.pulsesquared.ui.health.history.ChartBand(low, high, heartBandColor())))
    if (high.any { it != null }) Text(stringResource(R.string.today_hr_band_legend), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun HeartToday(ui: TodayUi, hints: (String) -> Hint?, onOpenSetting: (String) -> Unit, historyLine: Boolean, gap: HrGap?, gapBy: SettingChangedBy?,
    nowMs: Long, today: LocalDate, now: LocalDateTime, past: Boolean, clockTime: Boolean) {
        // Last night's, as the Sleep page's recovery card has it.
        val hrv = ui.lastNight?.takeIf { TodayModel.lastNightState(it, today, now) == LastNightState.READ }
            ?.let { io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.of(it)?.hrv }
        // When the lowest and the highest were: only where a reading of the day has that very value.
        val ofDay = if (clockTime) ui.slots.filter { it.time.toLocalDate() == today && !it.time.isAfter(now) } else emptyList()
        fun minute(slot: org.avmedia.gshockapi.model.HeartRateSlot?, bpm: Int?) = slot?.takeIf { it.bpm == bpm }?.time?.let { it.hour * 60 + it.minute }
        val lowAt = remember(ofDay, ui.hrMin) { minute(io.github.excusemi.pulsesquared.history.HourlyHeart.steadyLowest(ofDay), ui.hrMin) }
        val highAt = remember(ofDay, ui.hrMax) { minute(io.github.excusemi.pulsesquared.history.DayHeartRate.highest(ofDay), ui.hrMax) }
        HeartNumbers({
            if (past) Column {
                Metric(ui.hrRest?.toString() ?: "--", "bpm")
                Text(stringResource(R.string.resting_heart_rate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else Column {
                Metric(ui.hrNow?.toString() ?: "--", "bpm")
                // The value is the newest 2-minute slot: its age, not "now", when it is known.
                // No value: no age line ("--" with "now" under it said nothing true).
                val age = ui.hrNowAtMs?.let { if (clockTime) heartTimeText(it) else ageMinutesText(nowMs - it) } ?: if (ui.hrNow != null) stringResource(R.string.today_now) else ""
                if (age.isNotEmpty()) Text(age, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("today-hr-age"))
            }
        }, listOfNotNull(HeartStat(stringResource(R.string.today_rest), ui.hrRest).takeIf { !past }, HeartStat(stringResource(R.string.today_low), ui.hrMin, lowAt),
            HeartStat(stringResource(R.string.today_high), ui.hrMax, highAt), hrv?.let { HeartStat(stringResource(R.string.today_hrv), it) }).filter { !clockTime || it.value != null })
        val hrHint = hints("heart_rate").takeIf { ui.hrNow == null && ui.slots.isEmpty() }
        if (hrHint != null) {
            HintLine(null, hrHint, onOpenSetting)
        } else {
            val day = remember(ui.slots, today, now) { HeartDay.of(ui.slots, today, now) }
            // One value is no curve: the chart shows from the next read on.
            if (day != null && ui.slots.size >= MIN_CHART_SLOTS) androidx.compose.runtime.key(today) { HeartDayChart(day, if (past) null else now.hour * 60 + now.minute, ui.hrMin, ui.hrMax, hour24()) }
            else if (past) EmptyLine(stringResource(R.string.today_nothing_read_for_day))
            else if (historyLine && gap == null) EmptyLine(stringResource(R.string.today_hr_history_next_read))
            if (ui.slots.size >= MIN_CHART_SLOTS || day == null) gap?.let { HrGapLine(it, gapBy) { onOpenSetting(HrSensor.SETTING_ID) } }
        }
}

/**
 * Why the heart rate chart has a gap: one muted line that opens Heart rate sensor,
 * with who made the last change and when where known ([by]), after a shorter reason so it stays within two lines.
 */
@Composable
private fun HrGapLine(gap: HrGap, by: SettingChangedBy?, onOpen: () -> Unit) {
    val text = if (by == null) stringResource(if (gap == HrGap.OFF) R.string.today_hr_gap_off else R.string.today_hr_gap_activities)
    else {
        val why = stringResource(if (gap == HrGap.OFF) R.string.today_hr_gap_off_short else R.string.today_hr_gap_activities_short)
        val locale = LocalConfiguration.current.locales[0]
        val day = DateText.pattern(locale, DateText.WEEKDAY_DAY_MONTH)
            .format(Instant.ofEpochMilli(by.atMs).atZone(runCatching { ZoneId.of(by.zone) }.getOrDefault(ZoneId.systemDefault()))).let(DateText::noDots)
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
private fun MiniStat(s: HeartStat) {
    Column(horizontalAlignment = Alignment.End) {
        Text(s.value?.toString() ?: "--", style = SwType.value)
        Text(s.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.minute?.let { Text(io.github.excusemi.pulsesquared.i18n.ClockText.time(it / 60, it % 60, hour24(), LocalConfiguration.current.locales[0]), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Tile(label: String, value: String, unit: String, dot: Color, line: String, modifier: Modifier, onClick: (() -> Unit)? = null, extra: String? = null) {
    SwCard(modifier, onClick = onClick) {
        SectionLabel(label, dot = dot)
        Metric(value, unit, style = SwType.medium)
        extra?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag(io.github.excusemi.pulsesquared.ui.sleep.SLEEP_VS_USUAL_TAG)) }
        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun LastWorkoutCard(ui: TodayUi, miles: Boolean, onOpen: () -> Unit) {
    val w = ui.lastWorkout
    SwCard(Modifier.testTag("today-workout"), onClick = onOpen) {
        SectionLabel(stringResource(R.string.today_last_workout), icon = Icons.Filled.FitnessCenter)
        if (w == null) {
            EmptyLine(stringResource(R.string.today_no_workout_yet))
        } else {
            val sport = LibraryNames.sport(w.sport, w.sportName)
            val start = WorkoutText.start(w.startMs, ZoneId.systemDefault(), recentWords(), LocalConfiguration.current.locales[0], hour24(), today = java.time.LocalDate.now())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sport, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(start, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(WorkoutText.line(w, miles, recentWords(), io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow(), androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The workouts of an earlier day, newest first; a tap opens the one. */
@Composable
internal fun DayWorkoutsCard(workouts: List<io.github.excusemi.pulsesquared.history.WorkoutRow>, miles: Boolean, onOpen: (io.github.excusemi.pulsesquared.history.WorkoutRow) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    SwCard(Modifier.testTag("today-workout")) {
        SectionLabel(stringResource(R.string.today_workouts), icon = Icons.Filled.FitnessCenter)
        if (workouts.isEmpty()) EmptyLine(stringResource(R.string.today_day_no_workout))
        workouts.forEach { w ->
            Column(Modifier.fillMaxWidth().clickable { onOpen(w) }.padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(LibraryNames.sport(w.sport, w.sportName), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Instant.ofEpochMilli(w.startMs).atZone(ZoneId.systemDefault()).let { io.github.excusemi.pulsesquared.i18n.ClockText.time(it.hour, it.minute, hour24(), locale) },
                        style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(WorkoutText.line(w, miles, recentWords(), io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow(), locale), style = SwType.value, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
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

/**
 * The newest breathing exercise of the last 7 days as its own card, so it is easy to find: when, its length, and the
 * time in each of the watch's zones. Nothing without one.
 */
@Composable
internal fun BreathingCard(b: io.github.excusemi.pulsesquared.history.BreathingShown?, today: LocalDate, reading: Boolean = false, past: Boolean = false) {
    b ?: return
    SwCard(Modifier.testTag("today-breathing-card"), reading = reading) {
        SectionLabel(stringResource(R.string.body_breathing), dot = Sw.colors.heart, icon = Icons.Filled.Air)
        io.github.excusemi.pulsesquared.ui.stats.BreathingRow(b, today, past)
    }
}

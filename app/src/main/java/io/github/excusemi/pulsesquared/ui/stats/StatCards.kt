package io.github.excusemi.pulsesquared.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText
import java.util.Locale
import kotlin.math.roundToInt
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HeartRanges
import io.github.excusemi.pulsesquared.history.HourProfiles
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.SleepRhythms
import io.github.excusemi.pulsesquared.history.StepStreaks
import io.github.excusemi.pulsesquared.history.Trend
import io.github.excusemi.pulsesquared.history.Trends
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutStats
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.activities.sportIcon
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import io.github.excusemi.pulsesquared.utils.Distance

/*
 * The cards of the app's statistics ([io.github.excusemi.pulsesquared.history.Trends] and the objects next to it). Each
 * says in one line what its numbers are, and what it needs while there is too little to say.
 */

/** Pure texts of the statistics cards. */
internal object StatText {
    /** "+12%", "-5%"; null for no change to show. */
    fun percent(p: Int?): String? = p?.takeIf { it != 0 }?.let { "%+d%%".format(Locale.US, it) }

    /**
     * Whether a trend reads "same": the change rounds to 0 % or to 0 in its own unit. A period before that averaged 0
     * has no percent: then only an unchanged 0 is "same", anything else says nothing.
     */
    fun same(t: Trend): Boolean {
        val d = t.difference ?: return false
        return t.percent == 0 || kotlin.math.abs(d) < 0.5
    }

    /** "+2 bpm", "-15 min"; null when the rounded difference is 0. */
    fun signed(difference: Double?, unit: String): String? = difference?.roundToInt()?.takeIf { it != 0 }?.let { "%+d %s".format(Locale.US, it, unit) }

    /** Minutes after midnight as a clock time. */
    fun clock(minutes: Int, hour24: Boolean, locale: Locale): String = ClockText.time(minutes / 60, minutes % 60, hour24, locale)

    fun date(d: LocalDate, locale: Locale): String = d.format(DateText.pattern(locale, DateText.DAY_MONTH))
}

/** A small explanation under a card's numbers: the whole text, wrapped. */
@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** One trend: the label, the period's value and the change against the period before; [needs] in place of a value that cannot be said yet. */
@Composable
private fun TrendRow(label: String, value: String?, change: String?, needs: String, same: Boolean, column: Boolean = true) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        if (value == null) {
            Text(needs, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(value, style = SwType.value)
            val shown = change ?: stringResource(R.string.stats_change_same).takeIf { same }
            // [column] false: no row of the card has a change, so no room is kept for one and the value is at the edge.
            if (column) Text(shown.orEmpty(), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = CHANGE_WIDTH))
        }
    }
}

/** The room a [TrendRow] keeps for its change. */
private val CHANGE_WIDTH = 64.dp

/** A [StatRow] among [TrendRow]s: with [column] its value stands in the same column as theirs, the change's room left empty. */
@Composable
private fun PlainRow(label: String, value: String, column: Boolean) {
    if (!column) return StatRow(label, value)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { StatRow(label, value) }
        Spacer(Modifier.width(CHANGE_WIDTH))
    }
}

/** A [Trend] as a [TrendRow]: [value] writes the mean, [change] the difference (null = nothing to show). */
@Composable
private fun TrendRow(label: String, t: Trend, length: Int, value: (Double) -> String, change: (Trend) -> String?) =
    TrendRow(label, t.now?.let { value(it.average) }, change(t), pluralStringResource(R.plurals.stats_needs_days, Trends.minCount(length), Trends.minCount(length)), same = StatText.same(t))

/** Today: the last 7 or 30 full days next to the days before: steps, distance, active time, energy and resting heart rate. [past]: [today] is an earlier day, over, and the last one counted. */
@Composable
fun TrendsCard(days: List<DayRow>, today: LocalDate, length: Int, miles: Boolean = false, past: Boolean = false) {
    val counted = if (past) today.plusDays(1) else today
    val locale = LocalConfiguration.current.locales[0]
    fun whole(v: Double) = String.format(locale, "%,d", v.roundToInt())
    val kj = io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow()
    SwCard {
        SectionLabel(if (past) pluralStringResource(R.plurals.stats_trends_title_to, length, length, StatText.date(today, locale)) else pluralStringResource(R.plurals.stats_trends_title, length, length))
        TrendRow(stringResource(R.string.today_steps_per_day), Trends.days(days, counted, length) { it.steps }, length, ::whole) { StatText.percent(it.percent) }
        TrendRow(stringResource(R.string.stats_distance_per_day), Trends.days(days, counted, length) { it.distanceM }, length, { Distance.text(it / 1000.0, miles) }) { StatText.percent(it.percent) }
        TrendRow(stringResource(R.string.stats_active_per_day), Trends.days(days, counted, length) { it.activeMin }, length, { "${it.roundToInt()} min" }) { StatText.percent(it.percent) }
        TrendRow(stringResource(R.string.stats_energy_per_day), Trends.days(days, counted, length) { it.kcal }, length, { io.github.excusemi.pulsesquared.utils.Energy.text(it, kj, locale) }) { StatText.percent(it.percent) }
        TrendRow(stringResource(R.string.resting_heart_rate), Trends.days(io.github.excusemi.pulsesquared.history.RestHr.cleaned(days), counted, length) { it.hrRest }, length, { "${it.roundToInt()} bpm" }) { StatText.signed(it.difference, "bpm") }
        Note(if (past) pluralStringResource(R.plurals.stats_trends_note_to, length, length) else pluralStringResource(R.plurals.stats_trends_note, length, length))
    }
}

/** Today's steps card: the step goal in one line, days in a row now (none at 0) and how often it was reached lately. Nothing without a day with steps. */
@Composable
fun StepGoalLine(days: List<DayRow>, today: LocalDate, goal: Int) {
    val r = StepStreaks.of(days, today, goal) ?: return
    val row = pluralStringResource(R.plurals.stats_days, r.current, r.current)
    // No streak now: no "0 days in a row", only how often it was reached.
    val text = when {
        r.current == 0 && r.counted == 0 -> return
        r.current == 0 -> stringResource(R.string.today_goal_line_reached, pluralStringResource(R.plurals.stats_of_days, r.counted, r.reached, r.counted))
        r.counted > 0 -> stringResource(R.string.today_goal_line, row, pluralStringResource(R.plurals.stats_of_days, r.counted, r.reached, r.counted))
        else -> stringResource(R.string.today_goal_line_row, row)
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("today-goal-line"))
}

/** The days a cardio load may be of: an earlier [day] ([past]) shows only its own, today the newest one with its date. */
internal fun cardioDays(days: List<DayRow>, day: LocalDate, past: Boolean): List<DayRow> = if (past) days.filter { it.date == day.toString() } else days

/** The newest day with a cardio load of the watch among the last 7; null when there is none. */
internal fun newestCardio(days: List<DayRow>, today: LocalDate): DayRow? =
    days.filter { complete(it) && it.date <= today.toString() && it.date > today.minusDays(7).toString() }.maxByOrNull { it.date }

/** A cardio load the card shows: the status (0 to 9.99), the watch's word on it (1 to 4) and both loads (0 to 999) all valid. */
internal fun complete(d: DayRow): Boolean =
    d.cardioRatio?.let { it.isFinite() && it in 0f..9.99f } == true && d.cardioFeedback in 1..4 &&
        d.cardioStrain in 0..999 && d.cardioTolerance in 0..999

/** The watch's word on a cardio load (1 Detraining, 2 Maintaining, 3 Productive, 4 Overreaching); null for any other value. */
internal fun cardioWord(feedback: Int?): Int? = when (feedback) {
    1 -> R.string.cardio_feedback_1
    2 -> R.string.cardio_feedback_2
    3 -> R.string.cardio_feedback_3
    4 -> R.string.cardio_feedback_4
    else -> null
}

/**
 * No cardio load at all: strain and tolerance both 0. The watch counts only workouts recorded with heart rate, so its
 * word and status say nothing then; one line says so instead.
 */
internal fun cardioNone(d: DayRow): Boolean = d.cardioStrain == 0 && d.cardioTolerance == 0

/** The watch's word of [d] as the charts show it: null without a day or without any load ([cardioNone]). */
internal fun cardioShownFeedback(d: DayRow?): Int? = d?.takeUnless(::cardioNone)?.cardioFeedback

/** The load status with one decimal, at most 9.9. */
internal fun cardioStatusText(v: Float, locale: java.util.Locale): String = String.format(locale, "%.1f", (kotlin.math.floor(v * 10f + 0.5f) / 10f).coerceAtMost(9.9f))

/** Today's heart card: the watch's cardio load, its word and status in one row, its strain and tolerance, and the word's meaning under it. Nothing until the watch has sent every value of it. */
@Composable
fun CardioLoadRow(days: List<DayRow>, today: LocalDate) {
    val d = newestCardio(days, today) ?: return
    val locale = LocalConfiguration.current.locales[0]
    val word = cardioWord(d.cardioFeedback) ?: return
    val text = when (d.cardioFeedback) {
        1 -> R.string.cardio_feedback_1_text
        2 -> R.string.cardio_feedback_2_text
        3 -> R.string.cardio_feedback_3_text
        else -> R.string.cardio_feedback_4_text
    }
    val label = runCatching { LocalDate.parse(d.date) }.getOrNull()?.takeIf { it != today }
        ?.let { stringResource(R.string.today_cardio_of, StatText.date(it, locale)) } ?: stringResource(R.string.stats_load_title)
    if (cardioNone(d)) {
        Column(Modifier.testTag("today-cardio")) {
            // An earlier day's word still says which day it is.
            if (d.date != today.toString()) Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("today-cardio-date"))
            Text(stringResource(R.string.cardio_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    Column(Modifier.testTag("today-cardio")) {
        io.github.excusemi.pulsesquared.ui.design.NameAndValue(Modifier.fillMaxWidth(),
            name = { Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(word), style = SwType.value)
                Spacer(Modifier.width(8.dp))
                Text(cardioStatusText(d.cardioRatio!!, locale), style = SwType.value)
            }
        }
        // The two loads the status compares: the watch's strain and tolerance.
        Text(stringResource(R.string.cardio_strain_line, d.cardioStrain!!, d.cardioTolerance!!), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("today-cardio-loads"))
        Note(stringResource(text))
    }
}

/**
 * The newest breathing exercise as one row of its card ([io.github.excusemi.pulsesquared.ui.today.BreathingCard]): the
 * day ("Today" or its date), the time, its length, and under it the time in each of the watch's zones. Nothing when the
 * watch sent none.
 */
@Composable
fun BreathingRow(b: io.github.excusemi.pulsesquared.history.BreathingShown?, today: LocalDate, past: Boolean = false) {
    b ?: return
    val locale = LocalConfiguration.current.locales[0]
    val time = io.github.excusemi.pulsesquared.i18n.ClockText.time(b.at.hour, b.at.minute, hour24(), locale)
    val day = b.at.toLocalDate()
    val label = if (day == today && !past) stringResource(R.string.today) else StatText.date(day, locale)
    fun m(sec: Int?) = io.github.excusemi.pulsesquared.history.BreathingShown.minutes(sec, locale)
    Column(Modifier.testTag("today-breathing")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(time, style = SwType.value)
            Spacer(Modifier.width(8.dp))
            Text(m(b.totalSec), style = SwType.value)
        }
        Note(stringResource(R.string.today_breathing_zones, m(b.optimalSec), m(b.veryGoodSec), m(b.goodSec)))
    }
}

/** The newest blood oxygen reading of the last 24 hours as one row: its time ("yesterday" before it when not today) and value. Nothing without one. */
@Composable
fun BloodOxygenRow(s: io.github.excusemi.pulsesquared.ui.today.Spo2Shown?, today: LocalDate) {
    s ?: return
    val locale = LocalConfiguration.current.locales[0]
    val clock = s.at?.let { io.github.excusemi.pulsesquared.i18n.ClockText.time(it.hour, it.minute, hour24(), locale) }
    val time = if (clock == null || s.at.toLocalDate() == today) clock.orEmpty() else stringResource(R.string.today_spo2_yesterday, clock)
    Row(Modifier.fillMaxWidth().testTag("today-spo2"), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.today_blood_oxygen), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(time, style = SwType.value)
        Spacer(Modifier.width(8.dp))
        Text("${s.percent}%", style = SwType.value)
    }
}

/** Sleep: average sleep and score against the period before, the usual bedtime and wake-up time and how much they vary. */
@Composable
fun SleepRhythmCard(nights: List<NightRow>, today: LocalDate, length: Int) {
    val r = SleepRhythms.of(nights, today, length)
    val locale = LocalConfiguration.current.locales[0]
    val h24 = hour24()
    val sleep = Trends.nights(nights, today, length) { it.totalMin }
    val score = Trends.nights(nights, today, length) { it.score }
    if (r == null && sleep.now == null && score.now == null) return
    SwCard(Modifier.testTag("sleep-rhythm")) {
        SectionLabel(stringResource(R.string.stats_rhythm_title), dot = Sw.colors.sleep)
        val needs = stringResource(R.string.stats_rhythm_needs)
        // The averages over the period, each next to the period before; the usual times once there are enough nights.
        val sleepChange = StatText.signed(sleep.difference, "min")
        val scoreChange = StatText.signed(score.difference, "")?.trim()
        // One column of values down the card: room for a change only where a row has one to show.
        val column = (sleep.now != null && (sleepChange != null || sleep.before != null)) || (score.now != null && (scoreChange != null || score.before != null))
        if (sleep.now != null) TrendRow(stringResource(R.string.stats_rhythm_average), TodayModel.hours(sleep.now.average.roundToInt(), recentWords()), sleepChange, needs, sleep.before != null, column)
        if (score.now != null) TrendRow(stringResource(R.string.stats_rhythm_score), "${score.now.average.roundToInt()}", scoreChange, needs, score.before != null, column)
        if (r == null) {
            EmptyLine(needs)
            return@SwCard
        }
        PlainRow(stringResource(R.string.stats_rhythm_bedtime), StatText.clock(r.bedtime, h24, locale), column)
        PlainRow(stringResource(R.string.stats_rhythm_bedtime_spread), "${r.bedtimeSpread} min", column)
        r.wakeTime?.let { PlainRow(stringResource(R.string.stats_rhythm_wake), StatText.clock(it, h24, locale), column) }
        r.wakeSpread?.let { PlainRow(stringResource(R.string.stats_rhythm_wake_spread), "$it min", column) }
        Note(pluralStringResource(R.plurals.stats_rhythm_note, r.nights, r.nights, length))
    }
}

/** Workouts: how many in the last 30 days and the 30 before, and the totals per sport. */
@Composable
fun WorkoutTotalsCard(workouts: List<WorkoutRow>, miles: Boolean, nowMs: Long = System.currentTimeMillis()) {
    val (recent, before) = WorkoutStats.recent(workouts, nowMs)
    SwCard {
        StatRow(stringResource(R.string.stats_workouts_recent), pluralStringResource(R.plurals.activities_workouts_count, recent, recent))
        StatRow(stringResource(R.string.stats_workouts_before), pluralStringResource(R.plurals.activities_workouts_count, before, before))
    }
    GroupCard(title = stringResource(R.string.stats_workouts_per_sport), rows = WorkoutStats.totals(workouts).map { t ->
        @Composable {
            SwListRow(
                title = LibraryNames.sport(t.sport, t.sportName),
                subtitle = listOfNotNull(
                    pluralStringResource(R.plurals.activities_workouts_count, t.count, t.count),
                    t.seconds?.let { TodayModel.hours(it / 60, recentWords()) }, t.km?.let { Distance.text(it, miles) },
                ).joinToString(", "),
                icon = sportIcon(t.sportName), iconTint = io.github.excusemi.pulsesquared.ui.activities.sportColor(t.sportName),
            )
        }
    })
}

/**
 * The time per heart rate zone (or range, before zones are known) as one bar under the heart rate chart: a share per
 * zone in the heart rate colour, stronger for a higher zone; under it each zone with its time. Pauses are not counted.
 */
@Composable
fun ZoneBar(r: HeartRanges) {
    val total = r.totalSeconds.coerceAtLeast(1)
    val zones = r.highest != null
    val heart = Sw.colors.heart
    val color = { i: Int -> heart.copy(alpha = 0.15f + 0.85f * i / (r.ranges.size - 1).coerceAtLeast(1)) }
    Column(Modifier.testTag(ZONE_BAR_TAG), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().height(10.dp).clip(MaterialTheme.shapes.extraSmall).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))) {
            r.ranges.forEachIndexed { i, range ->
                if (range.seconds > 0) Box(Modifier.weight(range.seconds / total.toFloat()).height(10.dp).background(color(i)))
            }
        }
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
            r.ranges.forEachIndexed { i, range ->
                if (range.seconds <= 0) return@forEachIndexed
                val from = range.from
                val to = range.to
                val label = when {
                    zones && from == null -> stringResource(R.string.stats_zone_below_short)
                    zones -> stringResource(R.string.stats_zone_short, i)
                    from == null -> stringResource(R.string.stats_range_below, to ?: 0)
                    to == null -> stringResource(R.string.stats_range_top, from)
                    else -> stringResource(R.string.stats_range, from, to - 1)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(color(i)))
                    Spacer(Modifier.width(6.dp))
                    Text("$label  ${WorkoutText.duration(range.seconds)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                }
            }
        }
        Note(if (zones) stringResource(R.string.stats_zones_note, r.highest ?: 0) else stringResource(R.string.stats_ranges_note))
    }
}

const val ZONE_BAR_TAG = "zone-bar"

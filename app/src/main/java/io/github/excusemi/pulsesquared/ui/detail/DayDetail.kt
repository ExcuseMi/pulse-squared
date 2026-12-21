package io.github.excusemi.pulsesquared.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HypnogramModel
import io.github.excusemi.pulsesquared.history.NightEvening
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.ui.sleep.stageName
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.ui.today.DayHeartChart
import io.github.excusemi.pulsesquared.ui.today.DayTimelineModel
import androidx.compose.foundation.layout.Box
import java.time.LocalDate
import java.time.LocalDateTime
import org.avmedia.gshockapi.model.HeartRateSlot

/** One day opened in a detail's list: the day's stored values, its steps per hour, and the night that began that evening. */
@Composable
internal fun DayDetail(date: LocalDate, days: List<DayRow>, nights: List<NightRow>, hours: List<HourRow>, slots: List<HrSlotRow> = emptyList()) {
    // The resting heart rate only when it holds against the days around it ([io.github.excusemi.pulsesquared.history.RestHr]).
    val day = days.firstOrNull { it.date == date.toString() }?.let { d -> d.copy(hrRest = io.github.excusemi.pulsesquared.history.RestHr.valid(days)[d.date]) }
    val night = NightEvening.byEvening(nights)[date]
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("detail-day-open"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (day == null && night == null) EmptyLine(stringResource(R.string.today_nothing_read_for_day))
        // The day's low as on Today: of the values with a close neighbour when the day's samples are stored, else the watch's.
        val steadyLow = io.github.excusemi.pulsesquared.history.HourlyHeart.dayLow(
            slots.filter { it.date == date.toString() }.map { io.github.excusemi.pulsesquared.history.HrPoint(it.minute.toLong(), it.bpm, it.reliability) })
        day?.let { d -> dayLines(d.copy(hrMin = steadyLow ?: d.hrMin)).forEach { (k, v) -> StatRow(k, v) } }
        val dayHours = hours.filter { it.date == date.toString() }
        if (dayHours.any { it.steps != null }) {
            Text(stringResource(R.string.today_steps_per_hour), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HistoryChart(
                listOf(ChartSeries(List(24) { h -> dayHours.firstOrNull { it.hour == h }?.steps?.toFloat() }, Sw.colors.steps)), ChartKind.BARS,
                ChartAxes(stringResource(R.string.today_unit_steps), ChartLabels.hours(unit = stringResource(R.string.sleep_unit_hours))),
                grid = MaterialTheme.colorScheme.outline, gapColor = MaterialTheme.colorScheme.outline, height = 120.dp,
            )
        }
        // The day's energy per hour, where its reads carried it.
        if (dayHours.any { (it.kcal ?: 0) > 0 }) {
            val units = displayUnits()
            Text(stringResource(R.string.trend_energy_per_hour), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HistoryChart(
                listOf(ChartSeries(List(24) { h -> dayHours.firstOrNull { it.hour == h }?.kcal?.let { io.github.excusemi.pulsesquared.utils.Energy.value(it.toDouble(), units.kj).toFloat() } }, Sw.colors.steps)),
                ChartKind.BARS, ChartAxes(Measure.ENERGY.axisUnit("", units), ChartLabels.hours(unit = stringResource(R.string.sleep_unit_hours))), Modifier.testTag("detail-day-energy"),
                grid = MaterialTheme.colorScheme.outline, gapColor = MaterialTheme.colorScheme.outline, height = 120.dp,
            )
        }
        // The day's heart rate per hour: each hour's lowest to highest behind its mean, as on Today.
        val daySlots = slots.filter { it.date == date.toString() }
        if (daySlots.isNotEmpty()) {
            val timeline = DayTimelineModel.of(
                date, LocalDateTime.now().let { now -> if (date == now.toLocalDate()) now else date.plusDays(1).atStartOfDay() }, emptyList(), null, emptyList(),
                daySlots.map { HeartRateSlot(date.atStartOfDay().plusMinutes(it.minute.toLong()), it.bpm, it.reliability) }, emptyList(),
            )
            if (timeline?.hasHeart == true) {
                Text(stringResource(R.string.today_dayline_axis_heart), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.testTag("detail-day-heart")) { DayHeartChart(timeline, io.github.excusemi.pulsesquared.i18n.hour24()) }
            }
        }
        night?.let { n ->
            Text(stringResource(R.string.today_night), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val hypno = HypnogramModel.of(n)
            // The hypnogram labels carry the stage minutes; the lines keep the rest.
            nightLines(n, stages = hypno == null).forEach { (k, v) -> StatRow(k, v) }
            hypno?.let { io.github.excusemi.pulsesquared.ui.sleep.SleepHypnogram(it) }
        }
    }
}

/** The stored values of a day as (label, value) lines; a value the watch did not send is left out. */
@Composable
internal fun dayLines(d: DayRow): List<Pair<String, String>> {
    val locale = LocalConfiguration.current.locales[0]
    val kj = io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow()
    val miles = io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value
    fun line(@androidx.annotation.StringRes label: Int, value: String) = label to value
    return listOfNotNull(
        d.steps?.let { line(R.string.steps, java.text.NumberFormat.getIntegerInstance(locale).format(it)) },
        d.stepGoal?.takeIf { it > 0 }?.let { g -> line(R.string.catalog_set_step_goal_title, goalText(g, d.steps, locale)) }, d.distanceM?.let { line(R.string.distance, io.github.excusemi.pulsesquared.utils.Distance.text(it / 1000.0, miles, locale)) },
        d.kcal?.let { line(R.string.today_energy, io.github.excusemi.pulsesquared.utils.Energy.text(it, kj, locale)) }, d.activeMin?.let { line(R.string.today_active, "$it min") },
        d.walkSec?.let { line(R.string.today_walking, "${it / 60} min") }, d.runSec?.let { line(R.string.today_running, "${it / 60} min") },
        d.cycleSec?.let { line(R.string.today_cycling, "${it / 60} min") }, d.otherSec?.let { line(R.string.today_day_other, "${it / 60} min") },
        d.hrRest?.let { line(R.string.resting_heart_rate, "$it bpm") }, d.hrMin?.let { line(R.string.today_lowest_hr, "$it bpm") },
        d.hrMax?.let { line(R.string.today_highest_hr, "$it bpm") },
        d.cardioRatio?.takeIf { it.isFinite() }?.let { line(R.string.stats_load_title, String.format(locale, "%.1f", it)) },
        d.cardioStrain?.takeIf { it in 0..999 }?.let { line(R.string.cardio_strain, "$it") }, d.cardioTolerance?.takeIf { it in 0..999 }?.let { line(R.string.cardio_tolerance, "$it") },
        d.spo2?.let { line(R.string.today_blood_oxygen, "$it%") }, d.stairsUp?.let { line(R.string.today_floors_up, "$it") },
        d.stairsDown?.let { line(R.string.today_floors_down, "$it") },
    ).map { (k, v) -> stringResource(k) to v } + breathingLines(d, locale)
}

/** The day's own step goal and how much of it the day reached: "8,000 (87%)"; the goal alone without steps. */
internal fun goalText(goal: Int, steps: Int?, locale: java.util.Locale): String {
    val g = java.text.NumberFormat.getIntegerInstance(locale).format(goal)
    return if (steps == null) g else "$g (${steps * 100L / goal}%)"
}

/** The day's breathing exercise: when and how long, then the time in each of the watch's zones; none without one. */
@Composable
private fun breathingLines(d: DayRow, locale: java.util.Locale): List<Pair<String, String>> {
    val b = io.github.excusemi.pulsesquared.history.BreathingShown.of(d) ?: return emptyList()
    fun m(sec: Int?) = io.github.excusemi.pulsesquared.history.BreathingShown.minutes(sec, locale)
    val time = io.github.excusemi.pulsesquared.i18n.ClockText.time(b.at.hour, b.at.minute, io.github.excusemi.pulsesquared.i18n.hour24(), locale)
    return listOf(
        stringResource(R.string.body_breathing) to stringResource(R.string.body_breathing_length, time, m(b.totalSec)),
        stringResource(R.string.breathing_zone_optimal) to m(b.optimalSec),
        stringResource(R.string.breathing_zone_very_good) to m(b.veryGoodSec),
        stringResource(R.string.breathing_zone_good) to m(b.goodSec),
    )
}

/** The night's values as (label, value) lines; [stages] adds the stage minutes (left out where a hypnogram shows them). */
@Composable
internal fun nightLines(n: NightRow, stages: Boolean = true): List<Pair<String, String>> {
    val locale = LocalConfiguration.current.locales[0]
    val hour24 = io.github.excusemi.pulsesquared.i18n.hour24()
    fun clock(iso: String) = io.github.excusemi.pulsesquared.i18n.ClockText.time(iso.substringAfter('T').take(5), hour24, locale)
    val head = listOfNotNull(
        n.score?.let { stringResource(R.string.today_sleep_score) to "$it" },
        n.fellAsleep?.let { stringResource(R.string.today_fell_asleep) to clock(it) },
        n.wokeUp?.let { stringResource(R.string.today_woke_up) to clock(it) },
        n.totalMin?.let { stringResource(R.string.today_total) to stringResource(R.string.today_hours_minutes, it / 60, it % 60) },
    )
    val stageLines = if (!stages) emptyList() else listOf("deep" to n.deepMin, "light" to n.lightMin, "rem" to n.remMin, "awake" to n.awakeMin)
        .mapNotNull { (st, m) -> m?.let { stageName(st) to "$it min" } }
    val tail = listOfNotNull(
        n.hr?.let { stringResource(R.string.today_heart_rate) to "$it bpm" },
        n.breathing?.let { stringResource(R.string.today_breathing) to stringResource(R.string.today_per_min, String.format(locale, "%.1f", it)) },
    )
    return head + stageLines + tail
}

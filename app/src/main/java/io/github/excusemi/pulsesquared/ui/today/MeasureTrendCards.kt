package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightEvening
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.detail.DetailModel
import io.github.excusemi.pulsesquared.ui.detail.DetailPeriod
import io.github.excusemi.pulsesquared.ui.detail.DetailRange
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.ui.detail.displayUnits
import io.github.excusemi.pulsesquared.ui.detail.measureAxis
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.ChartLevel
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import java.time.LocalDate

/*
 * Cards of one measure over the days (or nights) of the Week/Month choice, each self-contained under a stable id
 * ([TrendCardIds]) so a screen can place it where it fits: active time, energy and distance per day, the sleep score
 * and the night's values per night. A tap opens the measure's history ([io.github.excusemi.pulsesquared.ui.detail.MeasureDetailScreen]).
 */

/** The stable ids of the measure cards: their test tag and the key a screen places them by. */
object TrendCardIds {
    const val ENERGY = "today-trend-energy"
    const val DISTANCE = "today-trend-distance"
    const val ACTIVITY = "today-trend-activity"
    const val LINKS = "today-trend-links"
    const val SLEEP_SCORE = "sleep-score-trend"
    const val NIGHT_VALUES = "sleep-night-values"
}

/**
 * The [n] values of [m] up to [today] (a per-night measure: up to the last night's evening), oldest first. [averaged]:
 * the values the average is of, for a day counter ([Measure.counter]) the [n] full days before today, as "Last 7 days"
 * has it: today's counters are still running. Its bar stays in the chart. [past]: [today] is an earlier day, over, so it counts.
 */
internal data class MeasureTrend(val end: LocalDate, val values: List<Float?>, val averaged: List<Float?> = values) {
    val average: Float? get() = averaged.filterNotNull().takeIf { it.isNotEmpty() }?.average()?.toFloat()
    val hasValue: Boolean get() = values.any { it != null }
    /** Today's value when it is the only one so far (no full day to average yet); null otherwise. */
    val todayOnly: Float? get() = if (average == null) values.lastOrNull() else null

    companion object {
        fun of(m: Measure, days: List<DayRow>, nights: List<NightRow>, today: LocalDate, n: Int, units: io.github.excusemi.pulsesquared.ui.detail.DisplayUnits, past: Boolean = false): MeasureTrend {
            val end = if (m.nightly) NightEvening.last(nights, today) else today
            val p = DetailPeriod(DetailRange.CUSTOM, end.minusDays(n - 1L), end)
            val values = DetailModel.values(m, days, nights, p, units).map { it.value }
            if (!m.counter || past) return MeasureTrend(end, values)
            return MeasureTrend(end, values, DetailModel.values(m, days, nights, DetailModel.fullDays(n, today), units).map { it.value })
        }
    }
}

/**
 * One measure per day (or night) over the [n] days to [today]: bars with the period's average as a dashed level, or a
 * line for a measure drawn as one; the average in the header. Nothing while no day of the period has a value.
 * [header] replaces the title row (a choice between measures); [below] goes under the chart.
 */
@Composable
fun MeasureTrendCard(
    m: Measure, days: List<DayRow>, nights: List<NightRow>, today: LocalDate, n: Int, id: String,
    onOpen: (() -> Unit)? = null,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    past: Boolean = false,
    below: @Composable ColumnScope.() -> Unit = {},
) {
    val units = displayUnits()
    val t = MeasureTrend.of(m, days, nights, today, n, units, past)
    if (!t.hasValue) return
    val locale = LocalConfiguration.current.locales[0]
    val grid = MaterialTheme.colorScheme.outline
    val title = stringResource(m.title)
    val avgText = t.average?.let { stringResource(R.string.today_average, m.text(it, locale, units)) }
    // The first day: today's value, labelled so, and no average line.
    val headText = avgText ?: t.todayOnly?.let { stringResource(R.string.today_value_today, m.text(it, locale, units)) }
    SwCard(Modifier.testTag(id), onClick = onOpen) {
        header?.invoke(this)
        io.github.excusemi.pulsesquared.ui.design.NameAndValue(Modifier.fillMaxWidth(), name = { SectionLabel(title, dot = m.color(), ends = false) }) { Row(verticalAlignment = Alignment.CenterVertically) {
            Text(headText ?: stringResource(R.string.today_no_data), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onOpen != null) OpenHint()
        } }
        HistoryChart(
            listOf(ChartSeries(t.values, m.color())), if (m.lines) ChartKind.LINES else ChartKind.BARS,
            ChartAxes(m.axisUnit(stringResource(m.unit), units), ChartLabels.days(t.end, n, locale), yFormat = measureAxis(m, locale)),
            Modifier.testTag("$id-chart").semantics { contentDescription = listOfNotNull(title, headText).joinToString(", ") },
            grid = grid, gapColor = grid, height = 130.dp, dots = n <= 31,
            level = if (m.lines) null else t.average?.let { ChartLevel(it, avgText!!, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) },
        )
        below()
    }
}

/** Which of its two charts the energy card shows. */
enum class EnergyView { PER_DAY, TODAY }

/**
 * The energy per day (kcal or kJ, as the watch shows it), rest included; once today has energy per hour ([day]), a
 * choice between that and today hour by hour ([DayEnergyChart]).
 */
@Composable
fun EnergyTrendCard(days: List<DayRow>, today: LocalDate, n: Int, day: DayTimeline? = null, initial: EnergyView = EnergyView.PER_DAY, past: Boolean = false, below: @Composable ColumnScope.() -> Unit = {}, onOpen: (() -> Unit)? = null) {
    val hasHours = day?.hasKcal == true
    var chosen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(initial) }
    val shown = if (hasHours) chosen else EnergyView.PER_DAY
    val choice: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.fillMaxWidth().testTag("${TrendCardIds.ENERGY}-choice"), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
            io.github.excusemi.pulsesquared.ui.design.LabelAction(stringResource(R.string.trend_per_day), { chosen = EnergyView.PER_DAY }, selected = shown == EnergyView.PER_DAY)
            io.github.excusemi.pulsesquared.ui.design.LabelAction(stringResource(if (past) R.string.today_this_day else R.string.trend_today), { chosen = EnergyView.TODAY }, selected = shown == EnergyView.TODAY)
        }
    }
    if (shown == EnergyView.PER_DAY) {
        MeasureTrendCard(Measure.ENERGY, days, emptyList(), today, n, TrendCardIds.ENERGY, onOpen, header = if (hasHours) choice else null, past = past, below = below)
        return
    }
    val kj = io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow()
    val locale = LocalConfiguration.current.locales[0]
    SwCard(Modifier.testTag(TrendCardIds.ENERGY)) {
        choice()
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(if (past) R.string.trend_energy_per_hour else R.string.trend_energy_today), Modifier.weight(1f), dot = Measure.ENERGY.color())
            // The hours' sum: the energy read hour by hour so far, which can be less than the day's total.
            Text(io.github.excusemi.pulsesquared.utils.Energy.text(day!!.hours.sumOf { it.kcal ?: 0 }, kj, locale), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.runtime.key(today) { DayEnergyChart(day!!, kj, io.github.excusemi.pulsesquared.i18n.hour24()) }
    }
}

/** The distance per day (km or miles). */
@Composable
fun DistanceTrendCard(days: List<DayRow>, today: LocalDate, n: Int, onOpen: (() -> Unit)? = null) =
    MeasureTrendCard(Measure.DISTANCE, days, emptyList(), today, n, TrendCardIds.DISTANCE, onOpen)

/**
 * Measures with a history but no card on the screen: one row each with its name and the period's average, a tap opens
 * its history. Rows without a value in the period are left out; nothing when none is left.
 */
@Composable
fun TrendLinksCard(measures: List<Measure>, days: List<DayRow>, nights: List<NightRow>, today: LocalDate, n: Int, past: Boolean = false, onOpen: (Measure) -> Unit) {
    val units = displayUnits()
    val locale = LocalConfiguration.current.locales[0]
    val rows = measures.mapNotNull { m -> MeasureTrend.of(m, days, nights, today, n, units, past).takeIf { it.hasValue }?.let { m to it } }
    if (rows.isEmpty()) return
    SwCard(Modifier.testTag(TrendCardIds.LINKS), padding = 0.dp) {
        rows.forEachIndexed { i, (m, t) ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(m) }.padding(horizontal = io.github.excusemi.pulsesquared.ui.design.Space.inner, vertical = 12.dp).testTag("trend-link-${m.name.lowercase()}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel(stringResource(m.title), Modifier.weight(1f), dot = m.color())
                val avg = t.average
                Text(if (avg != null) stringResource(R.string.today_average, m.text(avg, locale, units))
                    else stringResource(R.string.today_value_today, m.text(t.todayOnly ?: 0f, locale, units)), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OpenHint()
            }
        }
    }
}

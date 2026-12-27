package io.github.excusemi.pulsesquared.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HypnogramModel
import io.github.excusemi.pulsesquared.history.NightEvening
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.ChartLevel
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.ui.health.history.HistoryViewModel
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import io.github.excusemi.pulsesquared.i18n.DateText

/**
 * The detail of one measure, opened by a tap on its chart (Today's trends, Sleep's nights): the chart larger over a period
 * the person picks (a week, a month, 3 months, a year, or from and to dates), a step back or forward one period, and under
 * it the value of each day, where a tap shows that day; [day]: opens with that one shown. What the store does not keep that long is said, not filled in.
 */
@Composable
fun MeasureDetailScreen(measure: Measure, day: LocalDate? = null, onBack: () -> Unit) {
    val vm: HistoryViewModel = hiltViewModel()
    androidx.compose.runtime.LaunchedEffect(day) { if (day != null) vm.events.onSelect(day) }
    val ui by vm.ui.collectAsState()
    val today = io.github.excusemi.pulsesquared.ui.common.rememberToday()
    MeasureDetailContent(measure, ui.days, ui.nights, today, initial = DetailPeriod.with(day, today), onBack = onBack, initialOpen = day, selectedHours = ui.selectedHours,
        onSelectDay = { vm.events.onSelect(it) }, loading = !ui.loaded, hrRanges = ui.hrRanges, selectedSlots = ui.selectedSlots)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeasureDetailContent(
    measure: Measure,
    days: List<DayRow>,
    nights: List<NightRow>,
    today: LocalDate,
    onBack: () -> Unit = {},
    /** The hourly steps of the day opened in the list ([onSelectDay]). */
    selectedHours: List<HourRow> = emptyList(),
    onSelectDay: (LocalDate?) -> Unit = {},
    loading: Boolean = false,
    initial: DetailPeriod = DetailPeriod.of(DetailRange.MONTH, today),
    initialOpen: LocalDate? = null,
    /** Per day (ISO date), the lowest to highest trusted heart rate: the band of the heart rate chart. */
    hrRanges: Map<String, io.github.excusemi.pulsesquared.history.HrDayRange> = emptyMap(),
    /** The heart rate samples of the day opened in the list: its heart rate per hour. */
    selectedSlots: List<io.github.excusemi.pulsesquared.history.HrSlotRow> = emptyList(),
) {
    var period by rememberSaveable(stateSaver = DetailPeriod.Saver) { mutableStateOf(initial) }
    var open by rememberSaveable { mutableStateOf(initialOpen?.toString()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val fmt = DateText.pattern(locale, DateText.DAY_MONTH_YEAR)
    SwScreen(stringResource(measure.title), onBack = onBack, refreshing = loading, readingLabel = stringResource(R.string.load_loading_history)) {
        if (loading) {
            io.github.excusemi.pulsesquared.ui.design.StoredLoadLine(true)
            return@SwScreen
        }
        // The period: its length, then the dates with a step back and forward.
        FlowRow(Modifier.fillMaxWidth().testTag("detail-ranges"), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            DetailRange.entries.forEach { r ->
                LabelAction(stringResource(r.label), {
                    if (r == DetailRange.CUSTOM) picking = true else period = DetailPeriod.of(r, minOf(period.to, today))
                }, selected = r == period.range)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ period = period.step(-1) }, Modifier.testTag("detail-prev")) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.detail_prev))
            }
            Text(stringResource(R.string.detail_from_to, period.from.format(fmt), period.to.format(fmt)), style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f).testTag("detail-period"))
            IconButton({ period = period.step(1) }, Modifier.testTag("detail-next"), enabled = period.to < today) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.detail_next))
            }
        }
        val units = displayUnits()
        val rows = DetailModel.values(measure, days, nights, period, units)
        val n = period.days
        // What the store keeps: a period that starts before the oldest stored day says so.
        val oldest = DetailModel.oldest(measure, days, nights)
        if (oldest != null && oldest > period.from) Text(stringResource(R.string.detail_kept_from, oldest.format(fmt)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("detail-kept"))
        SwCard(Modifier.testTag("detail-chart")) {
            val avg = DetailModel.average(measure, days, nights, period, today, units)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(stringResource(measure.title), Modifier.weight(1f), dot = measure.color())
                // A day counter with no day before today to average: today's value, labelled so.
                val todayOnly = if (avg == null && measure.counter) rows.firstOrNull { it.date == today }?.value else null
                Text(avg?.let { stringResource(R.string.today_average, measure.text(it, locale, units)) }
                    ?: todayOnly?.let { stringResource(R.string.today_value_today, measure.text(it, locale, units)) } ?: stringResource(R.string.today_no_data),
                    style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val labels = ChartLabels.days(period.to, n, locale, every = DetailModel.labelEvery(n))
            val grid = MaterialTheme.colorScheme.outline
            when (measure) {
                Measure.HEART -> {
                    // Each day's lowest to highest (trusted samples) behind the resting heart rate.
                    val (low, high) = io.github.excusemi.pulsesquared.ui.today.heartBand(hrRanges, period.to, n)
                    HistoryChart(listOf(ChartSeries(rows.map { it.value }, Sw.colors.heart)), ChartKind.LINES,
                        ChartAxes("bpm", labels), Modifier.testTag("detail-heart-chart"), grid = grid, gapColor = grid, height = 220.dp, dots = n <= 31,
                        bands = listOf(io.github.excusemi.pulsesquared.ui.health.history.ChartBand(low, high, io.github.excusemi.pulsesquared.ui.today.heartBandColor())))
                    if (high.any { it != null }) Text(stringResource(R.string.today_hr_band_legend), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Measure.CARDIO -> {
                    // The watch's word on the newest day of the period that has one, over its point.
                    val load = rows.map { it.value }
                    val byDate = days.associateBy { it.date }
                    val mark = io.github.excusemi.pulsesquared.ui.today.cardioWordMark(load, DetailModel.dates(period).map { io.github.excusemi.pulsesquared.ui.stats.cardioShownFeedback(byDate[it.toString()]) })
                    HistoryChart(listOf(ChartSeries(load, Sw.colors.heart)), ChartKind.LINES,
                        ChartAxes(stringResource(R.string.stats_load_unit), labels, yFormat = { v, _ -> String.format(locale, "%.1f", v) }),
                        Modifier.testTag("detail-cardio-chart").semantics { mark?.let { contentDescription = it.label } },
                        grid = grid, gapColor = grid, height = 220.dp, dots = n <= 31, marks = listOfNotNull(mark))
                }
                else -> HistoryChart(listOf(ChartSeries(rows.map { it.value }, measure.color())), if (measure.lines) ChartKind.LINES else ChartKind.BARS,
                    ChartAxes(measure.axisUnit(stringResource(measure.unit), units), labels, yFormat = measureAxis(measure, locale)),
                    Modifier.testTag("detail-measure-chart"), grid = grid, gapColor = grid, height = 220.dp, dots = n <= 31,
                    level = avg?.let { ChartLevel(it, stringResource(R.string.today_average, measure.text(it, locale, units)), MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) })
            }
        }
        // The days, newest first; a tap opens one under its row.
        SectionLabel(stringResource(R.string.detail_per_day))
        val shown = rows.filter { it.value != null || it.date == initialOpen }.reversed()
        if (shown.isEmpty()) {
            SwCard { EmptyLine(stringResource(R.string.detail_period_empty)) }
            return@SwScreen
        }
        SwCard(Modifier.testTag("detail-days")) {
            val dayFmt = DateText.pattern(locale, DateText.WEEKDAY_DAY_MONTH)
            // The cardio load's days also carry the watch's word on that day.
            val words = if (measure == Measure.CARDIO) days.associate { it.date to io.github.excusemi.pulsesquared.ui.stats.cardioShownFeedback(it) } else emptyMap()
            shown.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val isOpen = open == r.date.toString()
                Row(
                    Modifier.fillMaxWidth().testTag("detail-day-${r.date}")
                        .clickable {
                            open = if (isOpen) null else r.date.toString()
                            onSelectDay(if (isOpen) null else r.date)
                        }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(r.date.format(dayFmt).let(DateText::noDots), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    io.github.excusemi.pulsesquared.ui.stats.cardioWord(words[r.date.toString()])?.let {
                        Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 12.dp).testTag("detail-word-${r.date}"))
                    }
                    Text(r.value?.let { measure.text(it, locale, units) } ?: "--", style = SwType.value, color = MaterialTheme.colorScheme.onSurface)
                }
                if (isOpen) {
                    // The day it was opened for may lie under the screen's edge.
                    val inView = androidx.compose.runtime.remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                    if (r.date == initialOpen) androidx.compose.runtime.LaunchedEffect(Unit) { inView.bringIntoView() }
                    androidx.compose.foundation.layout.Column(Modifier.testTag("detail-open-day").bringIntoViewRequester(inView)) { DayDetail(r.date, days, nights, selectedHours, selectedSlots) }
                }
            }
        }
    }
    if (picking) {
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = period.from.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            initialSelectedEndDateMillis = period.to.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                io.github.excusemi.pulsesquared.ui.design.SwTextButton(stringResource(R.string.ok), {
                    val a = state.selectedStartDateMillis
                    val b = state.selectedEndDateMillis ?: a
                    if (a != null && b != null) {
                        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        period = DetailModel.picked(day(a), day(b), today)
                    }
                    picking = false
                }, Modifier.testTag("detail-pick-ok"))
            },
            dismissButton = { io.github.excusemi.pulsesquared.ui.design.SwTextButton(stringResource(R.string.cancel), { picking = false }) },
        ) {
            DateRangePicker(state, Modifier.height(480.dp))
        }
    }
}

/** The units the person picked: energy as the watch shows it (kcal or kJ), distance in km or miles. */
@Composable
fun displayUnits(): DisplayUnits = DisplayUnits(
    kj = io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow(),
    miles = io.github.excusemi.pulsesquared.utils.AppUnits.miles.collectAsState().value,
    hours = stringResource(R.string.sleep_unit_hours),
)

/** The y-axis numbers of a measure: whole numbers, or one decimal with the decimal sign of [locale] for a step under 1. */
fun measureAxis(m: Measure, locale: java.util.Locale): (Float, Float) -> String = { v, step ->
    val whole = step >= 1f || kotlin.math.abs(v - Math.round(v)) < 1e-4f
    val text = if (whole) Math.round(v).toString() else String.format(locale, "%.1f", v)
    if (m == Measure.NIGHT_CHARGE && v > 0f) "+$text" else text
}

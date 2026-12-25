package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.background
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistorySeries
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.history.HrDayRange
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartBand
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.ChartLevel
import io.github.excusemi.pulsesquared.ui.health.history.ChartMark
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import java.text.NumberFormat
import java.time.LocalDate

/*
 * The charts under Trends on Today, all over the one Week/Month choice of the section: steps per day with the period's
 * average on the chart, the heart rate per day (or the cardio load), and the active time per day by category.
 */

/** The mean of the values that are there, rounded; null when none is. */
internal fun periodAverage(values: List<Float?>): Int? = values.filterNotNull().takeIf { it.isNotEmpty() }?.let { Math.round(it.average()).toInt() }

/**
 * Steps per day as bars, the average as a dashed line across them with its value at the right. The average is of the
 * [n] full days before today, as "Last 7 days" has it: today's steps are still counting.
 */
@Composable
fun StepsTrendCard(days: List<DayRow>, today: LocalDate, n: Int, onOpen: (() -> Unit)? = null) {
    val grid = MaterialTheme.colorScheme.outline
    val steps = HistorySeries.days(days, today, n) { it.steps }
    val avg = periodAverage(HistorySeries.days(days, today.minusDays(1), n) { it.steps })
    val count = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0])
    val avgText = avg?.let { stringResource(R.string.today_average, count.format(it)) }
    // The first day: today's steps, labelled so, and no average line.
    val headText = avgText ?: steps.lastOrNull()?.let { stringResource(R.string.today_value_today, count.format(Math.round(it))) }
    SwCard(Modifier.testTag("today-trend-steps"), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.today_steps_per_day), Modifier.weight(1f), dot = Sw.colors.steps)
            Text(headText ?: stringResource(R.string.today_no_data), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onOpen != null) OpenHint()
        }
        HistoryChart(
            listOf(ChartSeries(steps, Sw.colors.steps)), ChartKind.BARS, ChartAxes(stringResource(R.string.today_unit_steps), ChartLabels.days(today, n)),
            grid = grid, gapColor = grid, height = 130.dp,
            level = avg?.let { ChartLevel(it.toFloat(), avgText!!, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) },
        )
    }
}

/** Which of its two charts the heart card under Trends shows. */
enum class HeartTrend { HEART_RATE, CARDIO_LOAD }

/** The light tint of a heart rate range band: a mark, so the measure's colour, well under the line drawn over it. */
@Composable
internal fun heartBandColor() = Sw.colors.heart.copy(alpha = 0.25f)

/**
 * The newest point of a cardio load series ([load]) whose day has the watch's word ([feedback], 1 to 4, same days):
 * its index, or null when no day has both.
 */
internal fun newestCardioPoint(load: List<Float?>, feedback: List<Int?>): Int? =
    load.indices.lastOrNull { load[it] != null && io.github.excusemi.pulsesquared.ui.stats.cardioWord(feedback.getOrNull(it)) != null }

/** The ring on the newest cardio load point with the watch's word over it in ink; null without such a point. */
@Composable
internal fun cardioWordMark(load: List<Float?>, feedback: List<Int?>): ChartMark? {
    val i = newestCardioPoint(load, feedback) ?: return null
    val word = stringResource(io.github.excusemi.pulsesquared.ui.stats.cardioWord(feedback[i])!!)
    return ChartMark(i, load[i]!!, word, Sw.colors.heart, labelColor = MaterialTheme.colorScheme.onSurface)
}

/**
 * Per day of the [n] days to [today], the lowest and highest trusted heart rate of the stored samples ([ranges] by ISO
 * date): a band for [ChartBand]; a day without samples has none.
 */
internal fun heartBand(ranges: Map<String, HrDayRange>, today: LocalDate, n: Int): Pair<List<Float?>, List<Float?>> {
    val dates = (n - 1 downTo 0).map { today.minusDays(it.toLong()).toString() }
    return dates.map { ranges[it]?.low?.toFloat() } to dates.map { ranges[it]?.high?.toFloat() }
}

/**
 * The heart rate per day: each day's lowest to highest (trusted samples) as a band behind the resting heart rate as a
 * line; once the watch has sent a cardio load on two days of the period, a choice between that chart and the cardio
 * load per day.
 */
@Composable
fun HeartTrendCard(
    days: List<DayRow>, today: LocalDate, n: Int, ranges: Map<String, HrDayRange> = emptyMap(),
    initial: HeartTrend = HeartTrend.HEART_RATE, onOpen: ((HeartTrend) -> Unit)? = null,
) {
    val labels = ChartLabels.days(today, n)
    val grid = MaterialTheme.colorScheme.outline
    val byDate = days.associateBy { it.date }
    val period = (n - 1 downTo 0).map { back -> byDate[today.minusDays(back.toLong()).toString()] }
    val load = period.map { it?.cardioRatio }
    val hasLoad = load.count { it != null } >= 2
    var chosen by rememberSaveable { mutableStateOf(initial) }
    val shown = if (hasLoad) chosen else HeartTrend.HEART_RATE
    val locale = LocalConfiguration.current.locales[0]
    SwCard(Modifier.testTag("today-trend-heart"), onClick = onOpen?.let { { it(shown) } }) {
        if (hasLoad) Row(Modifier.fillMaxWidth().testTag("today-trend-heart-choice"), horizontalArrangement = Arrangement.End) {
            LabelAction(stringResource(R.string.today_heart_rate), { chosen = HeartTrend.HEART_RATE }, selected = shown == HeartTrend.HEART_RATE)
            LabelAction(stringResource(R.string.stats_load_title), { chosen = HeartTrend.CARDIO_LOAD }, selected = shown == HeartTrend.CARDIO_LOAD)
        }
        if (shown == HeartTrend.HEART_RATE) {
            val rest = HistorySeries.days(io.github.excusemi.pulsesquared.history.RestHr.cleaned(days), today, n) { it.hrRest }
            val (low, high) = heartBand(ranges, today, n)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(stringResource(R.string.today_resting_and_highest_hr), Modifier.weight(1f), dot = Sw.colors.heart)
                Text(average(rest, R.string.today_rest_average), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (onOpen != null) OpenHint()
            }
            HistoryChart(
                listOf(ChartSeries(rest, Sw.colors.heart)), ChartKind.LINES,
                ChartAxes("bpm", labels), Modifier.testTag("today-trend-heart-chart"), grid = grid, gapColor = grid, height = 130.dp,
                bands = listOf(ChartBand(low, high, heartBandColor())),
            )
            if (high.any { it != null }) Text(stringResource(R.string.today_hr_band_legend), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            SectionLabel(stringResource(R.string.stats_load_chart), dot = Sw.colors.heart, action = onOpen?.let { { OpenHint() } })
            // The watch's word on the newest day that has one, over its point.
            val mark = cardioWordMark(load, period.map { io.github.excusemi.pulsesquared.ui.stats.cardioShownFeedback(it) })
            HistoryChart(
                listOf(ChartSeries(load, Sw.colors.heart)), ChartKind.LINES,
                ChartAxes(stringResource(R.string.stats_load_unit), labels, yFormat = { v, _ -> String.format(locale, "%.1f", v) }),
                Modifier.testTag("today-trend-cardio-chart").semantics { mark?.let { contentDescription = it.label } },
                grid = grid, gapColor = grid, height = 130.dp, marks = listOfNotNull(mark),
            )
        }
    }
}

/** The active time per day as stacked bars of the watch's categories ([ActiveBars]); nothing while no day of the period has any. */
@Composable
fun ActivityTrendCard(activity: DayActivity?, days: List<DayRow>, today: LocalDate, n: Int, onOpen: (() -> Unit)? = null) {
    val c = DayCompare.of(days, today, n, activity)
    if (c.days.none { (it?.activeSeconds ?: 0) > 0 }) return
    val locale = LocalConfiguration.current.locales[0]
    val perDay = c.dates.zip(c.days).filter { it.second != null }.map { (d, a) ->
        "${d.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.WEEKDAY_DAY_MONTH)).let(io.github.excusemi.pulsesquared.i18n.DateText::noDots)} ${dayDuration(a!!.activeSeconds)}"
    }
    val barsDescription = stringResource(R.string.today_day_per_day) + ": " + perDay.joinToString(", ")
    SwCard(Modifier.testTag("today-trend-activity"), onClick = onOpen) {
        SectionLabel(stringResource(R.string.today_day_per_day), action = onOpen?.let { { OpenHint() } })
        ActiveBars(c, today, Modifier.fillMaxWidth().height(128.dp).testTag("today-day-bars").semantics { contentDescription = barsDescription })
        // The parts in the bars, in their order.
        val inBars = BAR_ORDER.filter { p -> c.days.any { (it?.seconds?.get(p) ?: 0) > 0 } }
        FlowRow(Modifier.testTag("today-day-bar-legend"), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            inBars.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(partColor(p)))
                    Spacer(Modifier.width(6.dp))
                    Text(partName(p), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Text(stringResource(R.string.today_day_by_watch), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The sign that a chart opens its history: a small chevron, named for a screen reader. */
@Composable
fun OpenHint() {
    androidx.compose.material3.Icon(
        androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.detail_open),
        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp).testTag("open-hint"),
    )
}

/** The block under the trends (the period's table, the week's insight): always shown, no fold. */
@Composable
fun MoreSection(content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.foundation.layout.Column(Modifier.testTag("today-more"), verticalArrangement = Arrangement.spacedBy(io.github.excusemi.pulsesquared.ui.design.Space.gap), content = content)
}

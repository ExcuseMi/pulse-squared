package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.HistorySeries
import io.github.excusemi.pulsesquared.history.HrvStatus
import io.github.excusemi.pulsesquared.history.NightEvening
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.cardCornerRoom
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLabels
import io.github.excusemi.pulsesquared.ui.health.history.ChartRangeBand
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import java.time.LocalDate

/**
 * The heart rate variability of the [days] evenings up to the last one ([NightEvening.last]): [values] oldest first, null
 * for a night without one; [average] of the nights with one; [status] the last 7 nights against the normal range.
 */
data class HrvTrend(val end: LocalDate, val values: List<Float?>, val average: Int, val status: HrvStatus) {
    companion object {
        /** Null when no night of the period has a heart rate variability. */
        fun of(nights: List<NightRow>, today: LocalDate, days: Int): HrvTrend? {
            val end = NightEvening.last(nights, today)
            val values = HistorySeries.nights(nights, end, days) { n -> n.hrv?.takeIf { it > 0 } }
            val have = values.filterNotNull().takeIf { it.isNotEmpty() } ?: return null
            return HrvTrend(end, values, Math.round(have.average()).toInt(), HrvStatus.of(nights, end))
        }
    }
}

/**
 * The heart rate variability per night as a line, only the nights that have one, over the person's normal range as a
 * band, with the last 7 nights' status above; too few nights: how many more, and no band. Nothing when no night of the
 * period has one. [status]: the line on the last 7 nights, not for an earlier day.
 */
@Composable
fun HrvTrendCard(nights: List<NightRow>, today: LocalDate, days: Int, status: Boolean = true, onOpen: (() -> Unit)? = null) {
    val t = HrvTrend.of(nights, today, days) ?: return
    val locale = LocalConfiguration.current.locales[0]
    val grid = MaterialTheme.colorScheme.outline
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val avgText = stringResource(R.string.today_average, "${t.average} ms")
    val ready = t.status as? HrvStatus.Ready
    val statusText = when (val s = t.status) {
        is HrvStatus.TooFew -> pluralStringResource(R.plurals.sleep_hrv_status_more, s.more, s.more)
        is HrvStatus.Ready -> stringResource(when (s.verdict) {
            HrvStatus.Verdict.BELOW -> R.string.sleep_hrv_status_below
            HrvStatus.Verdict.WITHIN -> R.string.sleep_hrv_status_within
            HrvStatus.Verdict.ABOVE -> R.string.sleep_hrv_status_above
        })
    }
    val bandText = ready?.let { stringResource(R.string.sleep_hrv_band_line, Math.round(it.low).toString(), Math.round(it.high).toString()) }
    SwCard(Modifier.testTag("sleep-hrv-trend"), onClick = onOpen) {
        Row(Modifier.cardCornerRoom(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.sleep_hrv_per_night), Modifier.weight(1f), dot = Sw.colors.sleep, ends = false)
            Text(avgText, style = SwType.small, color = ink)
        }
        if (status) Text(statusText, Modifier.testTag("sleep-hrv-status"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        HistoryChart(
            listOf(ChartSeries(t.values, Sw.colors.sleep)), ChartKind.LINES,
            ChartAxes("ms", ChartLabels.days(t.end, days, locale)),
            Modifier.testTag("sleep-hrv-chart").semantics { contentDescription = listOfNotNull(avgText, statusText.takeIf { status }, bandText).joinToString(", ") },
            grid = grid, gapColor = grid, height = 130.dp,
            rangeBand = ready?.let { ChartRangeBand(it.low, it.high, Sw.colors.sleep.copy(alpha = 0.18f)) },
        )
        bandText?.let { Text(it, style = SwType.small, color = ink) }
    }
}

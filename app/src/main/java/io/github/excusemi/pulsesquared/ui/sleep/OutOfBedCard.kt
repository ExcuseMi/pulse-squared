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
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.DateText
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLevel
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.wakeup.OutOfBed
import io.github.excusemi.pulsesquared.wakeup.OutOfBedDay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The out of bed of the morning [date] (its alarm on that day), if one was decided. */
fun outOfBedOn(days: List<OutOfBedDay>, date: String, zone: ZoneId = ZoneId.systemDefault()): OutOfBedDay? =
    days.firstOrNull { it.alarm.atZone(zone).toLocalDate().toString() == date }

/**
 * The last [OutOfBed.KEEP] alarm mornings, oldest first: minutes from the alarm to out of bed (null: not seen), each
 * morning's date and the average of those seen; null when none was seen.
 */
data class OutOfBedTrend(val minutes: List<Float?>, val dates: List<LocalDate>, val average: Int) {
    companion object {
        fun of(days: List<OutOfBedDay>, zone: ZoneId = ZoneId.systemDefault()): OutOfBedTrend? {
            val shown = days.sortedBy { it.alarm }.takeLast(OutOfBed.KEEP)
            val have = shown.mapNotNull { it.minutes }.takeIf { it.isNotEmpty() } ?: return null
            return OutOfBedTrend(shown.map { it.minutes?.toFloat() }, shown.map { it.alarm.atZone(zone).toLocalDate() }, Math.round(have.average()).toInt())
        }
    }
}

@Composable
private fun clock(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
    at.atZone(zone).let { ClockText.time(it.hour, it.minute, io.github.excusemi.pulsesquared.i18n.hour24()) }

/** "Out of bed 08:55, 55 min after the alarm (2 snoozes)"; not seen: said so. */
@Composable
fun outOfBedText(d: OutOfBedDay): String {
    val out = d.out ?: return stringResource(R.string.sleep_out_of_bed_not_seen, OutOfBed.CAP.toHours().toInt())
    val line = stringResource(R.string.sleep_out_of_bed_line, clock(out), (d.minutes ?: 0L).toInt())
    return if (d.snoozes == 0) line else line + " " + pluralStringResource(R.plurals.sleep_out_of_bed_snoozes, d.snoozes, d.snoozes)
}

/** The night card's row: out of bed after that morning's alarm. */
@Composable
fun OutOfBedLine(d: OutOfBedDay) {
    Text(outOfBedText(d), Modifier.testTag("sleep-out-of-bed"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
}

/** Minutes from the alarm to out of bed per alarm morning as bars, with the average as a level; nothing until one is seen. */
@Composable
fun OutOfBedTrendCard(days: List<OutOfBedDay>) {
    val t = OutOfBedTrend.of(days) ?: return
    val locale = LocalConfiguration.current.locales[0]
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val avgText = stringResource(R.string.today_average, "${t.average} min")
    val n = t.minutes.size
    // The first, the middle and the last morning by date: the mornings are not every day.
    val labels = t.dates.mapIndexed { i, d -> if (i == 0 || i == n - 1 || (n > 4 && i == n / 2)) d.format(DateText.pattern(locale, DateText.DAY_MONTH)) else null }
    val note = pluralStringResource(R.plurals.sleep_out_of_bed_trend_note, n, n)
    SwCard(Modifier.testTag("sleep-out-of-bed-trend")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.sleep_out_of_bed_trend), Modifier.weight(1f), dot = Sw.colors.sleep)
            Text(avgText, style = SwType.small, color = ink)
        }
        Text(note, style = SwType.small, color = ink)
        HistoryChart(
            listOf(ChartSeries(t.minutes, Sw.colors.sleep)), ChartKind.BARS, ChartAxes("min", labels),
            Modifier.testTag("sleep-out-of-bed-chart").semantics { contentDescription = "$note, $avgText" },
            grid = MaterialTheme.colorScheme.outline, gapColor = MaterialTheme.colorScheme.outline, height = 130.dp,
            level = ChartLevel(t.average.toFloat(), avgText, ink.copy(alpha = 0.6f)),
        )
    }
}

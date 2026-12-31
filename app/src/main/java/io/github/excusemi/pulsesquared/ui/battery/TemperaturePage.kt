package io.github.excusemi.pulsesquared.ui.battery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.TemperatureChart
import io.github.excusemi.pulsesquared.battery.TemperatureRange
import io.github.excusemi.pulsesquared.battery.TemperatureReading
import io.github.excusemi.pulsesquared.battery.TemperatureUnits
import io.github.excusemi.pulsesquared.battery.WatchTemperature
import io.github.excusemi.pulsesquared.i18n.DateText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.device.CardBlock
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartBand
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLegend
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.ChartTime
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import io.github.excusemi.pulsesquared.ui.health.history.rememberChartZoom
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the Watch temperature page shows: the watch's own temperatures ([WatchTemperature]), oldest first, up to [nowMs]. */
data class TemperaturePageUi(
    val temperatures: List<TemperatureReading> = emptyList(),
    val nowMs: Long = System.currentTimeMillis(),
    /** Temperatures in Fahrenheit ([io.github.excusemi.pulsesquared.utils.AppTemperature]). */
    val fahrenheit: Boolean = false,
)

const val TEMPERATURE_TAG = "battery-temperature"
const val TEMPERATURE_NOTE_TAG = "battery-temperature-note"
const val TEMPERATURE_TITLE_TAG = "battery-temperature-title"

/** The Watch temperature page of the opened watch (the last one while none is connected), from the Watch tab. */
@Composable
fun TemperatureScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val key = remember { runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context) }.getOrDefault("") }
    val kept by WatchTemperature.kept.collectAsState()
    // Null until read: the page never says "not enough readings" first.
    val temperatures by produceState<List<TemperatureReading>?>(null, key, kept) {
        value = withContext(Dispatchers.IO) { WatchTemperature.readings(context, key) }
    }
    val nowMs = remember(kept) { System.currentTimeMillis() }
    val fahrenheit = io.github.excusemi.pulsesquared.utils.AppTemperature.fahrenheitNow()
    temperatures?.let { TemperatureContent(TemperaturePageUi(it, nowMs, fahrenheit), onBack) }
        ?: SwScreen(stringResource(R.string.battery_temperature_title), onBack = onBack) {}
}

/**
 * The watch's own temperature, a technical detail, over 24 hours (the readings themselves), 7 days (hourly averages) or
 * 30 days (each day's lowest to highest with its average), with the lowest and highest reading of that span, in the
 * phone's unit. Less data than the span starts at the first reading ("Since 5 Dec").
 */
@Composable
fun TemperatureContent(ui: TemperaturePageUi, onBack: () -> Unit = {}, zone: ZoneId = ZoneId.systemDefault()) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val locale = LocalConfiguration.current.locales[0]
    var range by rememberSaveable { mutableStateOf(TemperatureRange.DAY) }
    val chart = remember(ui.temperatures, ui.nowMs, ui.fahrenheit, range, zone) {
        TemperatureChart.of(ui.temperatures, ui.nowMs, ui.fahrenheit, range, zone)
    }
    SwScreen(stringResource(R.string.battery_temperature_title), onBack = onBack) { GroupCard(rows = listOf { CardBlock {
        // A narrow phone with large text: the last one goes to the next line, never cut off.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TemperatureRange.entries.forEach { r ->
                val label = when (r) {
                    TemperatureRange.DAY -> pluralStringResource(R.plurals.battery_range_hours, 24, 24)
                    TemperatureRange.WEEK -> pluralStringResource(R.plurals.battery_range_days, 7, 7)
                    TemperatureRange.MONTH -> pluralStringResource(R.plurals.battery_range_days, 30, 30)
                }
                SwChip(label, range == r) { range = r }
            }
        }
        if (chart == null) {
            Column(Modifier.testTag(TEMPERATURE_TAG)) { EmptyLine(stringResource(R.string.battery_temperature_none)) }
            return@CardBlock
        }
        Text(temperatureTitle(chart, zone, locale), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(TEMPERATURE_TITLE_TAG))
        val line = MaterialTheme.colorScheme.primary
        val band = line.copy(alpha = 0.25f)
        val month = chart.range == TemperatureRange.MONTH
        val zoom = rememberChartZoom(range)
        val h24 = hour24()
        HistoryChart(
            listOf(ChartSeries(chart.values, line)),
            ChartKind.LINES,
            ChartAxes(TemperatureUnits.symbol(ui.fahrenheit), chart.labels(zone, locale)),
            modifier = Modifier.testTag(TEMPERATURE_TAG),
            grid = MaterialTheme.colorScheme.outlineVariant,
            gapColor = Color.Transparent,
            // The readings themselves, or few slots: a dot each, so a lone reading shows too.
            dots = chart.slots <= 48 || chart.range == TemperatureRange.DAY,
            height = 150.dp,
            bands = if (month) listOf(ChartBand(chart.lows, chart.highs, band)) else emptyList(),
            // Readings come with the syncs, not on the quarter hour: the line runs on over a missed slot or two.
            joinUpTo = if (month) 0 else 2,
            zoom = zoom,
            time = ChartTime(zone, locale, h24, chart::slotStart),
        )
        if (month) ChartLegend(listOf(
            stringResource(R.string.battery_temperature_legend_mean) to line,
            stringResource(R.string.battery_temperature_legend_range) to band,
        ))
        StatRow(stringResource(R.string.battery_temperature_low), TemperatureUnits.text(chart.low.celsius, ui.fahrenheit))
        StatRow(stringResource(R.string.battery_temperature_high), TemperatureUnits.text(chart.high.celsius, ui.fahrenheit))
        Text(stringResource(R.string.battery_temperature_note), style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag(TEMPERATURE_NOTE_TAG))
    } }) }
}

/** "Last 24 hours", "Last 7 days"; with less data than that "Since 09:15" (24 hours) or "Since 5 Dec". */
@Composable
private fun temperatureTitle(chart: TemperatureChart, zone: ZoneId, locale: java.util.Locale): String {
    if (!chart.since) return when (chart.range) {
        TemperatureRange.DAY -> pluralStringResource(R.plurals.battery_temperature_last_hours, 24, 24)
        TemperatureRange.WEEK -> pluralStringResource(R.plurals.battery_temperature_last_days, 7, 7)
        TemperatureRange.MONTH -> pluralStringResource(R.plurals.battery_temperature_last_days, 30, 30)
    }
    val at = Instant.ofEpochMilli(chart.firstMs).atZone(zone)
    val text = if (chart.range == TemperatureRange.DAY) {
        at.format(java.time.format.DateTimeFormatter.ofPattern(if (hour24()) "HH:mm" else "h:mm a", locale))
    } else at.format(DateText.pattern(locale, DateText.DAY_MONTH)).trimEnd('.')
    return stringResource(R.string.battery_temperature_since, text)
}

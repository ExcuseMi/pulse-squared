package io.github.excusemi.pulsesquared.ui.battery

import io.github.excusemi.pulsesquared.ui.health.history.ChartLevel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryDay
import io.github.excusemi.pulsesquared.battery.BatteryLevelChart
import io.github.excusemi.pulsesquared.battery.BatteryView
import io.github.excusemi.pulsesquared.battery.Charging
import io.github.excusemi.pulsesquared.battery.ChargingInfo
import io.github.excusemi.pulsesquared.battery.SolarBattery
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.battery.SolarStatus
import io.github.excusemi.pulsesquared.battery.BatteryDirection
import io.github.excusemi.pulsesquared.battery.BatteryDrainChart
import io.github.excusemi.pulsesquared.battery.BatteryEstimate
import io.github.excusemi.pulsesquared.battery.BatteryTrend
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryPage
import io.github.excusemi.pulsesquared.battery.BatteryReading
import io.github.excusemi.pulsesquared.battery.BatteryTexts
import io.github.excusemi.pulsesquared.battery.BatteryTone
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.battery.TemperatureChart
import io.github.excusemi.pulsesquared.battery.TemperatureRange
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.StatRow
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.device.CardBlock
import io.github.excusemi.pulsesquared.ui.devices.SeenText
import io.github.excusemi.pulsesquared.ui.health.history.ChartAxes
import io.github.excusemi.pulsesquared.ui.health.history.ChartKind
import io.github.excusemi.pulsesquared.ui.health.history.ChartLegend
import io.github.excusemi.pulsesquared.ui.health.history.ChartMark
import io.github.excusemi.pulsesquared.ui.health.history.ChartRangeBand
import io.github.excusemi.pulsesquared.ui.health.history.ChartSeries
import io.github.excusemi.pulsesquared.ui.health.history.HistoryChart
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the Battery page shows: the battery now (null: never read), its stored readings and the notification switch. */
data class BatteryPageUi(
    val now: BatteryNow? = null,
    val readings: List<BatteryReading> = emptyList(),
    val nowMs: Long = System.currentTimeMillis(),
    /** "Notify when almost empty" ([WatchBattery.soonNotification]). */
    val notify: Boolean = true,
    /** The daily summaries, kept forever ([WatchBattery.days]). */
    val days: List<BatteryDay> = emptyList(),
    /** How the watch charges; null: [now]'s, else unknown. */
    val charging: ChargingInfo? = null,
    /** The watch's own temperatures ([io.github.excusemi.pulsesquared.battery.WatchTemperature]), oldest first. */
    val temperatures: List<io.github.excusemi.pulsesquared.battery.TemperatureReading> = emptyList(),
    /** Temperatures in Fahrenheit ([io.github.excusemi.pulsesquared.utils.AppTemperature]). */
    val fahrenheit: Boolean = false,
) {
    val chargingNow: ChargingInfo? get() = charging ?: now?.charging
    /** The page this watch gets: the level kept by light (solar) or the drain. */
    val view: BatteryView get() = BatteryView.of(chargingNow)
}

const val BATTERY_STATUS_TAG = "battery-status"
const val BATTERY_LEVEL_CHART_TAG = "battery-level-chart"
const val BATTERY_NO_BLUETOOTH_TAG = "battery-no-bluetooth"

/** "Kept charged by light", "Lower than usual: give it some light", ...; a watch with a cable may be charged too. */
fun solarStatusText(res: android.content.res.Resources, status: SolarStatus, cable: Boolean): String = res.getString(when (status) {
    SolarStatus.STEADY -> R.string.battery_solar_steady
    SolarStatus.TRENDING_DOWN -> if (cable) R.string.battery_solar_down_cable else R.string.battery_solar_down
    SolarStatus.LOW -> if (cable) R.string.battery_solar_low_cable else R.string.battery_solar_low
})

/** The days of the drain chart to choose from. */
val DRAIN_RANGES = listOf(30, 90, 365)

const val BATTERY_DRAIN_TAG = "battery-drain"
const val BATTERY_DRAIN_TREND_TAG = "battery-drain-trend"

/** "about 6%" or "under 1%": never finer than whole points, the levels some watches report are coarse. */
fun drainText(res: android.content.res.Resources, perDay: Double): String =
    BatteryTrend.whole(perDay).let { if (it < 1) res.getString(R.string.battery_drain_under_one, *emptyArray<Any>()) else res.getString(R.string.battery_drain_about, it) }

/** "About 6% per day, up from about 4% last month"; null without enough measured. */
fun drainTrendText(res: android.content.res.Resources, t: BatteryTrend?): String? {
    t ?: return null
    val now = drainText(res, t.now)
    val before = t.before?.let { drainText(res, it) }
    val line = when (t.direction) {
        BatteryDirection.UP -> res.getString(R.string.battery_drain_up, now, before)
        BatteryDirection.DOWN -> res.getString(R.string.battery_drain_down, now, before)
        BatteryDirection.SAME -> res.getString(R.string.battery_drain_same, now)
        null -> res.getString(R.string.battery_drain_line, now)
    }
    return line.replaceFirstChar { it.titlecase() }
}

/** The days of the chart to choose from; the estimate looks at [BatteryEstimate.WINDOW_DAYS]. */
val BATTERY_RANGES = listOf(7, BatteryEstimate.WINDOW_DAYS, 30)

const val BATTERY_CHART_TAG = "battery-chart"
const val BATTERY_EMPTY_TAG = "battery-empty"
const val BATTERY_PROJECTION_TAG = "battery-projection"
const val BATTERY_BASIS_TAG = "battery-basis"

/** The Battery page of the opened watch (the last one while none is connected). */
@Composable
fun BatteryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val key = remember { runCatching { io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context) }.getOrDefault("") }
    val all by WatchBattery.byWatch.collectAsState()
    val now = all[key]
    // Read again after each battery read: the chart follows the watch.
    val readings by produceState(emptyList<BatteryReading>(), key, now) {
        value = withContext(Dispatchers.IO) { WatchBattery.readings(context, key) }
    }
    val days by produceState(emptyList<BatteryDay>(), key, now) {
        value = withContext(Dispatchers.IO) { WatchBattery.days(context, key) }
    }
    val charging by produceState(now?.charging, key, now) {
        value = now?.charging ?: withContext(Dispatchers.IO) { WatchBattery.chargingOf(context, key) }
    }
    val kept by io.github.excusemi.pulsesquared.battery.WatchTemperature.kept.collectAsState()
    val temperatures by produceState(emptyList<io.github.excusemi.pulsesquared.battery.TemperatureReading>(), key, kept) {
        value = withContext(Dispatchers.IO) { io.github.excusemi.pulsesquared.battery.WatchTemperature.readings(context, key) }
    }
    val fahrenheit = io.github.excusemi.pulsesquared.utils.AppTemperature.fahrenheitNow()
    val nowMs = remember(now, kept) { System.currentTimeMillis() }
    var notify by remember { mutableStateOf(WatchBattery.soonNotification(context)) }
    BatteryContent(BatteryPageUi(now, readings, nowMs, notify, days, charging, temperatures, fahrenheit), onBack = onBack, onNotify = { notify = it; WatchBattery.setSoonNotification(context, it) })
}

@Composable
fun BatteryContent(
    ui: BatteryPageUi,
    onBack: () -> Unit = {},
    onNotify: (Boolean) -> Unit = {},
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val res = LocalContext.current.resources
    val locale = LocalConfiguration.current.locales[0]
    var days by rememberSaveable { mutableIntStateOf(BatteryEstimate.WINDOW_DAYS) }
    val page = remember(ui.now, ui.readings, ui.nowMs, days) { BatteryPage.of(ui.now, ui.readings, ui.nowMs, days) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val cable = ui.chargingNow?.charging == Charging.SOLAR_USB
    val solarStatus = remember(ui.now, ui.readings, ui.nowMs, ui.view) {
        if (ui.view == BatteryView.LEVEL) SolarBattery.status(ui.readings, ui.nowMs, SolarBattery.lowMark(ui.now?.family?.low)) else null
    }
    SwScreen(stringResource(R.string.battery_page_title), onBack = onBack) {
        GroupCard(rows = listOf { CardBlock {
            val now = ui.now
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (now != null) {
                    BatteryGlyph(now, width = 40.dp)
                    Spacer(Modifier.width(14.dp))
                }
                Column {
                    // The level in ink, its colour on the glyph only; the H5600's as the watch shows it ("High", "4 bars" .. "Low").
                    Text(now?.let { BatteryTexts.level(res, it) } ?: "--", style = SwType.big, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("battery-level"))
                    if (ui.view == BatteryView.LEVEL) {
                        // Light keeps it up (solar, or solar and cable): how the level stands, never days left.
                        val asks = now?.takeIf { it.steps && it.chargeNow }
                        val steady = solarStatus == SolarStatus.STEADY
                        val text = when {
                            asks != null -> BatteryTexts.lowTitle(res, asks, level = false)
                            // An H5600 is charged by cable too: light is named only where it is what kept the level.
                            steady && now?.steps == true && !SolarBattery.keptByLight(ui.readings, ui.nowMs) -> null
                            else -> solarStatus?.let { solarStatusText(res, it, cable) }
                        }
                        text?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(BATTERY_STATUS_TAG),
                                color = if (steady && asks == null) muted else MaterialTheme.colorScheme.onSurface)
                        }
                    } else (BatteryTexts.left(res, now?.life) ?: BatteryTexts.life(res, now?.life))?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.testTag("battery-life"))
                    }
                }
            }
            if (now != null) {
                val today = Instant.ofEpochMilli(ui.nowMs).atZone(zone).toLocalDate()
                StatRow(stringResource(R.string.battery_last_reading),
                    SeenText.of(now.atMs, today, zone, locale, stringResource(R.string.battery_chip_yesterday), io.github.excusemi.pulsesquared.i18n.hour24()))
            }
        } })
        if (ui.view == BatteryView.LEVEL) {
            SectionLabel(stringResource(R.string.battery_over_time))
            GroupCard(rows = listOf { CardBlock { LevelCard(ui, zone, muted) } })
            if (cable) SoonSwitch(ui, onNotify)
            TemperatureSection(ui, zone, muted)
            return@SwScreen
        }
        SectionLabel(stringResource(R.string.battery_over_time))
        GroupCard(rows = listOf { CardBlock {
            val chart = page.chart
            if (chart == null) {
                Column(Modifier.testTag(BATTERY_EMPTY_TAG)) { EmptyLine(stringResource(R.string.battery_no_readings)) }
                return@CardBlock
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BATTERY_RANGES.forEach { n -> SwChip(androidx.compose.ui.res.pluralStringResource(R.plurals.battery_range_days, n, n), days == n) { days = n } }
            }
            val line = MaterialTheme.colorScheme.primary
            val projection = page.projection
            val zoom = io.github.excusemi.pulsesquared.ui.health.history.rememberChartZoom(days)
            val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
            HistoryChart(
                listOf(ChartSeries(chart.level, line, tones = batteryChartTones(false, ui.now?.family?.low)), ChartSeries(chart.projection, muted, dashed = true)),
                ChartKind.LINES,
                ChartAxes("%", chart.dayLabels(zone, locale)),
                modifier = Modifier.testTag(BATTERY_CHART_TAG),
                grid = MaterialTheme.colorScheme.outlineVariant,
                // The days before the first reading stay empty: no tick per slot.
                gapColor = Color.Transparent,
                dots = false,
                // A ring where the way down reaches empty; a faint line at now, between what was read and what is expected.
                marks = if (projection != null) listOf(ChartMark(chart.slots - 1, 0f, "", muted)) else emptyList(),
                vLines = if (projection != null) listOf((chart.nowSlot + 0.5f) / chart.slots) else emptyList(),
                height = 180.dp,
                range = 0f to 100f,
                zoom = zoom,
                time = io.github.excusemi.pulsesquared.ui.health.history.ChartTime(zone, locale, h24, chart::slotMs),
            )
            if (projection != null) {
                ChartLegend(listOf(
                    // The colour the line has now.
                    stringResource(R.string.battery_legend_level) to (ui.now?.let { batteryToneColor(BatteryTone.of(it.percent, false, it.family?.low)) } ?: line),
                    BatteryTexts.emptyAround(res, projection.emptyAtMs, zone, locale) to muted,
                ), Modifier.testTag(BATTERY_PROJECTION_TAG))
            }
            page.basis?.let { Text(BatteryTexts.basis(res, it), style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag(BATTERY_BASIS_TAG)) }
        } })
        // No drain measured on any day: no section (the estimate above says what there is).
        if (ui.days.any { it.drainMs > 0 }) {
            SectionLabel(stringResource(R.string.battery_drain_title))
            GroupCard(rows = listOf { CardBlock { DrainCard(ui, zone, muted) } })
        }
        SoonSwitch(ui, onNotify)
        TemperatureSection(ui, zone, muted)
    }
}

const val BATTERY_TEMPERATURE_TAG = "battery-temperature"
const val BATTERY_TEMPERATURE_NOTE_TAG = "battery-temperature-note"
const val BATTERY_TEMPERATURE_TITLE_TAG = "battery-temperature-title"

/**
 * The watch's own temperature, a technical detail at the end of the page, over 24 hours (the readings themselves), 7
 * days (hourly averages) or 30 days (each day's lowest to highest with its average), with the lowest and highest
 * reading of that span, in the phone's unit. Less data than the span starts at the first reading ("Since 5 Dec").
 * Nothing without a single reading.
 */
@Composable
private fun TemperatureSection(ui: BatteryPageUi, zone: ZoneId, muted: Color) {
    if (ui.temperatures.isEmpty()) return
    val locale = LocalConfiguration.current.locales[0]
    var range by rememberSaveable { mutableStateOf(TemperatureRange.DAY) }
    val chart = remember(ui.temperatures, ui.nowMs, ui.fahrenheit, range, zone) {
        TemperatureChart.of(ui.temperatures, ui.nowMs, ui.fahrenheit, range, zone)
    }
    SectionLabel(stringResource(R.string.battery_temperature_title))
    GroupCard(rows = listOf { CardBlock {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TemperatureRange.entries.forEach { r ->
                val label = when (r) {
                    TemperatureRange.DAY -> androidx.compose.ui.res.pluralStringResource(R.plurals.battery_range_hours, 24, 24)
                    TemperatureRange.WEEK -> androidx.compose.ui.res.pluralStringResource(R.plurals.battery_range_days, 7, 7)
                    TemperatureRange.MONTH -> androidx.compose.ui.res.pluralStringResource(R.plurals.battery_range_days, 30, 30)
                }
                SwChip(label, range == r) { range = r }
            }
        }
        if (chart == null) {
            Column(Modifier.testTag(BATTERY_TEMPERATURE_TAG)) { EmptyLine(stringResource(R.string.battery_temperature_none)) }
            return@CardBlock
        }
        Text(temperatureTitle(chart, zone, locale), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(BATTERY_TEMPERATURE_TITLE_TAG))
        val line = MaterialTheme.colorScheme.primary
        val band = line.copy(alpha = 0.25f)
        val month = chart.range == TemperatureRange.MONTH
        val zoom = io.github.excusemi.pulsesquared.ui.health.history.rememberChartZoom(range)
        val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
        HistoryChart(
            listOf(ChartSeries(chart.values, line)),
            ChartKind.LINES,
            ChartAxes(io.github.excusemi.pulsesquared.battery.TemperatureUnits.symbol(ui.fahrenheit), chart.labels(zone, locale)),
            modifier = Modifier.testTag(BATTERY_TEMPERATURE_TAG),
            grid = MaterialTheme.colorScheme.outlineVariant,
            gapColor = Color.Transparent,
            // The readings themselves, or few slots: a dot each, so a lone reading shows too.
            dots = chart.slots <= 48 || chart.range == TemperatureRange.DAY,
            height = 150.dp,
            bands = if (month) listOf(io.github.excusemi.pulsesquared.ui.health.history.ChartBand(chart.lows, chart.highs, band)) else emptyList(),
            // Readings come with the syncs, not on the quarter hour: the line runs on over a missed slot or two.
            joinUpTo = if (month) 0 else 2,
            zoom = zoom,
            time = io.github.excusemi.pulsesquared.ui.health.history.ChartTime(zone, locale, h24, chart::slotStart),
        )
        if (month) ChartLegend(listOf(
            stringResource(R.string.battery_temperature_legend_mean) to line,
            stringResource(R.string.battery_temperature_legend_range) to band,
        ))
        StatRow(stringResource(R.string.battery_temperature_low), io.github.excusemi.pulsesquared.battery.TemperatureUnits.text(chart.low.celsius, ui.fahrenheit))
        StatRow(stringResource(R.string.battery_temperature_high), io.github.excusemi.pulsesquared.battery.TemperatureUnits.text(chart.high.celsius, ui.fahrenheit))
        Text(stringResource(R.string.battery_temperature_note), style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag(BATTERY_TEMPERATURE_NOTE_TAG))
    } })
}

/** "Last 24 hours", "Last 7 days"; with less data than that "Since 09:15" (24 hours) or "Since 5 Dec". */
@Composable
private fun temperatureTitle(chart: TemperatureChart, zone: ZoneId, locale: java.util.Locale): String {
    if (!chart.since) return when (chart.range) {
        TemperatureRange.DAY -> androidx.compose.ui.res.pluralStringResource(R.plurals.battery_temperature_last_hours, 24, 24)
        TemperatureRange.WEEK -> androidx.compose.ui.res.pluralStringResource(R.plurals.battery_temperature_last_days, 7, 7)
        TemperatureRange.MONTH -> androidx.compose.ui.res.pluralStringResource(R.plurals.battery_temperature_last_days, 30, 30)
    }
    val at = Instant.ofEpochMilli(chart.firstMs).atZone(zone)
    val text = if (chart.range == TemperatureRange.DAY) {
        at.format(java.time.format.DateTimeFormatter.ofPattern(if (io.github.excusemi.pulsesquared.i18n.hour24()) "HH:mm" else "h:mm a", locale))
    } else at.format(io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH)).trimEnd('.')
    return stringResource(R.string.battery_temperature_since, text)
}

/** "Notify when almost empty": by the days left, or by the level for a solar and cable watch (1 bar or Low). */
@Composable
private fun SoonSwitch(ui: BatteryPageUi, onNotify: (Boolean) -> Unit) {
    SectionLabel(stringResource(R.string.battery_notification))
    val sub = if (ui.now?.steps == true || ui.chargingNow?.charging == Charging.SOLAR_USB) R.string.battery_soon_sub_level else R.string.battery_soon_sub
    GroupCard(rows = listOf {
        SettingSwitchRow(RowText(stringResource(R.string.battery_soon_title), stringResource(sub)), ui.notify, onNotify)
    })
}

/**
 * The level over time of a watch that light keeps charged: a line of each day's level over 30, 90 or 365 days (on the
 * watch's own scale for the H5600 family: Low, 1 to 4, High), in the colours of the battery glyph, and why there is no
 * drain. An H5600 has a zone from Low down, "No Bluetooth", whatever its level was: there it drops off the phone.
 */
@Composable
private fun LevelCard(ui: BatteryPageUi, zone: ZoneId, muted: Color) {
    val locale = LocalConfiguration.current.locales[0]
    val today = Instant.ofEpochMilli(ui.nowMs).atZone(zone).toLocalDate()
    val cable = ui.chargingNow?.charging == Charging.SOLAR_USB
    val steps = ui.now?.steps == true
    val res = LocalContext.current.resources
    var n by rememberSaveable { mutableIntStateOf(DRAIN_RANGES.first()) }
    val chart = remember(ui.days, today, n, locale, steps) { BatteryLevelChart.of(ui.days, today, n, locale, steps) }
    // A narrow phone with large text: the last one goes to the next line, never cut off.
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DRAIN_RANGES.forEach { d -> SwChip(androidx.compose.ui.res.pluralStringResource(R.plurals.battery_range_days, d, d), n == d) { n = d } }
    }
    if (chart == null) {
        Column(Modifier.testTag(BATTERY_EMPTY_TAG)) { EmptyLine(stringResource(R.string.battery_no_readings)) }
    } else {
        val line = MaterialTheme.colorScheme.primary
        val zoom = io.github.excusemi.pulsesquared.ui.health.history.rememberChartZoom(n)
        val from = today.minusDays(n - 1L)
        val spoken = ui.now?.takeIf { steps }?.let { stringResource(R.string.battery_level_chart_spoken, BatteryTexts.level(res, it)) }
        HistoryChart(
            listOf(ChartSeries(chart.level, line, tones = batteryChartTones(steps, ui.now?.family?.low))),
            ChartKind.LINES,
            // The H5600's steps: a line at each, named as the watch names it (Low, 1 to 4, High); CHG is never kept.
            if (steps) ChartAxes("", chart.labels, yFormat = { v, _ -> BatteryScale.axis(res, Math.round(v)) }, yStep = 1f) else ChartAxes("%", chart.labels),
            modifier = Modifier.testTag(BATTERY_LEVEL_CHART_TAG).then(if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier),
            grid = MaterialTheme.colorScheme.outlineVariant,
            gapColor = Color.Transparent,
            dots = false,
            height = if (steps) 200.dp else 180.dp,
            // One step under Low, without a name on the axis: the room of the zone.
            range = if (steps) (BatteryScale.LOW - 1f) to BatteryScale.HIGH.toFloat() else 0f to 100f,
            // Grey, not red: 1 bar is red on the line just above it.
            rangeBand = if (steps) ChartRangeBand(BatteryScale.LOW - 1f, BatteryScale.LOW.toFloat(), muted.copy(alpha = 0.16f),
                stringResource(R.string.battery_no_bluetooth), edge = muted, labelColor = MaterialTheme.colorScheme.onSurface) else null,
            zoom = zoom,
            time = io.github.excusemi.pulsesquared.ui.health.history.ChartTime(zone, locale, io.github.excusemi.pulsesquared.i18n.hour24()) { i ->
                from.plusDays(i.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
            },
        )
        if (steps) Text(stringResource(R.string.battery_no_bluetooth_note), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag(BATTERY_NO_BLUETOOTH_TAG))
    }
    Text(stringResource(if (cable) R.string.battery_solar_note_cable else R.string.battery_solar_note), style = MaterialTheme.typography.bodySmall, color = muted)
}

/** The drain per day: the trend in words, the bars of the chosen range with the average across them, and what they leave out. */
@Composable
private fun DrainCard(ui: BatteryPageUi, zone: ZoneId, muted: Color) {
    val res = LocalContext.current.resources
    val locale = LocalConfiguration.current.locales[0]
    val today = Instant.ofEpochMilli(ui.nowMs).atZone(zone).toLocalDate()
    var n by rememberSaveable { mutableIntStateOf(DRAIN_RANGES.first()) }
    val chart = remember(ui.days, today, n, locale) { BatteryDrainChart.of(ui.days, today, n, locale) }
    val trend = remember(ui.days, today) { BatteryTrend.of(ui.days, today) }
    if (chart == null && trend == null) {
        Column(Modifier.testTag(BATTERY_DRAIN_TAG)) { EmptyLine(stringResource(R.string.battery_drain_none)) }
        return
    }
    drainTrendText(res, trend)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag(BATTERY_DRAIN_TREND_TAG)) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DRAIN_RANGES.forEach { d -> SwChip(androidx.compose.ui.res.pluralStringResource(R.plurals.battery_range_days, d, d), n == d) { n = d } }
    }
    if (chart == null) {
        EmptyLine(stringResource(R.string.battery_drain_none))
        return
    }
    HistoryChart(
        listOf(ChartSeries(chart.bars, MaterialTheme.colorScheme.onSurfaceVariant)),
        ChartKind.BARS,
        ChartAxes("%", chart.labels),
        modifier = Modifier.testTag(BATTERY_DRAIN_TAG),
        grid = MaterialTheme.colorScheme.outlineVariant,
        gapColor = Color.Transparent,
        height = 150.dp,
        level = chart.average?.let { ChartLevel(it, stringResource(R.string.today_average, "${Math.round(it)}%"), muted.copy(alpha = 0.6f)) },
    )
    Text(stringResource(if (chart.weekly) R.string.battery_drain_note_weekly else R.string.battery_drain_note), style = MaterialTheme.typography.bodySmall, color = muted)
}

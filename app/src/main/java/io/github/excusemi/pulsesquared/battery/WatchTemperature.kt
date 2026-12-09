package io.github.excusemi.pulsesquared.battery

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.WatchDataTap
import timber.log.Timber

/** One temperature of the watch's own sensor, in whole degrees Celsius. */
data class TemperatureReading(val atMs: Long, val celsius: Int)

/**
 * The temperature in a `0x28` answer or notice (code byte first): frame position 2, a signed byte in whole degrees
 * Celsius (`28 05 1F 00 00 FA 00 00 00 00`: 31 °C). The watch's own sensor, so warmed by the wrist. Null for another
 * code, a short frame or a value outside -40..80. Pure.
 */
object WatchTemperatureFrame {
    const val CODE = 0x28
    const val POSITION = 2
    val RANGE = -40..80

    fun celsius(frame: ByteArray?): Int? {
        if (frame == null || frame.size <= POSITION || (frame[0].toInt() and 0xFF) != CODE) return null
        return frame[POSITION].toInt().takeIf { it in RANGE }
    }
}

/**
 * The temperatures of each watch over time, kept in its [WatchStore]: at most one per [EVERY_MS] (the watch answers
 * `0x28` many times an hour), the last [KEEP_DAYS] days, at most [MAX]. Android-free.
 */
class TemperatureHistoryStore(private val store: WatchStore, private val clock: () -> Long = System::currentTimeMillis) {
    private val gson = Gson()
    private val type = object : TypeToken<List<TemperatureReading>>() {}.type

    fun readings(watch: String): List<TemperatureReading> =
        store.get(watch, KEY)?.value?.let { runCatching { gson.fromJson<List<TemperatureReading>>(it, type) }.getOrNull() }.orEmpty()

    /** Adds [celsius] for [watch]; true when it was kept (not within [EVERY_MS] of the last one). */
    fun add(watch: String, celsius: Int, atMs: Long = clock()): Boolean {
        if (watch.isBlank() || celsius !in WatchTemperatureFrame.RANGE) return false
        val old = readings(watch)
        val last = old.lastOrNull()
        if (last != null && atMs - last.atMs in 0 until EVERY_MS) return false
        val kept = (old + TemperatureReading(atMs, celsius)).filter { atMs - it.atMs < KEEP_DAYS * DAY_MS }.sortedBy { it.atMs }.takeLast(MAX)
        store.put(watch, KEY, gson.toJson(kept))
        return true
    }

    companion object {
        const val KEY = "temperature_history"
        const val KEEP_DAYS = BatteryHistoryStore.KEEP_DAYS
        const val EVERY_MS = 15 * 60 * 1000L
        const val MAX = KEEP_DAYS * 96
        const val DAY_MS = BatteryHistoryStore.DAY_MS
    }
}

/** A temperature in the app's unit ([io.github.excusemi.pulsesquared.utils.AppTemperature]): whole degrees, °C or °F. */
object TemperatureUnits {
    fun value(celsius: Float, fahrenheit: Boolean): Float = if (fahrenheit) celsius * 9f / 5f + 32f else celsius

    fun symbol(fahrenheit: Boolean): String = if (fahrenheit) "°F" else "°C"

    /** "31 °C", "88 °F". */
    fun text(celsius: Int, fahrenheit: Boolean): String = "${Math.round(value(celsius.toFloat(), fahrenheit))} ${symbol(fahrenheit)}"

    /** [text] in the app's unit now. */
    fun text(celsius: Int): String = text(celsius, io.github.excusemi.pulsesquared.utils.AppTemperature.fahrenheit())
}

/** The spans the temperature chart offers: its slot and the whole span. */
enum class TemperatureRange(val spanMs: Long, val slotMs: Long) {
    /** The readings themselves: one per 15 minutes at most, so one slot each. */
    DAY(TemperatureHistoryStore.DAY_MS, TemperatureHistoryStore.EVERY_MS),
    /** Hourly averages. */
    WEEK(7 * TemperatureHistoryStore.DAY_MS, HOUR_MS),
    /** Per day the lowest to highest reading and the day's average. */
    MONTH(30 * TemperatureHistoryStore.DAY_MS, TemperatureHistoryStore.DAY_MS),
}

private const val HOUR_MS = 60 * 60 * 1000L

/**
 * The temperatures of a [range] up to [endMs] in equal slots, each the average of its readings in the phone's unit
 * (null: none); for [TemperatureRange.MONTH] one slot per calendar day with the day's [lows] and [highs] too. With less
 * data than the range the chart starts at the first reading ([since]: true), so a few hours never shrink into a sliver
 * at the right. [low] and [high]: the lowest and highest reading in the chart, in Celsius as read. Pure.
 */
data class TemperatureChart(
    val range: TemperatureRange,
    val startMs: Long,
    val endMs: Long,
    val values: List<Float?>,
    val low: TemperatureReading,
    val high: TemperatureReading,
    /** The chart starts at the first reading, later than the range would. */
    val since: Boolean = false,
    val lows: List<Float?> = emptyList(),
    val highs: List<Float?> = emptyList(),
    /** When the first reading in the chart was taken. */
    val firstMs: Long = startMs,
) {
    val slots: Int get() = values.size

    /** When slot [i] starts. */
    fun slotStart(i: Int): Long = startMs + (endMs - startMs) * i / slots

    /**
     * The x labels. Up to a day and a half: the hour ("6h") where it turns a multiple of 1, 3 or 6 hours (by span).
     * Longer: the date ("d MMM") at the first slot of each day, every other or every 5th day as the span grows,
     * counted back from the last day.
     */
    fun labels(zone: ZoneId, locale: Locale): List<String?> {
        val span = endMs - startMs
        if (span <= 36 * HOUR_MS) {
            val every = when { span <= 4 * HOUR_MS -> 1; span <= 12 * HOUR_MS -> 3; else -> 6 }
            fun hour(i: Int) = Instant.ofEpochMilli(slotStart(i)).atZone(zone).let { it.toLocalDate() to it.hour }
            return List(slots) { i ->
                val (d, h) = hour(i)
                val turned = i == 0 || hour(i - 1) != (d to h)
                if (i > 0 && turned && h % every == 0) "${h}h" else null
            }
        }
        val days = span / TemperatureHistoryStore.DAY_MS
        val every = when { days <= 4 -> 1L; days <= 14 -> 2L; else -> 5L }
        val format = DateText.pattern(locale, DateText.DAY_MONTH)
        val last = Instant.ofEpochMilli(endMs - 1).atZone(zone).toLocalDate()
        fun date(i: Int): LocalDate = Instant.ofEpochMilli(slotStart(i)).atZone(zone).toLocalDate()
        val daySlots = range == TemperatureRange.MONTH
        return List(slots) { i ->
            val d = date(i)
            val first = if (daySlots) true else i > 0 && d != date(i - 1)
            if (first && java.time.temporal.ChronoUnit.DAYS.between(d, last) % every == 0L) d.format(format).trimEnd('.') else null
        }
    }

    companion object {
        const val MIN_READINGS = 2
        /** The fewest slots a chart that starts at its first reading gets: an hour of readings, six hours, one day. */
        private fun minSlots(range: TemperatureRange) = when (range) { TemperatureRange.DAY -> 4; TemperatureRange.WEEK -> 6; TemperatureRange.MONTH -> 1 }

        fun of(
            readings: List<TemperatureReading>,
            nowMs: Long,
            fahrenheit: Boolean,
            range: TemperatureRange = TemperatureRange.DAY,
            zone: ZoneId = ZoneId.systemDefault(),
        ): TemperatureChart? {
            val windowStart = nowMs - range.spanMs
            val inWindow = readings.filter { it.atMs in windowStart..nowMs }.sortedBy { it.atMs }
            if (inWindow.size < MIN_READINGS) return null
            val first = inWindow.first().atMs
            fun unit(c: Double) = TemperatureUnits.value(c.toFloat(), fahrenheit)
            if (range == TemperatureRange.MONTH) {
                val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
                val earliest = today.minusDays(29)
                val firstDay = Instant.ofEpochMilli(first).atZone(zone).toLocalDate().let { if (it.isBefore(earliest)) earliest else it }
                val n = (java.time.temporal.ChronoUnit.DAYS.between(firstDay, today) + 1).toInt()
                val byDay = inWindow.groupBy { Instant.ofEpochMilli(it.atMs).atZone(zone).toLocalDate() }
                val days = List(n) { firstDay.plusDays(it.toLong()) }
                val kept = inWindow.filter { !Instant.ofEpochMilli(it.atMs).atZone(zone).toLocalDate().isBefore(firstDay) }
                if (kept.size < MIN_READINGS) return null
                return TemperatureChart(
                    range,
                    firstDay.atStartOfDay(zone).toInstant().toEpochMilli(),
                    today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                    days.map { d -> byDay[d]?.let { rs -> unit(rs.map { it.celsius }.average()) } },
                    kept.minBy { it.celsius }, kept.maxBy { it.celsius },
                    since = firstDay.isAfter(earliest),
                    lows = days.map { d -> byDay[d]?.minOf { it.celsius }?.let { unit(it.toDouble()) } },
                    highs = days.map { d -> byDay[d]?.maxOf { it.celsius }?.let { unit(it.toDouble()) } },
                    firstMs = kept.first().atMs,
                )
            }
            val full = (range.spanMs / range.slotMs).toInt()
            val needed = ((nowMs - first) / range.slotMs + 1).toInt()
            val slots = needed.coerceIn(minSlots(range), full)
            val start = nowMs - slots * range.slotMs
            val sums = DoubleArray(slots)
            val counts = IntArray(slots)
            inWindow.filter { it.atMs >= start }.forEach { r ->
                val i = ((r.atMs - start) / range.slotMs).toInt().coerceIn(0, slots - 1)
                sums[i] += r.celsius.toDouble(); counts[i]++
            }
            val kept = inWindow.filter { it.atMs >= start }
            return TemperatureChart(
                range, start, nowMs,
                List(slots) { i -> if (counts[i] == 0) null else unit(sums[i] / counts[i]) },
                kept.minBy { it.celsius }, kept.maxBy { it.celsius },
                since = slots < full,
                firstMs = kept.first().atMs,
            )
        }
    }
}

/**
 * The watch's temperature for the Battery page: each `0x28` the library copies ([WatchDataTap.reads]: a LifeLog read's,
 * a setting read's, the watch's own notice) is kept per watch ([TemperatureHistoryStore]).
 */
object WatchTemperature {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Counts up with each kept reading: the page reads the history again. */
    private val _kept = MutableStateFlow(0)
    val kept: StateFlow<Int> = _kept.asStateFlow()

    private fun history(context: Context) = TemperatureHistoryStore(AppStores.watchStore(context.applicationContext))

    fun install(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching { WatchDataTap.reads.collect { onRead(app, it) } }.onFailure { Timber.w(it, "Watch temperature: reads stopped") }
        }
    }

    /** The frame of a read when it is a `0x28`; null for any other read. Pure. */
    fun conditionFrame(read: WatchDataTap.Read): ByteArray? = when (read.kind) {
        "condition", "notice" -> read.raw
        "setting" -> read.raw.takeIf { read.code == WatchTemperatureFrame.CODE }
        else -> null
    }

    private fun onRead(context: Context, read: WatchDataTap.Read) {
        val address = read.watch.takeIf { it.isNotBlank() } ?: return
        val celsius = WatchTemperatureFrame.celsius(conditionFrame(read)) ?: return
        runCatching { if (history(context).add(WatchIds.of(address), celsius)) _kept.value++ }
            .onFailure { Timber.w(it, "Watch temperature: not kept") }
    }

    /** The stored temperatures of [watch] ([WatchIds.of]), oldest first. */
    fun readings(context: Context, watch: String): List<TemperatureReading> =
        if (watch.isBlank()) emptyList() else runCatching { history(context).readings(watch).sortedBy { it.atMs } }.getOrDefault(emptyList())
}

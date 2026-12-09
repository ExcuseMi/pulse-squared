package io.github.excusemi.pulsesquared.battery

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.ceil

/** The way to empty along the estimated drain: from [percent] at [fromMs] to 0 at [emptyAtMs]. */
data class BatteryProjection(val fromMs: Long, val percent: Int, val emptyAtMs: Long) {
    companion object {
        /**
         * Only for an estimate in days ("about 12 days": empty 12 days from [nowMs], the same number the screens say).
         * None while charging, for "more than a week" and without an estimate.
         */
        fun of(percent: Int, life: BatteryLife?, nowMs: Long): BatteryProjection? =
            (life as? BatteryLife.Days)?.takeIf { percent in 1..100 }?.let { BatteryProjection(nowMs, percent, nowMs + it.n * BatteryHistoryStore.DAY_MS) }
    }
}

/**
 * The battery level over time in [slots] equal slots from [startMs] to [endMs] (the first slot is [startMs], the last
 * [endMs]). [level]: the last reading at each slot up to [nowSlot], held until the next one, so a watch that reports
 * steps is drawn as steps; null before the first reading and after now. [projection]: the straight way from the level
 * now to empty in the last slot; null before now, all null without a projection.
 */
data class BatteryChart(
    val startMs: Long,
    val endMs: Long,
    val level: List<Float?>,
    val projection: List<Float?>,
    val nowSlot: Int,
) {
    val slots: Int get() = level.size

    fun slotMs(i: Int): Long = startMs + (endMs - startMs) * i / (slots - 1)

    /** A date ("d MMM") at the first slot of every few days, counted from today so today has one; at most six. */
    fun dayLabels(zone: ZoneId, locale: Locale): List<String?> {
        fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val today = date(slotMs(nowSlot))
        val every = ceil(ChronoUnit.DAYS.between(date(startMs), date(endMs)) / 5.0).toLong().coerceAtLeast(1)
        val format = DateText.pattern(locale, DateText.DAY_MONTH)
        return List(slots) { i ->
            val d = date(slotMs(i))
            if ((i == 0 || d != date(slotMs(i - 1))) && ChronoUnit.DAYS.between(d, today) % every == 0L) d.format(format).trimEnd('.') else null
        }
    }

    companion object {
        const val SLOTS = 240
        /** Fewer readings in the window are no chart. */
        const val MIN_READINGS = 2

        /**
         * The last [days] days of [readings], and on to [projection]'s end when there is one. Null with fewer than
         * [MIN_READINGS] readings in those days. The reading before the window says where its first slots stand.
         */
        fun of(readings: List<BatteryReading>, nowMs: Long, days: Int, projection: BatteryProjection? = null): BatteryChart? {
            val start = nowMs - days * BatteryHistoryStore.DAY_MS
            val sorted = readings.filter { it.atMs <= nowMs && it.percent in 1..100 }.sortedBy { it.atMs }
            if (sorted.count { it.atMs >= start } < MIN_READINGS) return null
            val end = projection?.emptyAtMs?.takeIf { it > nowMs } ?: nowMs
            val nowSlot = if (end == nowMs) SLOTS - 1 else Math.round((nowMs - start) * (SLOTS - 1).toDouble() / (end - start)).toInt().coerceIn(1, SLOTS - 2)
            var next = 0
            var held: Float? = null
            val level = List(SLOTS) { i ->
                if (i > nowSlot) return@List null
                val at = if (i == nowSlot) nowMs else start + (end - start) * i / (SLOTS - 1)
                while (next < sorted.size && sorted[next].atMs <= at) held = sorted[next++].percent.toFloat()
                held
            }
            val from = level[nowSlot]
            val way = List(SLOTS) { i ->
                if (end == nowMs || from == null || i < nowSlot) null else from * (SLOTS - 1 - i) / (SLOTS - 1 - nowSlot)
            }
            return BatteryChart(start, end, level, way, nowSlot)
        }
    }
}

/**
 * What the Battery page shows under the level: the [chart] (null: too few readings, the page says so), the
 * [projection] drawn in it and what the estimate is [basis]ed on (only with an estimate that looked at the drain).
 */
data class BatteryPage(val chart: BatteryChart?, val projection: BatteryProjection?, val basis: BatteryBasis?) {
    companion object {
        fun of(now: BatteryNow?, readings: List<BatteryReading>, nowMs: Long, days: Int = BatteryEstimate.WINDOW_DAYS): BatteryPage {
            val projection = now?.let { BatteryProjection.of(it.percent, it.life, nowMs) }
            val chart = BatteryChart.of(readings, nowMs, days, projection) ?: return BatteryPage(null, null, null)
            val basis = BatteryEstimate.basis(readings, nowMs).takeIf { now?.life is BatteryLife.Days || now?.life == BatteryLife.MoreThanAWeek }
            return BatteryPage(chart, projection.takeIf { chart.projection.any { it != null } }, basis)
        }
    }
}

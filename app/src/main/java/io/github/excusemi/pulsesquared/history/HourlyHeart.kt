package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import java.time.LocalDateTime
import org.avmedia.gshockapi.model.HeartRateSlot

/**
 * The lowest, highest and mean heart rate of an hour or a day. [dim]: only of values the watch does not trust
 * ([HrTrust]), drawn dimmed and left out of every high and low.
 */
data class HrRange(val low: Int, val high: Int, val avg: Int, val dim: Boolean = false)

/** One day's heart rate from the stored samples ([HourlyHeart.DAY_QUERY]): trusted samples of 30 to 220 bpm only. */
data class HrDayRange(
    val date: String,
    val low: Int,
    val high: Int,
    val avg: Double,
)

/** The heart rate per hour and per day from the 2-minute samples. Pure. */
object HourlyHeart {
    const val MIN_BPM = 30
    const val MAX_BPM = 220

    /**
     * The per-day ranges as Room reads them: the same filter as [range] (trusted, 30 to 220 bpm). Kept here so the
     * DAO's query and its test say one thing.
     */
    const val DAY_QUERY = "SELECT date, MIN(bpm) AS low, MAX(bpm) AS high, AVG(bpm) AS avg FROM hr_slot " +
        "WHERE (reliability IS NULL OR reliability > ${HrTrust.LOW}) AND bpm >= $MIN_BPM AND bpm <= $MAX_BPM GROUP BY date ORDER BY date"

    /**
     * The range of [bpm] values with their reliability: of the trusted ones; null without a trusted one, unless
     * [dimFallback], then of the others, marked [HrRange.dim]. Values outside 30 to 220 are no heart rate.
     */
    fun range(values: List<Pair<Int, Int?>>, dimFallback: Boolean = true): HrRange? {
        val real = values.filter { it.first in MIN_BPM..MAX_BPM }
        val trusted = real.filter { HrTrust.trusted(it.second) }.map { it.first }
        if (trusted.isNotEmpty()) return HrRange(trusted.min(), trusted.max(), mean(trusted))
        if (!dimFallback || real.isEmpty()) return null
        val all = real.map { it.first }
        return HrRange(all.min(), all.max(), mean(all), dim = true)
    }

    /** 24 hours of [day] up to [now] from [slots]: null for an hour without a sample. */
    fun hours(slots: List<HeartRateSlot>, day: LocalDate, now: LocalDateTime): List<HrRange?> {
        val byHour = slots.filter { it.time.toLocalDate() == day && !it.time.isAfter(now) }.groupBy { it.time.hour }
        return List(24) { h -> byHour[h]?.let { g -> range(g.map { it.bpm to it.reliability }) } }
    }

    /** The hours of the day's highest and lowest trusted value (the earliest when several share it); null without one. */
    fun highLow(hours: List<HrRange?>): Pair<Int, Int>? {
        val real = hours.withIndex().filter { it.value != null && !it.value!!.dim }
        if (real.isEmpty()) return null
        val high = real.maxWith(compareBy<IndexedValue<HrRange?>> { it.value!!.high }.thenByDescending { it.index }).index
        val low = real.minWith(compareBy<IndexedValue<HrRange?>> { it.value!!.low }.thenBy { it.index }).index
        return high to low
    }

    /** Per day of [rows], the range of its trusted samples (the pure twin of [DAY_QUERY]); a day without one is left out. */
    fun days(rows: List<HrSlotRow>): Map<String, HrRange> =
        rows.groupBy { it.date }.mapNotNull { (d, g) -> range(g.map { it.bpm to it.reliability }, dimFallback = false)?.let { d to it } }.toMap()

    private fun mean(v: List<Int>) = Math.round(v.sum().toDouble() / v.size).toInt()
}

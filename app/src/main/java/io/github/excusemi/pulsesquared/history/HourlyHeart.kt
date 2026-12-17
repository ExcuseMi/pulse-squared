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

/** One 2-minute heart rate value: the start of its slot in minutes (any fixed origin), its bpm and reliability. */
data class HrPoint(val minute: Long, val bpm: Int, val reliability: Int? = null)

/** The heart rate per hour and per day from the 2-minute samples. Pure. */
object HourlyHeart {
    const val MIN_BPM = 30
    const val MAX_BPM = 220
    /** A value counts as a low only when its nearest trusted value before or after, within [NEAR_MIN], is within this many bpm. */
    const val LOW_NEIGHBOUR_BPM = 10
    /** How far (minutes) the nearest trusted value may be for [steady]. */
    const val NEAR_MIN = 10

    private fun real(p: HrPoint) = p.bpm in MIN_BPM..MAX_BPM && HrTrust.trusted(p.reliability)

    /**
     * The values of [points] that may be a low: trusted, 30 to 220 bpm, and the nearest trusted value before or the one
     * after (each within [NEAR_MIN] minutes) is within [LOW_NEIGHBOUR_BPM]. Untrusted slots and gaps between are skipped;
     * a lone dip (80, 45, 81), most often a sensor slip, is no low.
     */
    fun steady(points: List<HrPoint>): List<HrPoint> {
        val sorted = points.filter(::real).associateBy { it.minute }.values.sortedBy { it.minute }
        fun close(p: HrPoint, n: HrPoint?) = n != null && kotlin.math.abs(n.minute - p.minute) <= NEAR_MIN && kotlin.math.abs(n.bpm - p.bpm) <= LOW_NEIGHBOUR_BPM
        return sorted.filterIndexed { i, p -> close(p, sorted.getOrNull(i - 1)) || close(p, sorted.getOrNull(i + 1)) }
    }

    /** The day's low of [points] ([steady]); null when no value has a close neighbour. */
    fun steadyLow(points: List<HrPoint>): Int? = steady(points).minOfOrNull { it.bpm }

    /** [slots] as [HrPoint]s, minutes since the epoch day start of their local time. */
    fun points(slots: List<HeartRateSlot>): List<HrPoint> =
        slots.map { HrPoint(it.time.toLocalDate().toEpochDay() * 1440 + it.time.hour * 60 + it.time.minute, it.bpm, it.reliability) }

    /**
     * The slot of the day's low of [slots] (a day's), as every screen has it: the earliest [steady] slot with the
     * [steadyLow]; when that is above the day's trusted mean ([lowOf]), the earliest trusted lowest slot. Null when no
     * value has a close neighbour.
     */
    fun steadyLowest(slots: List<HeartRateSlot>): HeartRateSlot? {
        val pts = points(slots)
        val steadyPts = steady(pts)
        val low = steadyPts.minOfOrNull { it.bpm } ?: return null
        val trusted = slots.zip(pts).filter { real(it.second) }
        if (low > trusted.map { it.first.bpm }.average())
            return trusted.minWith(compareBy({ it.first.bpm }, { it.first.time })).first
        val at = steadyPts.filter { it.bpm == low }.map { it.minute }.toSet()
        return trusted.filter { it.first.bpm == low && it.second.minute in at }.minByOrNull { it.first.time }?.first
    }

    /** The day's low of [points] as [steadyLowest] has it; null when no value has a close neighbour. */
    fun dayLow(points: List<HrPoint>): Int? {
        val low = steadyLow(points) ?: return null
        val trusted = points.filter(::real).map { it.bpm }
        return lowOf(low, trusted.min(), trusted.average())
    }

    /**
     * The low of an hour or a day: its [steady] low, or its lowest trusted value ([trustedMin]) when the steady low is
     * above its trusted mean ([mean]; dips pulled the mean under it) or there is none. Always a measured value.
     */
    fun lowOf(steadyLow: Int?, trustedMin: Int, mean: Double): Int =
        if (steadyLow == null || steadyLow > mean) trustedMin else steadyLow

    private const val TRUSTED_N = "(n.reliability IS NULL OR n.reliability > ${HrTrust.LOW}) AND n.bpm >= $MIN_BPM AND n.bpm <= $MAX_BPM"

    /**
     * The per-day ranges as Room reads them: the same filter as [range] (trusted, 30 to 220 bpm), the low as [lowOf]
     * (the [steady] low, else the trusted low when there is none or it is above the mean). The pure twin is [days]. The nearest trusted value
     * before and after each slot is looked up on the (date, minute) primary key, at most [NEAR_MIN] minutes away (LIMIT 1);
     * window functions (LAG/LEAD) need SQLite 3.25, newer than minSdk 26 has.
     */
    const val DAY_QUERY = "SELECT date, CASE WHEN steady IS NOT NULL AND steady <= avg THEN steady ELSE low END AS low, high, avg FROM (" +
        "SELECT s.date AS date, MIN(s.bpm) AS low, MAX(s.bpm) AS high, AVG(s.bpm) AS avg, MIN(CASE WHEN " +
        "ABS(s.bpm - (SELECT n.bpm FROM hr_slot n WHERE n.date = s.date AND n.minute < s.minute AND n.minute >= s.minute - $NEAR_MIN " +
        "AND $TRUSTED_N ORDER BY n.minute DESC LIMIT 1)) <= $LOW_NEIGHBOUR_BPM OR " +
        "ABS(s.bpm - (SELECT n.bpm FROM hr_slot n WHERE n.date = s.date AND n.minute > s.minute AND n.minute <= s.minute + $NEAR_MIN " +
        "AND $TRUSTED_N ORDER BY n.minute LIMIT 1)) <= $LOW_NEIGHBOUR_BPM THEN s.bpm END) AS steady FROM hr_slot s " +
        "WHERE (s.reliability IS NULL OR s.reliability > ${HrTrust.LOW}) AND s.bpm >= $MIN_BPM AND s.bpm <= $MAX_BPM GROUP BY s.date) ORDER BY date"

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

    /**
     * 24 hours of [day] up to [now] from [slots]: null for an hour without a sample. An hour's low is of its [steady]
     * values when it has one ([lowOf]: the hour's trusted low when that steady low is above the hour's mean), so a lone dip
     * is not the hour's (or the day's) low.
     */
    fun hours(slots: List<HeartRateSlot>, day: LocalDate, now: LocalDateTime): List<HrRange?> {
        val inDay = slots.filter { it.time.toLocalDate() == day && !it.time.isAfter(now) }
        val steadyByHour = steady(points(inDay)).groupBy { (it.minute % 1440 / 60).toInt() }
        val byHour = inDay.groupBy { it.time.hour }
        return List(24) { h ->
            byHour[h]?.let { g ->
                val values = g.map { it.bpm to it.reliability }
                range(values)?.let { r ->
                    if (r.dim) r else r.copy(low = lowOf(steadyByHour[h]?.minOf { it.bpm }, r.low, trustedMean(values)))
                }
            }
        }
    }

    /** The hours of the day's highest and lowest trusted value (the earliest when several share it); null without one. */
    fun highLow(hours: List<HrRange?>): Pair<Int, Int>? {
        val real = hours.withIndex().filter { it.value != null && !it.value!!.dim }
        if (real.isEmpty()) return null
        val high = real.maxWith(compareBy<IndexedValue<HrRange?>> { it.value!!.high }.thenByDescending { it.index }).index
        val low = real.minWith(compareBy<IndexedValue<HrRange?>> { it.value!!.low }.thenBy { it.index }).index
        return high to low
    }

    /**
     * Per day of [rows], the range of its trusted samples (the pure twin of [DAY_QUERY]), the low of its [steady] values
     * as [lowOf] has it; a day without a trusted sample is left out.
     */
    fun days(rows: List<HrSlotRow>): Map<String, HrRange> =
        rows.groupBy { it.date }.mapNotNull { (d, g) ->
            range(g.map { it.bpm to it.reliability }, dimFallback = false)?.let { r ->
                d to r.copy(low = lowOf(steadyLow(g.map { HrPoint(it.minute.toLong(), it.bpm, it.reliability) }), r.low,
                    trustedMean(g.map { s -> s.bpm to s.reliability })))
            }
        }.toMap()

    /** The exact mean of the trusted values of 30 to 220 bpm (the one [range] rounds). */
    private fun trustedMean(values: List<Pair<Int, Int?>>): Double =
        values.filter { it.first in MIN_BPM..MAX_BPM && HrTrust.trusted(it.second) }.map { it.first }.average()

    private fun mean(v: List<Int>) = Math.round(v.sum().toDouble() / v.size).toInt()
}

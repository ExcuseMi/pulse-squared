package io.github.excusemi.pulsesquared.battery

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import io.github.excusemi.pulsesquared.i18n.DateText
import java.util.Locale
import kotlin.math.abs

/**
 * One day of a watch's battery: the levels read that day (null on a day without a reading), whether it was charged
 * (a rise of [BatteryEstimate.RISE] points or more), and the [drain]: the points it fell that day while discharging,
 * over [drainMs] of that day. A charge never counts, as negative drain or otherwise.
 */
data class BatteryDay(
    val date: String,
    val first: Int? = null,
    val last: Int? = null,
    val min: Int? = null,
    val max: Int? = null,
    val readings: Int = 0,
    val charged: Boolean = false,
    val drain: Double = 0.0,
    val drainMs: Long = 0,
)

/**
 * The daily summaries of one watch and where the roll-up stands: the current discharge stretch was last at [floor]
 * points since [anchorMs] (the last drop, or the start of the stretch), and the last reading taken in was at [lastMs].
 */
data class BatteryDays(
    val days: List<BatteryDay> = emptyList(),
    val anchorMs: Long? = null,
    val floor: Int? = null,
    val lastMs: Long? = null,
)

/**
 * The roll-up of battery readings into [BatteryDay]s. Only the falling stretches count, as in [BatteryEstimate]: a
 * rise of [BatteryEstimate.RISE] points or more is a charge and starts a new stretch; a smaller rise is a reading that
 * wobbles. Each drop is spread evenly over the time since the stretch last fell (or began), so a watch that reports
 * coarse steps (the H5600: 7) has its step spread over the days it took, not put on the day it was read. The time
 * between the last drop and a charge is not known, and counts nowhere. Android-free.
 */
object BatteryRollup {
    /** What one reading did: the summaries after it, and the day it closed (the day of the reading before, when this one is the first of a new day). */
    data class Step(val days: BatteryDays, val closed: BatteryDay?)

    fun dateOf(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /** The summaries of [readings] from nothing (the backfill). */
    fun build(readings: List<BatteryReading>, zone: ZoneId): BatteryDays =
        readings.sortedBy { it.atMs }.fold(BatteryDays()) { s, r -> step(s, r, zone).days }

    /** One more reading. One that is not newer than the last taken in, or not 1 to 100, changes nothing. */
    fun step(s: BatteryDays, r: BatteryReading, zone: ZoneId): Step {
        val p = r.percent
        if (p !in 1..100 || (s.lastMs != null && r.atMs <= s.lastMs)) return Step(s, null)
        val days = java.util.TreeMap<String, BatteryDay>().apply { s.days.forEach { put(it.date, it) } }
        val date = dateOf(r.atMs, zone).toString()
        val d = days[date] ?: BatteryDay(date)
        days[date] = d.copy(first = d.first ?: p, last = p, min = minOf(d.min ?: p, p), max = maxOf(d.max ?: p, p), readings = d.readings + 1)
        var anchor = s.anchorMs
        var floor = s.floor
        when {
            anchor == null || floor == null -> { anchor = r.atMs; floor = p }
            p >= floor + BatteryEstimate.RISE -> { days[date] = days.getValue(date).copy(charged = true); anchor = r.atMs; floor = p }
            p < floor -> { spread(days, floor - p, anchor, r.atMs, zone); anchor = r.atMs; floor = p }
        }
        val closed = s.lastMs?.let { dateOf(it, zone).toString() }?.takeIf { it != date }?.let { days[it] }
        return Step(BatteryDays(days.values.toList(), anchor, floor, r.atMs), closed)
    }

    /** [points] fallen from [fromMs] to [toMs], shared over the days in between by the time each holds. */
    private fun spread(days: MutableMap<String, BatteryDay>, points: Int, fromMs: Long, toMs: Long, zone: ZoneId) {
        val total = (toMs - fromMs).toDouble()
        if (total <= 0) return
        var at = fromMs
        while (at < toMs) {
            val day = dateOf(at, zone)
            val end = minOf(day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), toMs)
            val key = day.toString()
            val d = days[key] ?: BatteryDay(key)
            days[key] = d.copy(drain = d.drain + points * (end - at) / total, drainMs = d.drainMs + (end - at))
            at = end
        }
    }

    /**
     * The drain per day over [from] to [to] (both included): all points fallen over all the time measured, as a day's
     * worth. Null with less than [MIN_MEASURED_MS] measured (a charge day alone says little).
     */
    fun perDay(days: List<BatteryDay>, from: LocalDate, to: LocalDate): Double? {
        val within = days.filter { val d = LocalDate.parse(it.date); !d.isBefore(from) && !d.isAfter(to) }
        val ms = within.sumOf { it.drainMs }
        if (ms < MIN_MEASURED_MS) return null
        return within.sumOf { it.drain } / ms * BatteryHistoryStore.DAY_MS
    }

    const val MIN_MEASURED_MS = 3 * BatteryHistoryStore.DAY_MS
}

/** Whether the drain went up or down from the month before, or stayed about the same. */
enum class BatteryDirection { UP, DOWN, SAME }

/** "about [now] % per day", and [before] it (null: no month before to compare with). */
data class BatteryTrend(val now: Double, val before: Double?, val direction: BatteryDirection?) {
    companion object {
        const val DAYS = 30

        /**
         * The last [DAYS] days up to [today] against the [DAYS] before. A change counts when it is at least a point a
         * day and a fifth of the month before: a watch that reports coarse steps wobbles by less than that.
         */
        fun of(days: List<BatteryDay>, today: LocalDate): BatteryTrend? {
            val now = BatteryRollup.perDay(days, today.minusDays(DAYS - 1L), today) ?: return null
            val before = BatteryRollup.perDay(days, today.minusDays(2L * DAYS - 1), today.minusDays(DAYS.toLong()))
            val direction = before?.let {
                when {
                    abs(now - it) < maxOf(1.0, it * 0.2) -> BatteryDirection.SAME
                    now > it -> BatteryDirection.UP
                    else -> BatteryDirection.DOWN
                }
            }
            return BatteryTrend(now, before, direction)
        }

        /** A drain as said: whole points, never 0 (under 1 is "under 1 %"). */
        fun whole(perDay: Double): Int = Math.round(perDay).toInt()
    }
}

/**
 * The "Drain per day" chart of the last [days] days up to [today]: one bar a day (the points fallen that day), or for
 * more than [WEEKS_FROM] days one a week (its drain per day). A bar is null where nothing was measured. [average]: the
 * drain per day over the whole range, the calm line across the bars.
 */
data class BatteryDrainChart(val bars: List<Float?>, val labels: List<String?>, val average: Float?, val weekly: Boolean) {
    companion object {
        const val WEEKS_FROM = 90

        fun of(days: List<BatteryDay>, today: LocalDate, n: Int, locale: Locale): BatteryDrainChart? {
            val by = days.associateBy { it.date }
            val from = today.minusDays(n - 1L)
            val format = DateText.pattern(locale, DateText.DAY_MONTH)
            fun label(d: LocalDate) = d.format(format).trimEnd('.')
            val weekly = n > WEEKS_FROM
            val bars: List<Float?>
            val labels: List<String?>
            if (weekly) {
                val weeks = (n + 6) / 7
                bars = List(weeks) { w ->
                    val end = today.minusDays(7L * (weeks - 1 - w))
                    rate((0..6).mapNotNull { by[end.minusDays(it.toLong()).toString()] })
                }
                labels = List(weeks) { w -> if ((weeks - 1 - w) % 13 == 0) label(today.minusDays(7L * (weeks - 1 - w))) else null }
            } else {
                bars = List(n) { i -> by[from.plusDays(i.toLong()).toString()]?.takeIf { it.drainMs > 0 }?.drain?.toFloat() }
                val every = if (n <= 30) 7 else 30
                labels = List(n) { i -> if ((n - 1 - i) % every == 0) label(from.plusDays(i.toLong())) else null }
            }
            if (bars.all { it == null }) return null
            val avg = rate(days.filter { val d = LocalDate.parse(it.date); !d.isBefore(from) && !d.isAfter(today) })
            return BatteryDrainChart(bars, labels, avg, weekly)
        }

        /** The drain per day of [ds]: all points fallen over all the time measured; null with nothing measured. */
        private fun rate(ds: List<BatteryDay>): Float? =
            ds.sumOf { it.drainMs }.takeIf { it > 0 }?.let { ms -> (ds.sumOf { it.drain } / ms * BatteryHistoryStore.DAY_MS).toFloat() }
    }
}

/** The daily summaries of each watch, kept forever in its [WatchStore] (a year is some 40 kB). Android-free. */
class BatteryDaysStore(private val store: WatchStore, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private val gson = Gson()

    /** The stored summaries; null when there are none yet (the backfill has not run). */
    fun load(watch: String): BatteryDays? =
        store.get(watch, KEY)?.value?.let { runCatching { gson.fromJson(it, BatteryDays::class.java) }.getOrNull() }
            ?.let { it.copy(days = it.days.orEmpty()) }

    fun days(watch: String): List<BatteryDay> = load(watch)?.days.orEmpty()

    /**
     * A reading just kept ([BatteryHistoryStore.add]): rolled into the summaries. The first time, the summaries are built
     * from [readings] (the 30 days kept so far, this one among them). Gives the day this reading closed, for the log.
     */
    fun add(watch: String, reading: BatteryReading, readings: List<BatteryReading>): BatteryRollup.Step? {
        if (watch.isBlank()) return null
        val old = load(watch)
        val step = if (old == null) BatteryRollup.Step(BatteryRollup.build(readings + reading, zone()), null) else BatteryRollup.step(old, reading, zone())
        if (old == null || step.days != old) store.put(watch, KEY, gson.toJson(round(step.days)))
        return step
    }

    /** The summaries of [watch], built from [readings] and kept the first time (a watch that has not been read since). */
    fun daysOrBackfill(watch: String, readings: List<BatteryReading>): List<BatteryDay> {
        load(watch)?.let { return it.days }
        if (watch.isBlank() || readings.isEmpty()) return emptyList()
        val built = BatteryRollup.build(readings, zone())
        store.put(watch, KEY, gson.toJson(round(built)))
        return built.days
    }

    /** The drain to two decimals: the stored text stays short. */
    private fun round(s: BatteryDays) = s.copy(days = s.days.map { it.copy(drain = Math.round(it.drain * 100) / 100.0) })

    companion object {
        const val KEY = "battery_days"

        /** The log line of a day: "2026-11-30: 83 to 67 %, 4 readings, drain about 6 % over 20 h, charged". */
        fun line(d: BatteryDay): String = buildString {
            append(d.date).append(": ")
            if (d.readings > 0) append("${d.first} to ${d.last} % (low ${d.min}, high ${d.max}), ${d.readings} readings") else append("no reading")
            if (d.drainMs > 0) append(", drain about ${Math.round(d.drain)} % over ${Math.round(d.drainMs / 3_600_000.0)} h") else append(", no drain measured yet")
            if (d.charged) append(", charged")
        }
    }
}

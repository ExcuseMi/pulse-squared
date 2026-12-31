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
    /** The first and last day of the drops this day has a share of, when they reach outside it; null: they do not (or an earlier version stored it). */
    val from: String? = null,
    val to: String? = null,
    /** A watch in steps only: time of the day that was read without a lasting fall of a step, so the use in it is under one step. */
    val flatMs: Long = 0,
    /** This day's share of the step that may have been used in that time, in points. */
    val hidden: Double = 0.0,
    /** A watch in steps only: the charges first seen this day; null: none, or not known (a day from before they were kept). */
    val rises: List<BatteryRise>? = null,
) {
    /** The time of the day the averages rest on. */
    val measuredMs: Long get() = drainMs + flatMs
}

/**
 * The level went up from step [from] to step [to] ([BatteryScale]) somewhere between the last reading before it ([fromMs])
 * and the first one at the top ([toMs]), so it took that long or shorter. By what is not known: the watch does not say.
 */
data class BatteryRise(val from: Int, val to: Int, val fromMs: Long, val toMs: Long)

/**
 * The daily summaries of one watch and where the roll-up stands: the current discharge stretch was last at [floor]
 * points since [anchorMs] (the last drop, or the start of the stretch), and the last reading taken in was at [lastMs].
 * [steps]: rolled up by the rule of a watch in steps ([BatteryRollup]); then [sure]: at [anchorMs] the level fell, so it
 * was at the top of its step, and [risenMs]: the last step up, while the level has not fallen since.
 */
data class BatteryDays(
    val days: List<BatteryDay> = emptyList(),
    val anchorMs: Long? = null,
    val floor: Int? = null,
    val lastMs: Long? = null,
    val steps: Boolean = false,
    val sure: Boolean = false,
    val risenMs: Long? = null,
)

/**
 * The roll-up of battery readings into [BatteryDay]s. Only the falling stretches count, as in [BatteryEstimate]: a
 * rise of [BatteryEstimate.RISE] points or more is a charge and starts a new stretch; a smaller rise is a reading that
 * wobbles. Each drop is spread evenly over the time since the stretch last fell (or began), so a watch that reports
 * coarse steps (the H5600: 7) has its step spread over the days it took, not put on the day it was read. The time
 * between the last drop and a charge is not known, and counts nowhere.
 *
 * A watch in steps ([BatteryDays.steps], the H5600 family: [BatteryScale]) has a rule of its own, for one step is 17
 * points. The use it gives is rough:
 *  - Every step up is a charge, by cable or light (the watch does not say which), and starts a new stretch. Steps up within
 *    [JOIN_MS] of each other are one charge ([BatteryRise]), kept at the day it was first seen, also when it ends after midnight.
 *  - A charge ends somewhere inside a step, High too, so the first step down after it (or after the first reading) may be a
 *    small part of one, or hide more charging at High: it counts nowhere, and neither does the time before it.
 *  - From there on whole steps count. The time after the last one, up to a charge or until now ([shown]), is
 *    [BatteryDay.flatMs]: up to a step may have been used in it ([BatteryDay.hidden]). It gives no use, and with much of it
 *    there is no average ([known]).
 *  - A charge the watch reports without a higher level ([charging]) and more than [GAP_MS] without a reading start over too:
 *    what happened in between is not known.
 * Android-free.
 */
object BatteryRollup {
    /** What one reading did: the summaries after it, and the day it closed (the day of the reading before, when this one is the first of a new day). */
    data class Step(val days: BatteryDays, val closed: BatteryDay?)

    fun dateOf(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /** The summaries of [readings] from nothing (the backfill); [steps]: of a watch in steps. */
    fun build(readings: List<BatteryReading>, zone: ZoneId, steps: Boolean = false): BatteryDays =
        readings.sortedBy { it.atMs }.fold(BatteryDays(steps = steps)) { s, r -> step(s, r, zone).days }

    /** The days as they are shown: with the time since the last fall, which the next fall or charge settles. */
    fun shown(s: BatteryDays, zone: ZoneId): List<BatteryDay> {
        if (!s.steps || s.anchorMs == null || s.lastMs == null || s.lastMs <= s.anchorMs) return s.days
        val days = java.util.TreeMap<String, BatteryDay>().apply { s.days.forEach { put(it.date, it) } }
        flat(days, s.anchorMs, s.lastMs, zone)
        return days.values.toList()
    }

    /**
     * [old] (rolled up before a watch in steps had its own rule) by that rule: from [readings], and before those from the
     * first and last level of each day. The levels of its days stay, and
     * that a day was charged. When it rose is known from the readings only.
     */
    fun inSteps(old: BatteryDays, readings: List<BatteryReading>, zone: ZoneId): BatteryDays {
        val from = readings.minOfOrNull { it.atMs } ?: Long.MAX_VALUE
        var s = BatteryDays(steps = true)
        fun read(atMs: Long, percent: Int?) { if (percent != null && atMs < from) s = step(s, BatteryReading(atMs, percent), zone).days }
        for (d in old.days) {
            val date = LocalDate.parse(d.date)
            val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
            if (start >= from) break
            val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1, old.lastMs ?: Long.MAX_VALUE)
            val noon = minOf(start + BatteryHistoryStore.DAY_MS / 2, end)
            when {
                // Charged at some time of the day, also when it ended at the level it began with.
                d.charged -> { s = ended(s, zone); read(end, d.last) }
                // Read once: when is not known, so the days beside it are not joined by it.
                d.readings <= 1 -> read(noon, d.last)
                else -> { read(start, d.first); read(noon, d.first); read(end, d.last) }
            }
        }
        val levels = old.days.associateBy { it.date }
        return readings.sortedBy { it.atMs }.fold(s) { a, r -> step(a, r, zone).days }.let { n -> n.copy(days = n.days.map { all ->
            val d = all.copy(rises = all.rises?.filter { it.fromMs >= from }?.ifEmpty { null })
            levels[d.date]?.let { d.copy(first = it.first, last = it.last, min = it.min, max = it.max, readings = it.readings, charged = d.charged || it.charged) } ?: d
        }) }
    }

    /** [s] with its stretch ended at its last reading; the next one starts another. */
    private fun ended(s: BatteryDays, zone: ZoneId) = BatteryDays(shown(s, zone), lastMs = s.lastMs, steps = true)

    /**
     * The watch in steps said at [atMs] that it is charging, without a level: the stretch ends at the reading before, and what
     * follows starts at an unknown place inside a step. No rise by itself: a higher level is seen by the next reading. Said
     * again within half an hour it changes nothing.
     */
    fun charging(s: BatteryDays, atMs: Long, zone: ZoneId): BatteryDays {
        if (!s.steps || s.anchorMs == null || s.lastMs == null || atMs <= s.lastMs) return s
        if (!s.sure && s.anchorMs > s.lastMs && atMs - s.anchorMs < BatteryHistoryStore.SAME_MS) return s
        val joined = s.risenMs != null && atMs - s.risenMs <= JOIN_MS
        return s.copy(days = if (joined) s.days else shown(s, zone), anchorMs = atMs, sure = false)
    }

    /** One more reading. One that is not newer than the last taken in, or not 1 to 100, changes nothing. */
    fun step(s: BatteryDays, r: BatteryReading, zone: ZoneId): Step {
        val p = r.percent
        if (p !in 1..100 || (s.lastMs != null && r.atMs <= s.lastMs)) return Step(s, null)
        val days = java.util.TreeMap<String, BatteryDay>().apply { s.days.forEach { put(it.date, it) } }
        val date = dateOf(r.atMs, zone).toString()
        val d = days[date] ?: BatteryDay(date)
        days[date] = d.copy(first = d.first ?: p, last = p, min = minOf(d.min ?: p, p), max = maxOf(d.max ?: p, p), readings = d.readings + 1)
        val closed = s.lastMs?.let { dateOf(it, zone).toString() }?.takeIf { it != date }
        if (s.steps) return coarse(s, r, days, zone).let { Step(it, closed?.let(days::get)) }
        var anchor = s.anchorMs
        var floor = s.floor
        when {
            anchor == null || floor == null -> { anchor = r.atMs; floor = p }
            p >= floor + BatteryEstimate.RISE -> { days[date] = days.getValue(date).copy(charged = true); anchor = r.atMs; floor = p }
            p < floor -> { spread(days, floor - p, anchor, r.atMs, zone); anchor = r.atMs; floor = p }
        }
        return Step(BatteryDays(days.values.toList(), anchor, floor, r.atMs), closed?.let(days::get))
    }

    /** [step] for a watch in steps; [days] has the levels of [r] already. */
    private fun coarse(s: BatteryDays, r: BatteryReading, days: java.util.TreeMap<String, BatteryDay>, zone: ZoneId): BatteryDays {
        val p = r.percent
        val date = dateOf(r.atMs, zone).toString()
        fun state(anchor: Long?, floor: Int?, sure: Boolean, risen: Long?) = BatteryDays(days.values.toList(), anchor, floor, r.atMs, true, sure, risen)
        val anchor = s.anchorMs
        val floor = s.floor
        if (anchor == null || floor == null) return state(r.atMs, p, sure = false, risen = null)
        val up = BatteryScale.step(p) - BatteryScale.step(floor)
        return when {
            up > 0 -> {
                // Steps of one charge: the time between them is time on the charger.
                val joined = s.risenMs?.takeIf { r.atMs - it <= JOIN_MS }
                if (joined == null) flat(days, anchor, s.lastMs ?: anchor, zone)
                days[date] = days.getValue(date).copy(charged = true)
                val top = BatteryScale.step(p)
                val open = joined?.let { ms -> days.values.lastOrNull { it.rises?.lastOrNull()?.toMs == ms } }
                if (open != null) days[open.date] = days.getValue(open.date).let { it.copy(rises = it.rises!!.dropLast(1) + it.rises.last().copy(to = top, toMs = r.atMs)) }
                else days[date] = days.getValue(date).let { it.copy(rises = it.rises.orEmpty() + BatteryRise(BatteryScale.step(floor), top, s.lastMs ?: anchor, r.atMs)) }
                state(r.atMs, p, sure = false, risen = r.atMs)
            }
            // Not read for long: it may have been charged and used in between, and a step may be hours or days old.
            r.atMs - (s.lastMs ?: anchor) > GAP_MS -> {
                flat(days, anchor, s.lastMs ?: anchor, zone)
                state(r.atMs, p, sure = false, risen = null)
            }
            up < 0 -> {
                if (s.sure) spread(days, floor - p, anchor, r.atMs, zone)
                state(r.atMs, p, sure = true, risen = null)
            }
            else -> state(anchor, floor, s.sure, s.risenMs)
        }
    }

    /** The time from [fromMs] to [toMs] was read without a lasting fall. */
    private fun flat(days: MutableMap<String, BatteryDay>, fromMs: Long, toMs: Long, zone: ZoneId) = eachDay(fromMs, toMs, zone) { key, ms ->
        days[key] = (days[key] ?: BatteryDay(key)).let { it.copy(flatMs = it.flatMs + ms, hidden = it.hidden + BatteryScale.percent(1) * ms.toDouble() / (toMs - fromMs)) }
    }

    /** [fromMs] to [toMs] cut at midnight: the day and its milliseconds. */
    private fun eachDay(fromMs: Long, toMs: Long, zone: ZoneId, part: (String, Long) -> Unit) {
        var at = fromMs
        while (at < toMs) {
            val day = dateOf(at, zone)
            val end = minOf(day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), toMs)
            part(day.toString(), end - at)
            at = end
        }
    }

    /** [points] fallen from [fromMs] to [toMs], shared over the days in between by the time each holds. */
    private fun spread(days: MutableMap<String, BatteryDay>, points: Int, fromMs: Long, toMs: Long, zone: ZoneId) {
        val total = (toMs - fromMs).toDouble()
        if (total <= 0) return
        val first = dateOf(fromMs, zone).toString()
        val last = dateOf(toMs - 1, zone).toString()
        eachDay(fromMs, toMs, zone) { key, ms ->
            val d = days[key] ?: BatteryDay(key)
            days[key] = d.copy(drain = d.drain + points * ms / total, drainMs = d.drainMs + ms,
                from = if (first == last) d.from else minOf(d.from ?: key, first), to = if (first == last) d.to else maxOf(d.to ?: key, last))
        }
    }

    /**
     * The drain per day over [from] to [to] (both included): all points fallen over all the time measured, as a day's
     * worth. Null with too little known ([known]).
     */
    fun perDay(days: List<BatteryDay>, from: LocalDate, to: LocalDate): Double? =
        known(between(days, from, to))?.high

    internal fun between(days: List<BatteryDay>, from: LocalDate, to: LocalDate) = days.filter { LocalDate.parse(it.date) in from..to }

    /** A drain per day: [high], over the steps, is what is said. [low]: when nothing was used in the time without a fall. */
    data class Known(val low: Double, val high: Double) {
        /** Whether this went up or down from [before]; null when that depends on what is hidden. */
        fun against(before: Known): BatteryDirection? =
            BatteryTrend.direction(low, before.high).takeIf { it == BatteryTrend.direction(high, before.low) }
    }

    /**
     * The drain per day of [days]. Null with less than [MIN_MEASURED_MS] measured (a charge day alone says little). For a
     * watch in steps it is the drain over the steps, and null without a single whole one (a level that stays the same may be
     * charged within its step). Null too when the time without a fall would hold more use than was counted and than a point a
     * day, or when a level stood clearly longer than a step takes ([STOOD] of what was counted): then it was charged within the
     * step, or used less, and which of the two is not known.
     */
    internal fun known(days: List<BatteryDay>): Known? {
        val ms = days.sumOf { it.measuredMs }
        if (ms < MIN_MEASURED_MS) return null
        val measured = ms.toDouble() / BatteryHistoryStore.DAY_MS
        val drain = days.sumOf { it.drain }
        if (days.none { it.flatMs > 0 }) return (drain / measured).let { Known(it, it) }
        if (drain <= 0) return null
        val falling = drain / days.sumOf { it.drainMs }
        val flat = days.sumOf { it.flatMs * falling }
        val stood = days.sumOf { maxOf(0.0, it.flatMs * falling - it.hidden) }
        return if (flat <= maxOf(drain, measured) && stood <= STOOD * drain) Known(drain / measured, falling * BatteryHistoryStore.DAY_MS) else null
    }

    /** On the cable a step takes a quarter of an hour, in strong light a few hours. */
    const val JOIN_MS = 6 * 60 * 60 * 1000L
    /**
     * Longer without a reading is a gap. The watch is read about every hour while connected, and not at night: a night is at
     * most 12 hours, so with an hour or so on either side every normal night passes.
     */
    const val GAP_MS = 14 * 60 * 60 * 1000L
    private const val STOOD = 0.15
    const val MIN_MEASURED_MS = 3 * BatteryHistoryStore.DAY_MS
}

/** Whether the drain went up or down from the month before, or stayed about the same. */
enum class BatteryDirection { UP, DOWN, SAME }

/** "about [now] % per day", and [before] it (null: no month before to compare with). */
data class BatteryTrend(val now: Double, val before: Double?, val direction: BatteryDirection?) {
    companion object {
        const val DAYS = 30

        /**
         * The last [n] days up to [today] against the [n] before. A change counts when it is at least a point a
         * day and a fifth of the month before: a watch that reports coarse steps wobbles by less than that. No
         * [before] when the change depends on what is hidden ([BatteryRollup.Known.against]).
         */
        fun of(days: List<BatteryDay>, today: LocalDate, n: Int = DAYS): BatteryTrend? {
            fun known(from: Long, to: Long) = BatteryRollup.known(BatteryRollup.between(days, today.minusDays(from), today.minusDays(to)))
            val now = known(n - 1L, 0) ?: return null
            val before = known(2L * n - 1, n.toLong())
            val direction = before?.let(now::against)
            return BatteryTrend(now.high, before?.high.takeIf { direction != null }, direction)
        }

        internal fun direction(now: Double, before: Double): BatteryDirection = when {
            abs(now - before) < maxOf(1.0, before * 0.2) -> BatteryDirection.SAME
            now > before -> BatteryDirection.UP
            else -> BatteryDirection.DOWN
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
            ds.sumOf { it.measuredMs }.takeIf { it > 0 }?.let { ms -> (ds.sumOf { it.drain } / ms * BatteryHistoryStore.DAY_MS).toFloat() }
    }
}

/** The daily summaries of each watch, kept forever in its [WatchStore] (a year is some 40 kB). Android-free. */
class BatteryDaysStore(private val store: WatchStore, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private val gson = Gson()

    /** The stored summaries; null when there are none yet (the backfill has not run). */
    fun load(watch: String): BatteryDays? =
        store.get(watch, KEY)?.value?.let { runCatching { gson.fromJson(it, BatteryDays::class.java) }.getOrNull() }
            ?.let { it.copy(days = it.days.orEmpty()) }

    fun days(watch: String): List<BatteryDay> = load(watch)?.let { BatteryRollup.shown(it, zone()) }.orEmpty()

    /** [load], for a watch in [steps] by its rule: summaries of an earlier version (or its backup) are worked out again. */
    private fun load(watch: String, steps: Boolean, readings: () -> List<BatteryReading>): BatteryDays? =
        load(watch)?.let { if (steps && !it.steps) BatteryRollup.inSteps(it, readings(), zone()) else it }

    /**
     * A reading just kept ([BatteryHistoryStore.add]): rolled into the summaries. The first time, the summaries are built
     * from [readings] (the 30 days kept so far, this one among them). [steps]: the watch gives its level in steps
     * ([BatteryScale.isH5600]). Gives the day this reading closed, for the log.
     */
    fun add(watch: String, reading: BatteryReading, readings: List<BatteryReading>, steps: Boolean = false): BatteryRollup.Step? {
        if (watch.isBlank()) return null
        val old = load(watch, steps) { readings.filter { it.atMs < reading.atMs } }
        val step = if (old == null) BatteryRollup.Step(BatteryRollup.build(readings + reading, zone(), steps), null) else BatteryRollup.step(old, reading, zone())
        if (old == null || step.days != old) store.put(watch, KEY, gson.toJson(round(step.days)))
        return step
    }

    /** [watch], in steps, said it is charging ([BatteryRollup.charging]). [readings]: the kept ones, for summaries of an earlier version. */
    fun charging(watch: String, atMs: Long, readings: () -> List<BatteryReading>) {
        val old = load(watch, steps = true, readings) ?: return
        val new = BatteryRollup.charging(old, atMs, zone())
        if (new != old) store.put(watch, KEY, gson.toJson(round(new)))
    }

    /** The summaries of [watch], built from [readings] and kept the first time (a watch that has not been read since). */
    fun daysOrBackfill(watch: String, readings: List<BatteryReading>, steps: Boolean = false): List<BatteryDay> {
        val kept = load(watch, steps) { readings }
        if (kept == null && (watch.isBlank() || readings.isEmpty())) return emptyList()
        val days = kept ?: BatteryRollup.build(readings, zone(), steps)
        if (kept == null) store.put(watch, KEY, gson.toJson(round(days)))
        return BatteryRollup.shown(days, zone())
    }

    /** The drain to two decimals: the stored text stays short. */
    private fun round(s: BatteryDays) = s.copy(days = s.days.map { it.copy(drain = Math.round(it.drain * 100) / 100.0, hidden = Math.round(it.hidden * 100) / 100.0) })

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

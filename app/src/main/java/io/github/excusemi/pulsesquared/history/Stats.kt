package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The app's own statistics over the stored history. All pure. A day, night or sample without a value is left out of
 * every sum and mean: a gap is never counted as 0.
 */

/** The mean of the values a period has, and how many days (or nights) had one. */
data class PeriodAverage(val average: Double, val count: Int)

/** A period next to the period of the same length before it. Null = too few values to say. */
data class Trend(val now: PeriodAverage?, val before: PeriodAverage?) {
    /** Now minus before, in the value's own unit; null when either is unknown. */
    val difference: Double? get() = if (now != null && before != null) now.average - before.average else null

    /** The change in whole percent of the period before; null when either is unknown or before is 0. */
    val percent: Int? get() = if (now != null && before != null && before.average > 0.0) ((now.average - before.average) / before.average * 100).roundToInt() else null
}

object Trends {
    /** A period says something when at least half of it has a value: 4 of 7, 15 of 30. */
    fun minCount(length: Int): Int = (length + 1) / 2

    /** The mean of the values that exist; null under [min] values. */
    fun average(values: List<Number?>, min: Int): PeriodAverage? {
        val v = values.filterNotNull()
        return if (v.isEmpty() || v.size < min) null else PeriodAverage(v.sumOf { it.toDouble() } / v.size, v.size)
    }

    /**
     * The [length] full days before [today] against the [length] days before those. Today is left out: its counters
     * are still running.
     */
    fun days(rows: List<DayRow>, today: LocalDate, length: Int, pick: (DayRow) -> Number?): Trend {
        val by = rows.associateBy { it.date }
        return periods(today.minusDays(1), length) { by[it.toString()]?.let(pick) }
    }

    /** The [length] nights up to and with the night that ended on [today], against the [length] nights before. */
    fun nights(rows: List<NightRow>, today: LocalDate, length: Int, pick: (NightRow) -> Number?): Trend {
        val by = rows.associateBy { it.date }
        return periods(today, length) { by[it.toString()]?.let(pick) }
    }

    private fun periods(end: LocalDate, length: Int, value: (LocalDate) -> Number?): Trend {
        fun period(last: LocalDate) = average((0 until length).map { value(last.minusDays(it.toLong())) }, minCount(length))
        return Trend(period(end), period(end.minusDays(length.toLong())))
    }
}

/** The step goal over the days: [current] and [longest] run of days in a row that reached it, the best day, and how many of the last days did. */
data class StepRecord(
    val current: Int,
    val longest: Int,
    val bestDate: LocalDate,
    val bestSteps: Int,
    /** Of the [counted] full days with a step count among the last 30, how many reached the goal. */
    val reached: Int,
    val counted: Int,
)

object StepStreaks {
    const val WINDOW = 30

    /**
     * Null without a goal or a day with steps. A day without a step count ends a run (it cannot be shown to have
     * reached the goal). Today counts once it has reached the goal and does not end the run before that. A past day
     * is held to the goal it had ([DayRow.stepGoal]); [goal], the goal now, for today and for a day stored without one.
     */
    fun of(rows: List<DayRow>, today: LocalDate, goal: Int): StepRecord? {
        if (goal <= 0) return null
        val dated = rows.mapNotNull { r -> runCatching { LocalDate.parse(r.date) }.getOrNull()?.let { it to r } }.filter { !it.first.isAfter(today) }
        val steps = dated.mapNotNull { (d, r) -> r.steps?.let { d to it } }.toMap()
        val goals = dated.mapNotNull { (d, r) -> r.stepGoal?.takeIf { it > 0 && d != today }?.let { d to it } }.toMap()
        fun goalOf(d: LocalDate) = goals[d] ?: goal
        val best = steps.maxWithOrNull(compareBy<Map.Entry<LocalDate, Int>> { it.value }.thenByDescending { it.key }) ?: return null
        fun reached(d: LocalDate) = (steps[d] ?: -1) >= goalOf(d)
        var longest = 0
        var run = 0
        var prev: LocalDate? = null
        for (d in steps.keys.sorted()) {
            run = if (!reached(d)) 0 else if (prev != null && prev.plusDays(1) == d && run > 0) run + 1 else 1
            longest = maxOf(longest, run)
            prev = d
        }
        var d = if (reached(today)) today else today.minusDays(1)
        var current = 0
        while (reached(d)) { current++; d = d.minusDays(1) }
        val window = (1..WINDOW).map { today.minusDays(it.toLong()) }.filter { it in steps }
        return StepRecord(current, longest, best.key, best.value, window.count { reached(it) }, window.size)
    }
}

/** The steps of an average day per hour: [average] has 24 entries, null where no day had a value for that hour. */
data class HourProfile(val average: List<Float?>, val days: Int, val peakHour: Int?)

object HourProfiles {
    const val MIN_DAYS = 3

    /** Over the [length] full days before [today]; null under [MIN_DAYS] days with hourly steps. */
    fun of(hours: List<HourRow>, today: LocalDate, length: Int): HourProfile? {
        val from = today.minusDays(length.toLong()).toString()
        val rows = hours.filter { it.steps != null && it.hour in 0..23 && it.date >= from && it.date < today.toString() }
        val days = rows.map { it.date }.distinct().size
        if (days < MIN_DAYS) return null
        val byHour = rows.groupBy { it.hour }
        val average = List(24) { h -> byHour[h]?.let { g -> g.sumOf { it.steps!! }.toFloat() / g.size } }
        val peak = average.withIndex().filter { (it.value ?: 0f) > 0f }.maxWithOrNull(compareBy<IndexedValue<Float?>> { it.value!! }.thenByDescending { it.index })?.index
        return HourProfile(average, days, peak)
    }
}

/**
 * When the nights usually start and end. Times are minutes after midnight (watch local clock time, so a clock change
 * does not move them); a spread is how far a night is from the usual time on average, in minutes.
 */
data class SleepRhythm(val nights: Int, val bedtime: Int, val bedtimeSpread: Int, val wakeTime: Int?, val wakeSpread: Int?)

object SleepRhythms {
    const val MIN_NIGHTS = 5
    private const val DAY = 24 * 60

    /** Over the [length] nights up to and with the one that ended on [today]; null under [MIN_NIGHTS] nights with a bedtime. */
    fun of(nights: List<NightRow>, today: LocalDate, length: Int): SleepRhythm? {
        val from = today.minusDays(length - 1L).toString()
        val rows = nights.filter { it.date >= from && it.date <= today.toString() }
        val bed = rows.mapNotNull { clock(it.fellAsleep) }
        if (bed.size < MIN_NIGHTS) return null
        val bedMean = mean(bed) ?: return null
        val wake = rows.mapNotNull { clock(it.wokeUp) }
        val wakeMean = wake.takeIf { it.size >= MIN_NIGHTS }?.let(::mean)
        return SleepRhythm(bed.size, bedMean, spread(bed, bedMean), wakeMean, wakeMean?.let { spread(wake, it) })
    }

    /** The clock time of an ISO local date-time as minutes after midnight. */
    fun clock(iso: String?): Int? = iso?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }?.let { it.hour * 60 + it.minute }

    /**
     * The middle of clock times on the 24-hour circle, so 23:30 and 00:30 give 00:00 and not noon. Null when the
     * times lie all around the clock and have no middle.
     */
    fun mean(minutes: List<Int>): Int? {
        if (minutes.isEmpty()) return null
        val x = minutes.sumOf { cos(it * 2 * Math.PI / DAY) } / minutes.size
        val y = minutes.sumOf { sin(it * 2 * Math.PI / DAY) } / minutes.size
        if (sqrt(x * x + y * y) < 0.05) return null
        return ((atan2(y, x) * DAY / (2 * Math.PI)).roundToInt() % DAY + DAY) % DAY
    }

    /** The shortest way round the clock between two times, in minutes (0 to 720). */
    fun apart(a: Int, b: Int): Int = (((a - b) % DAY + DAY) % DAY).let { minOf(it, DAY - it) }

    /** How far the times are from [middle] on average, in whole minutes. */
    fun spread(minutes: List<Int>, middle: Int): Int = minutes.map { apart(it, middle) }.average().roundToInt()
}

/** All workouts of one sport: how many, and the time and distance of the ones that have one (null when none has). */
data class SportTotal(val sport: Int, val sportName: String, val count: Int, val seconds: Int?, val km: Double?)

/** Time between two heart rates: [from] inclusive, [to] exclusive; null = no limit on that side. */
data class HeartRange(val from: Int?, val to: Int?, val seconds: Int)

/** The time per heart rate range of one workout. [highest] is the highest heart rate the zones were made from; null for fixed ranges. */
data class HeartRanges(val ranges: List<HeartRange>, val highest: Int?) {
    val totalSeconds: Int get() = ranges.sumOf { it.seconds }
}

object WorkoutStats {
    /** Per sport, the most often done first. */
    fun totals(workouts: List<WorkoutRow>): List<SportTotal> = workouts.groupBy { it.sport }.map { (sport, list) ->
        SportTotal(
            sport, list.first().sportName, list.size,
            list.mapNotNull { it.totalSec }.takeIf { it.isNotEmpty() }?.sum(),
            list.mapNotNull { it.distance?.takeIf { d -> d > 0.0 } }.takeIf { it.isNotEmpty() }?.sum(),
        )
    }.sortedWith(compareByDescending<SportTotal> { it.count }.thenBy { it.sport })

    /** How many workouts started in the [days] days before [nowMs], and in the [days] days before those. */
    fun recent(workouts: List<WorkoutRow>, nowMs: Long, days: Int = 30): Pair<Int, Int> {
        val span = days * 86_400_000L
        return workouts.count { it.startMs > nowMs - span && it.startMs <= nowMs } to
            workouts.count { it.startMs > nowMs - 2 * span && it.startMs <= nowMs - span && it.startMs > 0 }
    }

    /** The index ([WorkoutLapRow.idx]) of the lap with the best pace; null under two laps with a pace, or when laps share the best pace. */
    fun fastestLap(laps: List<WorkoutLapRow>): Int? {
        val paced = laps.filter { (it.pace ?: 0) > 0 }
        val best = paced.takeIf { it.size >= 2 }?.minOf { it.pace!! } ?: return null
        return paced.singleOrNull { it.pace == best }?.idx
    }

    /** A sample stands for at most this long: a longer step to the next one is a hole in the recording. */
    const val MAX_STEP_SEC = 60
    const val MIN_TOTAL_SEC = 60
    private val FIXED = listOf(100, 120, 140, 160)

    /**
     * The time per heart rate range from the samples. Each sample counts for the time to the next one (the usual
     * step where that is unknown or a hole); a paused sample or one without a heart rate counts for nothing. With
     * [zones] (the ones of the heart rate zones page) the ranges are those zones and time under zone 1 is its own
     * first range; without them the ranges are fixed. Null under a minute of heart rate.
     */
    fun heartRanges(samples: List<WorkoutSampleRow>, zones: io.github.excusemi.pulsesquared.zones.Zones?): HeartRanges? {
        val steps = samples.zipWithNext { a, b -> if (a.elapsedSec != null && b.elapsedSec != null) b.elapsedSec - a.elapsedSec else null }
        val valid = steps.filterNotNull().filter { it in 1..MAX_STEP_SEC }.sorted()
        if (valid.isEmpty()) return null
        val usual = valid[valid.size / 2]
        val limits = zones?.lower ?: FIXED
        val seconds = IntArray(limits.size + 1)
        samples.forEachIndexed { i, s ->
            val hr = s.hr?.takeIf { it > 0 } ?: return@forEachIndexed
            if (s.paused) return@forEachIndexed
            seconds[limits.count { hr >= it }] += steps.getOrNull(i)?.takeIf { it in 1..MAX_STEP_SEC } ?: usual
        }
        if (seconds.sum() < MIN_TOTAL_SEC) return null
        val ranges = seconds.mapIndexed { i, sec -> HeartRange(limits.getOrNull(i - 1), limits.getOrNull(i), sec) }
        return HeartRanges(ranges, zones?.max)
    }
}

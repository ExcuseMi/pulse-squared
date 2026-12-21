package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One change of the week just ended against the week before it. [strength]: the change in units of its threshold (1 = just notable). */
sealed interface WeekInsight {
    val strength: Double

    /** Asleep [diffMin] a night more (negative: less); [days]: the evenings that made most of it, empty when spread out. */
    data class Sleep(val diffMin: Int, val days: List<DayOfWeek> = emptyList()) : WeekInsight {
        override val strength get() = abs(diffMin) / WeeklyInsights.SLEEP_MIN.toDouble()
    }

    /** Bedtimes spread [spreadMin] (standard deviation) against [beforeMin] the week before. */
    data class Bedtime(val spreadMin: Int, val beforeMin: Int) : WeekInsight {
        override val strength get() = abs(spreadMin - beforeMin) / WeeklyInsights.BEDTIME_MIN.toDouble()
    }

    /** [diff] steps a day more (negative: fewer); [before] the week before's average. */
    data class Steps(val diff: Int, val before: Int) : WeekInsight {
        override val strength get() = abs(diff) / WeeklyInsights.stepsThreshold(before).toDouble()
    }

    /** Resting heart rate [diff] bpm higher (negative: lower). */
    data class RestHr(val diff: Int) : WeekInsight {
        override val strength get() = abs(diff) / WeeklyInsights.HR_BPM.toDouble()
    }

    data class Workouts(val count: Int, val before: Int) : WeekInsight {
        override val strength get() = abs(count - before) / WeeklyInsights.WORKOUTS.toDouble()
    }
}

/** What the week gives: too little to compare, or the 0 to 2 most notable changes (none: much like the week before). */
sealed interface WeekResult {
    data object NotEnough : WeekResult
    data class Changes(val items: List<WeekInsight>) : WeekResult
}

/**
 * The most notable one or two changes of the week just ended (seven days from the region's first day, a night counted on its evening)
 * against the week before. Pure. Each measure is compared only when both weeks have enough of it, and named only
 * when its change reaches its threshold; the strongest (change / threshold) first.
 */
object WeeklyInsights {
    const val MIN_NIGHTS = 4
    const val MIN_STEP_DAYS = 5
    const val MIN_HR_DAYS = 4
    const val SLEEP_MIN = 20
    const val BEDTIME_MIN = 15
    const val HR_BPM = 3
    const val WORKOUTS = 2
    /** A night this far from the week before's average is one of the nights the change came from. */
    const val NIGHT_MIN = 30
    const val MAX_ITEMS = 2

    /** A kept week's [row] with the items of [result], the week worked out again; [row] as it was when that gives too little. The send time stays. Pure. */
    fun refreshed(row: WeekRow, result: WeekResult): WeekRow =
        (result as? WeekResult.Changes)?.let { row.copy(items = WeekCodec.encode(it.items)) } ?: row

    fun stepsThreshold(before: Int): Int = maxOf(1000, (before * 0.15).roundToInt())

    /** [monday]: the first day of the week after the week to tell about (a Monday or the region's first day). */
    fun compute(nights: List<NightRow>, days: List<DayRow>, workouts: List<WorkoutRow>, monday: LocalDate, zone: ZoneId = ZoneId.systemDefault()): WeekResult {
        val last = monday.minusDays(7)
        val prev = monday.minusDays(14)
        fun inWeek(d: LocalDate, start: LocalDate) = !d.isBefore(start) && d.isBefore(start.plusDays(7))

        // Nights by their evening (the date 12 h before falling asleep).
        val byEvening = io.github.excusemi.pulsesquared.history.NightEvening.byEvening(Readiness.mainNights(nights).values)
        val nightsLast = byEvening.filterKeys { inWeek(it, last) }
        val nightsPrev = byEvening.filterKeys { inWeek(it, prev) }
        // A day's resting heart rate far from the days around it is left out ([io.github.excusemi.pulsesquared.history.RestHr]).
        val dayRows = io.github.excusemi.pulsesquared.history.RestHr.cleaned(days).mapNotNull { d -> runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { it to d } }
        val daysLast = dayRows.filter { inWeek(it.first, last) }.map { it.second }
        val daysPrev = dayRows.filter { inWeek(it.first, prev) }.map { it.second }

        val found = mutableListOf<WeekInsight>()
        var compared = false

        if (nightsLast.size >= MIN_NIGHTS && nightsPrev.size >= MIN_NIGHTS) {
            compared = true
            val before = nightsPrev.values.map { it.totalMin!! }.average()
            val now = nightsLast.values.map { it.totalMin!! }.average()
            val diff = (now - before).roundToInt()
            found += WeekInsight.Sleep(diff, sleepDays(nightsLast.mapValues { it.value.totalMin!! }, before, diff))
            val spreadNow = bedtimeSpread(nightsLast.values)
            val spreadBefore = bedtimeSpread(nightsPrev.values)
            if (spreadNow != null && spreadBefore != null) found += WeekInsight.Bedtime(spreadNow, spreadBefore)
        }

        val stepsLast = daysLast.mapNotNull { it.steps?.takeIf { s -> s > 0 } }
        val stepsPrev = daysPrev.mapNotNull { it.steps?.takeIf { s -> s > 0 } }
        if (stepsLast.size >= MIN_STEP_DAYS && stepsPrev.size >= MIN_STEP_DAYS) {
            compared = true
            val before = stepsPrev.average().roundToInt()
            found += WeekInsight.Steps(stepsLast.average().roundToInt() - before, before)
        }

        val hrLast = daysLast.mapNotNull { it.hrRest?.takeIf { h -> h > 0 } }
        val hrPrev = daysPrev.mapNotNull { it.hrRest?.takeIf { h -> h > 0 } }
        if (hrLast.size >= MIN_HR_DAYS && hrPrev.size >= MIN_HR_DAYS) {
            compared = true
            found += WeekInsight.RestHr((hrLast.average() - hrPrev.average()).roundToInt())
        }

        // Workouts are only compared next to another measure: a week without a workout is no proof of anything alone.
        if (compared) {
            val dates = workouts.map { Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate() }
            found += WeekInsight.Workouts(dates.count { inWeek(it, last) }, dates.count { inWeek(it, prev) })
        }

        if (!compared) return WeekResult.NotEnough
        return WeekResult.Changes(found.filter { it.strength >= 1.0 }.sortedByDescending { it.strength }.take(MAX_ITEMS))
    }

    /**
     * The one or two evenings that made most of a change of [diff] min a night: nights at least [NIGHT_MIN] from the
     * week before's average in the same direction, the largest first, when they hold 60 % or more of the change.
     */
    fun sleepDays(asleep: Map<LocalDate, Int>, before: Double, diff: Int): List<DayOfWeek> {
        if (diff == 0) return emptyList()
        val sign = if (diff > 0) 1 else -1
        val dev = asleep.mapValues { it.value - before }
        val total = dev.values.sum() * sign
        if (total <= 0) return emptyList()
        val picks = dev.filter { it.value * sign >= NIGHT_MIN }.entries.sortedByDescending { it.value * sign }.take(2)
        if (picks.isEmpty() || picks.sumOf { it.value * sign } < 0.6 * total) return emptyList()
        return picks.map { it.key }.sorted().map { it.dayOfWeek }
    }

    /** The standard deviation of the times of falling asleep, in minutes (around midnight: counted from 18:00); null under [MIN_NIGHTS]. */
    fun bedtimeSpread(nights: Collection<NightRow>): Int? {
        val m = nights.mapNotNull { Readiness.time(it.fellAsleep) }.map { ((it.hour * 60 + it.minute) - 18 * 60 + 1440) % 1440 }
        if (m.size < MIN_NIGHTS) return null
        val mean = m.average()
        return sqrt(m.sumOf { (it - mean) * (it - mean) } / m.size).roundToInt()
    }
}

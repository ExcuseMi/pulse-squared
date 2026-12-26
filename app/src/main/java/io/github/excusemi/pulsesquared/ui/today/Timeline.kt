package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.ZoneTimes
import io.github.excusemi.pulsesquared.insights.Readiness
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

enum class MomentKind { ASLEEP, WOKE, NAP, WORKOUT, STEP_GOAL }

/**
 * One moment of the timeline, on the calendar day of its own time ([date]). [time] is its clock time; null for the step
 * goal, of which only the hour is known ([hour]). [at] is its place in the order.
 */
data class Moment(
    val kind: MomentKind, val at: Instant, val date: LocalDate, val time: LocalTime? = null, val hour: Int? = null,
    /** Asleep in the night or nap, minutes. */
    val asleepMin: Int? = null,
    val goal: Int? = null,
    /** The night to open ([NightRow.date]). */
    val night: String? = null,
    val workout: WorkoutRow? = null,
)

/** One day of the timeline, its moments newest first. */
data class TimelineDay(val date: LocalDate, val moments: List<Moment>)

/** The moments of the stored nights, workouts and steps. Nothing is worked out that was not stored. Pure. */
object TimelineModel {
    /** Today's card shows at most so many; the page has them all. */
    const val ON_TODAY = 5
    /** The days a page shows at first, and adds each time. */
    const val PAGE_DAYS = 14

    /** The moments of [nights] and [workouts] up to [now], newest first. */
    fun of(nights: List<NightRow>, workouts: List<WorkoutRow>, now: Instant, zone: ZoneId): List<Moment> =
        (nights.flatMap { night(it, zone) } + workouts.mapNotNull { workout(it, zone) }).filter { !it.at.isAfter(now) }.sortedByDescending { it.at }

    private fun night(n: NightRow, zone: ZoneId): List<Moment> {
        val asleep = Readiness.time(n.fellAsleep)
        val woke = Readiness.time(n.wokeUp)
        val from = asleep?.let { ZoneTimes.at(it, zone) }
        val min = n.totalMin?.takeIf { it > 0 }
        val start = if (asleep != null && from != null) Moment(MomentKind.ASLEEP, from, asleep.toLocalDate(), asleep.toLocalTime(), night = n.date) else null
        // A nap is one moment, at its start.
        if (start != null && Readiness.isNap(n)) return listOf(start.copy(kind = MomentKind.NAP, asleepMin = min))
        val end = woke?.let { Moment(MomentKind.WOKE, ZoneTimes.at(it, zone, from), it.toLocalDate(), it.toLocalTime(), asleepMin = min, night = n.date) }
        return listOfNotNull(start, end)
    }

    private fun workout(w: WorkoutRow, zone: ZoneId): Moment? {
        if (w.startMs <= 0) return null
        val at = Instant.ofEpochMilli(w.startMs)
        val local = at.atZone(zone)
        return Moment(MomentKind.WORKOUT, at, local.toLocalDate(), local.toLocalTime(), workout = w)
    }

    /** A day that reached the goal it had; a day stored without its goal is left out. */
    private fun reached(d: DayRow): Boolean = (d.stepGoal ?: 0) > 0 && (d.steps ?: 0) >= d.stepGoal!!

    /**
     * The hour of [day] in which the steps reached its goal, from the stored steps per hour ([hours], of any day). The
     * watch gives no time for it, only the hours do, and only when they leave no doubt: steps of the day that are in no
     * hour could have come earlier, so where they could move the goal to another hour there is none.
     */
    fun goalHour(day: DayRow, hours: List<HourRow>): Int? {
        if (!reached(day)) return null
        val goal = day.stepGoal!!
        val steps = hours.filter { it.date == day.date && it.hour in 0..23 }.associate { it.hour to (it.steps ?: 0) }
        val apart = day.steps!! - steps.values.sum()
        var sum = 0
        for (h in 0..23) {
            val before = sum
            sum += steps[h] ?: 0
            if (sum >= goal) return h.takeIf { before + maxOf(apart, 0) < goal && sum + minOf(apart, 0) >= goal }
        }
        return null
    }

    /** The step goal moments of [days], each in its hour ([goalHour]); placed at the end of that hour, or [now] while it runs. */
    fun goals(days: List<DayRow>, hours: List<HourRow>, now: Instant, zone: ZoneId): List<Moment> {
        val byDate = hours.groupBy { it.date }
        return days.mapNotNull { d ->
            val h = goalHour(d, byDate[d.date].orEmpty()) ?: return@mapNotNull null
            val date = runCatching { LocalDate.parse(d.date) }.getOrNull() ?: return@mapNotNull null
            if (ZoneTimes.at(date.atTime(h, 0), zone).isAfter(now)) return@mapNotNull null
            Moment(MomentKind.STEP_GOAL, minOf(ZoneTimes.at(date.atTime(h, 0).plusHours(1), zone), now), date, hour = h, goal = d.stepGoal)
        }
    }

    /** The moments of [today], newest first. */
    fun today(today: LocalDate, nights: List<NightRow>, workouts: List<WorkoutRow>, days: List<DayRow>, hours: List<HourRow>, now: Instant, zone: ZoneId): List<Moment> {
        // A night is stored under the day it ended: the ones around today are enough.
        val near = nights.filter { it.date >= today.minusDays(1).toString() }
        return (of(near, workouts, now, zone).filter { it.date == today } + goals(days.filter { it.date == today.toString() }, hours, now, zone)).sortedByDescending { it.at }
    }

    /** The days that can have a moment, newest first: those of [moments] ([of]) and the ones that reached their step goal. */
    fun dates(moments: List<Moment>, days: List<DayRow>): List<LocalDate> =
        (moments.map { it.date } + days.filter(::reached).mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }).distinct().sortedDescending()

    /** The days [dates] with their [moments], newest first; a day without one is left out. */
    fun days(dates: List<LocalDate>, moments: List<Moment>): List<TimelineDay> {
        val byDate = moments.groupBy { it.date }
        return dates.sortedDescending().mapNotNull { d -> byDate[d]?.let { TimelineDay(d, it.sortedByDescending { m -> m.at }) } }
    }
}

/** A night or workout tapped in the timeline: the Sleep or Workouts tab opens it once it shows, and takes it from here. */
object TimelineOpen {
    /** [NightRow.date] of the night. */
    val night = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** Start and sport of the workout. */
    val workout = kotlinx.coroutines.flow.MutableStateFlow<Pair<Long, Int>?>(null)
}

package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.history.BreathingShown
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrDayPeak
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.Spo2Row
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.ZoneTimes
import io.github.excusemi.pulsesquared.insights.Readiness
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.phoneevents.PhoneFacts
import io.github.excusemi.pulsesquared.wakeup.Morning
import io.github.excusemi.pulsesquared.wakeup.MorningWhat
import io.github.excusemi.pulsesquared.wakeup.Mornings
import io.github.excusemi.pulsesquared.wakeup.WakeResults
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** What the timeline's chips switch on and off, in their order. Places are personal: off until chosen. */
enum class TimelineGroup(val byDefault: Boolean = true) { SLEEP, WORKOUTS, ACTIVITY, HEART, BODY, ALARM, PLACES(false) }

enum class MomentKind(val group: TimelineGroup) {
    ASLEEP(TimelineGroup.SLEEP), WOKE(TimelineGroup.SLEEP), NAP(TimelineGroup.SLEEP),
    WORKOUT(TimelineGroup.WORKOUTS),
    STEP_GOAL(TimelineGroup.ACTIVITY), ACTIVE_HOUR(TimelineGroup.ACTIVITY),
    HIGHEST_HEART(TimelineGroup.HEART),
    OXYGEN(TimelineGroup.BODY), BREATHING(TimelineGroup.BODY),
    ALARM(TimelineGroup.ALARM),
    PLACE_LEFT(TimelineGroup.PLACES), PLACE_ENTERED(TimelineGroup.PLACES),
}

/**
 * One moment of the timeline, on the calendar day of its own time ([date]). [time] is its clock time; null for the step
 * goal and the most active hour, of which only the hour is known ([hour]). [at] is its place in the order.
 */
data class Moment(
    val kind: MomentKind, val at: Instant, val date: LocalDate, val time: LocalTime? = null, val hour: Int? = null,
    /** Asleep in the night or nap, minutes. */
    val asleepMin: Int? = null,
    /** Steps: the goal reached, or those of the most active hour. */
    val goal: Int? = null,
    /** The night to open ([NightRow.date]). */
    val night: String? = null,
    val workout: WorkoutRow? = null,
    /** The day still runs: a later hour or heart rate can take its place. */
    val soFar: Boolean = false,
    val bpm: Int? = null,
    val oxygen: OxygenRun? = null,
    /** Length of the breathing exercise, seconds. */
    val breathingSec: Int? = null,
    val morning: Morning? = null,
    /** The area left or entered; null for Home. The person's own name for it: never in a log. */
    val place: String? = null,
)

/** Blood oxygen readings told as one: their [low] and [high] in %, how many, and the clock time of the first. */
data class OxygenRun(val low: Int, val high: Int, val count: Int, val since: LocalTime)

/** What the watch's history has for the days asked, read for the timeline only. [spo2] runs a day further on both sides: a night runs over midnight. */
data class TimelineStored(val hours: List<HourRow> = emptyList(), val peaks: List<HrDayPeak> = emptyList(), val spo2: List<Spo2Row> = emptyList())

/** All the timeline is made of. */
data class TimelineData(
    val nights: List<NightRow> = emptyList(),
    val workouts: List<WorkoutRow> = emptyList(),
    val days: List<DayRow> = emptyList(),
    val stored: TimelineStored = TimelineStored(),
    /** The days (ISO dates) with heart rate samples. */
    val heartDays: Set<String> = emptySet(),
    val mornings: List<Morning> = emptyList(),
    /** The kept events, of which the timeline takes those of Home and the areas. */
    val events: List<Event> = emptyList(),
)

/** One day of the timeline, its moments newest first. */
data class TimelineDay(val date: LocalDate, val moments: List<Moment>)

/** The moments of what is stored. Nothing is worked out that was not stored. Pure. */
object TimelineModel {
    /** Today's card shows at most so many; the page has them all. */
    const val ON_TODAY = 5
    /** The days a page shows at first, and adds each time. */
    const val PAGE_DAYS = 14
    /** Today's card takes at most so many of one group while another still has a moment. */
    const val OF_ONE_GROUP = 2
    /** An hour with fewer steps is no most active hour. */
    const val ACTIVE_HOUR_STEPS = 1000
    /** A day with fewer trusted 2-minute samples (an hour's worth) has no highest heart rate. */
    const val HEART_SAMPLES = 30
    /** A peak this soon after a workout is still the workout's. */
    private val AFTER_WORKOUT: Duration = Duration.ofMinutes(5)
    /** A sample stands for the two minutes from its time. */
    private val SAMPLE: Duration = Duration.ofMinutes(2)
    /** Blood oxygen readings by day no further apart than this are one line. */
    private val OXYGEN_GAP: Duration = Duration.ofHours(1)
    /** A place left or entered counts once it held this long: a return sooner takes both away. */
    val PLACE_HOLDS: Duration = Duration.ofMinutes(10)

    val PLACE_EVENTS = setOf(EventKind.HOME_ENTERED, EventKind.HOME_LEFT, EventKind.AREA_ENTERED, EventKind.AREA_LEFT)
    private val ENTERED = setOf(EventKind.HOME_ENTERED, EventKind.AREA_ENTERED)
    private val RINGS = setOf(MorningWhat.BUZZED, MorningWhat.RANG, MorningWhat.PHONE_RANG)
    /** A morning on which nothing rang is told when it says why. */
    private val QUIET = setOf(MorningWhat.WOKE_IN_WINDOW, MorningWhat.UP_BEFORE, MorningWhat.SKIPPED_WEEKEND, MorningWhat.SKIPPED_HOLIDAY,
        MorningWhat.TURNED_OFF, MorningWhat.TURNED_OFF_REMOTE, MorningWhat.MISSED, MorningWhat.NOT_FIRED)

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

    /**
     * The hour of [day] with the most steps, and those steps. None under [ACTIVE_HOUR_STEPS], none when another hour comes
     * within a tenth of it, and none when the steps of the day that are in no hour could put another hour before it.
     */
    fun activeHour(day: DayRow, hours: List<HourRow>): Pair<Int, Int>? {
        val total = day.steps ?: return null
        val steps = hours.filter { it.date == day.date && it.hour in 0..23 }.associate { it.hour to (it.steps ?: 0) }
        val (hour, most) = steps.maxByOrNull { it.value } ?: return null
        val next = steps.filterKeys { it != hour }.values.maxOrNull() ?: 0
        return (hour to most).takeIf { most >= ACTIVE_HOUR_STEPS && most - next > maxOf(total - steps.values.sum(), most / 10) }
    }

    /** The step goal moments of [days], each in its hour ([goalHour]). */
    fun goals(days: List<DayRow>, hours: List<HourRow>, now: Instant, zone: ZoneId): List<Moment> {
        val byDate = hours.groupBy { it.date }
        return days.mapNotNull { d -> goalHour(d, byDate[d.date].orEmpty())?.let { inHour(MomentKind.STEP_GOAL, d.date, it, d.stepGoal, now, zone) } }
    }

    private fun activeHours(days: List<DayRow>, hours: List<HourRow>, now: Instant, zone: ZoneId): List<Moment> {
        val byDate = hours.groupBy { it.date }
        return days.mapNotNull { d -> activeHour(d, byDate[d.date].orEmpty())?.let { (h, steps) -> inHour(MomentKind.ACTIVE_HOUR, d.date, h, steps, now, zone) } }
            .map { it.copy(soFar = runs(it.date, now, zone)) }
    }

    /** A moment of which only the hour is known; placed at the end of that hour, or [now] while it runs. */
    private fun inHour(kind: MomentKind, iso: String, h: Int, steps: Int?, now: Instant, zone: ZoneId): Moment? {
        val date = dateOf(iso) ?: return null
        val from = date.atTime(h, 0)
        if (ZoneTimes.at(from, zone).isAfter(now)) return null
        return Moment(kind, minOf(ZoneTimes.at(from.plusHours(1), zone), now), date, hour = h, goal = steps)
    }

    /**
     * The highest trusted heart rate of each day, the same value the heart rate charts mark. None when it was measured in
     * one of [workouts] or up to [AFTER_WORKOUT] after it: the workout itself is on the timeline.
     */
    fun highestHeart(peaks: List<HrDayPeak>, workouts: List<WorkoutRow>, now: Instant, zone: ZoneId): List<Moment> = peaks.filter { it.samples >= HEART_SAMPLES }.mapNotNull { p ->
        val local = dateOf(p.date)?.atStartOfDay()?.plusMinutes(p.minute.toLong()) ?: return@mapNotNull null
        val at = ZoneTimes.at(local, zone)
        val inWorkout = workouts.any { w ->
            val start = Instant.ofEpochMilli(w.startMs)
            val end = w.endMs?.let(Instant::ofEpochMilli) ?: start.plusSeconds((w.totalSec ?: 0).toLong())
            w.startMs > 0 && at.plus(SAMPLE).isAfter(start) && !at.isAfter(end.plus(AFTER_WORKOUT))
        }
        if (inWorkout) null else Moment(MomentKind.HIGHEST_HEART, at, local.toLocalDate(), local.toLocalTime(), bpm = p.bpm, soFar = runs(local.toLocalDate(), now, zone))
    }

    /** The blood oxygen readings: those of one night as one moment, by day those within [OXYGEN_GAP] of each other. At the last one's time. */
    fun oxygen(rows: List<Spo2Row>, nights: List<NightRow>, zone: ZoneId): List<Moment> {
        class Reading(val at: Instant, val local: LocalDateTime, val percent: Int, val night: Int)
        val beds = nights.mapNotNull { it.bedInstants(zone) }
        val runs = mutableListOf<MutableList<Reading>>()
        rows.filter { it.percent in 1..100 }.mapNotNull { r ->
            val local = Readiness.time(r.time) ?: return@mapNotNull null
            val at = ZoneTimes.at(local, zone)
            Reading(at, local, r.percent, beds.indexOfFirst { (from, to) -> !at.isBefore(from) && !at.isAfter(to) })
        }.sortedBy { it.at }.forEach { r ->
            val last = runs.lastOrNull()?.last()
            val same = last != null && last.night == r.night && (r.night >= 0 || Duration.between(last.at, r.at) <= OXYGEN_GAP)
            if (same) runs.last() += r else runs += mutableListOf(r)
        }
        return runs.map { run ->
            val last = run.last()
            Moment(MomentKind.OXYGEN, last.at, last.local.toLocalDate(), last.local.toLocalTime(),
                oxygen = OxygenRun(run.minOf { it.percent }, run.maxOf { it.percent }, run.size, run.first().local.toLocalTime()))
        }
    }

    private fun breathing(d: DayRow, zone: ZoneId): Moment? = BreathingShown.of(d)?.let {
        Moment(MomentKind.BREATHING, ZoneTimes.at(it.at, zone), it.at.toLocalDate(), it.at.toLocalTime(), breathingSec = it.totalSec)
    }

    /** The wake-up alarms of [mornings] that rang, at their first ring, and those that did not with the reason, at their planned time. */
    fun alarms(mornings: List<Morning>, now: Instant, zone: ZoneId): List<Moment> = Mornings.shown(mornings, now).mapNotNull { m ->
        val at = if (WakeResults.rangOn(m) != null) m.steps.firstOrNull { it.what in RINGS }?.at ?: m.alarm
            else m.alarm.takeIf { m.steps.any { it.what in QUIET } } ?: return@mapNotNull null
        val local = at.atZone(zone)
        Moment(MomentKind.ALARM, at, local.toLocalDate(), local.toLocalTime(), morning = m)
    }

    /**
     * Home and the areas left and entered. One rule against a location that jumps: a crossing counts once it held for
     * [PLACE_HOLDS]; going back sooner takes both away, so a short visit is left out too. Not an edit of the place. The
     * first event kept of Home is no return when no leave is kept before it: Android says "inside" again after a restart.
     */
    fun places(events: List<Event>, now: Instant, zone: ZoneId): List<Moment> {
        val held = LinkedHashMap<String?, MutableList<Event>>()
        events.filter { it.kind in PLACE_EVENTS && it.reason != PhoneFacts.PLACE_EDITED }.sortedBy { it.createdAt }.forEach { e ->
            val list = held.getOrPut(placeOf(e)) { mutableListOf() }
            val last = list.lastOrNull()
            when {
                last == null -> if (e.kind != EventKind.HOME_ENTERED) list += e
                last.kind == e.kind -> Unit
                e.createdAt - last.createdAt < PLACE_HOLDS.toMillis() -> list.removeAt(list.lastIndex)
                else -> list += e
            }
        }
        return held.values.flatten().filter { now.toEpochMilli() - it.createdAt >= PLACE_HOLDS.toMillis() }.map { e ->
            val at = Instant.ofEpochMilli(e.createdAt)
            val local = at.atZone(zone)
            Moment(if (e.kind in ENTERED) MomentKind.PLACE_ENTERED else MomentKind.PLACE_LEFT, at, local.toLocalDate(), local.toLocalTime(), place = placeOf(e))
        }
    }

    /** The area of a place event; null for Home. */
    private fun placeOf(e: Event): String? = e.fields[PhoneEventKinds.AREA]?.value?.toString()

    private fun dateOf(iso: String): LocalDate? = runCatching { LocalDate.parse(iso) }.getOrNull()

    private fun runs(date: LocalDate, now: Instant, zone: ZoneId) = date == now.atZone(zone).toLocalDate()

    /** The moments of [d] on [dates], of the groups that are [on], newest first. */
    fun moments(d: TimelineData, dates: Collection<LocalDate>, on: Set<TimelineGroup>, now: Instant, zone: ZoneId): List<Moment> {
        if (dates.isEmpty()) return emptyList()
        val wanted = dates.toSet()
        val iso = wanted.map { it.toString() }.toSet()
        // A night is stored under the day it ended: falling asleep in the evening is in the next day's.
        val nights = (wanted.min().minusDays(1).toString()..wanted.max().plusDays(1).toString()).let { r -> d.nights.filter { it.date in r } }
        val days = d.days.filter { it.date in iso }
        val all = of(nights, d.workouts, now, zone) +
            goals(days, d.stored.hours, now, zone) + activeHours(days, d.stored.hours, now, zone) +
            highestHeart(d.stored.peaks, d.workouts, now, zone) +
            oxygen(d.stored.spo2, nights, zone) + days.mapNotNull { breathing(it, zone) } +
            alarms(d.mornings, now, zone) + places(d.events, now, zone)
        return all.filter { it.kind.group in on && it.date in wanted && !it.at.isAfter(now) }.sortedByDescending { it.at }
    }

    /** The moments of [today] of all groups, newest first. */
    fun today(today: LocalDate, nights: List<NightRow>, workouts: List<WorkoutRow>, days: List<DayRow>, hours: List<HourRow>, now: Instant, zone: ZoneId): List<Moment> =
        moments(TimelineData(nights, workouts, days, TimelineStored(hours)), listOf(today), TimelineGroup.entries.toSet(), now, zone)

    /** Today's card of [moments] (newest first): the newest ones, but at most [OF_ONE_GROUP] of a group while another has one left. */
    fun forCard(moments: List<Moment>): List<Moment> {
        val taken = mutableMapOf<TimelineGroup, Int>()
        val (first, rest) = moments.partition { (taken.merge(it.kind.group, 1, Int::plus) ?: 0) <= OF_ONE_GROUP }
        return (first + rest).take(ON_TODAY).sortedByDescending { it.at }
    }

    /** The days that can have a moment of the groups [on], newest first; the hours and heart rate of a day then tell whether it has. */
    fun dates(d: TimelineData, on: Set<TimelineGroup>, now: Instant, zone: ZoneId): List<LocalDate> {
        fun days(group: TimelineGroup, has: (DayRow) -> Boolean) = if (group in on) d.days.filter(has).map { it.date } else emptyList()
        val own = (of(d.nights, d.workouts, now, zone) + alarms(d.mornings, now, zone) + places(d.events, now, zone)).filter { it.kind.group in on }.map { it.date }
        val stored = days(TimelineGroup.ACTIVITY) { reached(it) || (it.steps ?: 0) >= ACTIVE_HOUR_STEPS } +
            days(TimelineGroup.BODY) { it.breathingAt != null || it.spo2 != null } + (if (TimelineGroup.HEART in on) d.heartDays else emptySet())
        return (own + stored.mapNotNull(::dateOf)).distinct().sortedDescending()
    }

    /** The days [dates] with their [moments], newest first; a day without one is left out. */
    fun days(dates: List<LocalDate>, moments: List<Moment>): List<TimelineDay> {
        val byDate = moments.groupBy { it.date }
        return dates.sortedDescending().mapNotNull { d -> byDate[d]?.let { TimelineDay(d, it.sortedByDescending { m -> m.at }) } }
    }
}

/** A night or workout tapped in the timeline: the Sleep or Workouts tab opens it once it shows, and takes it from here. */
object TimelineOpen {
    /** In place of a date: the newest night, not one picked before. */
    const val NEWEST = ""
    /** [NightRow.date] of the night, or [NEWEST]. */
    val night = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** Start and sport of the workout. */
    val workout = kotlinx.coroutines.flow.MutableStateFlow<Pair<Long, Int>?>(null)
}

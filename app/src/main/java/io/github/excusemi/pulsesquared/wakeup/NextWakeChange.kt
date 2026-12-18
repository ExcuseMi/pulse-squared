package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.smartalarm.DayKind
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmPlanner
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * What a change does to the next wake-up, for the words after it (the holiday card, the alarm sheet). Pure; the
 * planner's own rules ([WakePlanner]) are not changed here, only read twice.
 */
object NextWakeChange {
    /** What the scheduler plans from: the alarms and days, the wake-up that rang last and the ones skipped ([WakeUpScheduler.replan]). */
    data class Plan(
        val alarms: List<WakeAlarm>,
        val oneOffs: List<OneOff>,
        val free: FreeDays,
        val appts: List<Appointment> = emptyList(),
        val lastFired: java.time.Instant? = null,
        val skipped: Set<java.time.Instant> = emptySet(),
    )

    /** A days-off edit that leaves the next wake-up [next] as it is: it applies from [from], at [time] (null: no alarm then). */
    data class Stays(val next: ZonedDateTime, val from: LocalDate, val time: LocalTime?)

    /** Alarm [alarm]'s next wake-up moved from [was] to [now] (either null: none in the next two weeks). */
    data class AlarmMove(val alarm: WakeAlarm, val was: ZonedDateTime?, val now: ZonedDateTime?)

    /** Each alarm's next wake-up with the free days [free], as the scheduler counts: after the one that rang last, past a skipped one. */
    fun nextPerAlarm(now: ZonedDateTime, p: Plan, free: FreeDays = p.free): Map<String, ZonedDateTime> =
        WakePlanner.occurrences(now, p.alarms, p.oneOffs, free, p.appts)
            .filter { (p.lastFired == null || it.instant > p.lastFired) && it.instant !in p.skipped }
            .groupBy { it.alarmId }.mapValues { it.value.first().at }

    /** Each alarm whose next wake-up moves when the free days go from [p]'s to [after] (a holiday ended or moved), in the list's order. */
    fun byFree(now: ZonedDateTime, p: Plan, after: FreeDays): List<AlarmMove> {
        val was = nextPerAlarm(now, p)
        val then = nextPerAlarm(now, p, after)
        return p.alarms.mapNotNull { a -> if (was[a.id] == then[a.id]) null else AlarmMove(a, was[a.id], then[a.id]) }
    }

    /**
     * Ending the holiday now against keeping today: each alarm whose next wake-up moves and was or would be today
     * ([AlarmMove.was] with the holiday, [AlarmMove.now] without); empty when no wake-up today depends on it.
     */
    fun endingToday(now: ZonedDateTime, p: Plan): List<AlarmMove> {
        val h = p.free.holiday ?: return emptyList()
        val today = now.toLocalDate()
        if (!h.isOn(today)) return emptyList()
        return byFree(now, p, p.free.copy(holiday = null)).filter { it.was?.toLocalDate() == today || it.now?.toLocalDate() == today }
    }

    /**
     * A change of [old]'s days-off rule to [new]'s that leaves its next wake-up where it was: the first day it rings
     * otherwise. Null when the days-off rule did not change, the next wake-up moved, or no day in the next two weeks differs.
     */
    fun daysOffStays(now: ZonedDateTime, old: WakeAlarm, new: WakeAlarm, oneOffs: List<OneOff>, free: FreeDays, appts: List<Appointment> = emptyList()): Stays? {
        if (old.free == new.free && old.holiday == new.holiday) return null
        val before = WakePlanner.nextOf(now, listOf(old), oneOffs, free, appts)[old.id]?.at ?: return null
        val after = WakePlanner.nextOf(now, listOf(new), oneOffs, free, appts)[new.id]?.at
        if (before != after) return null
        val today = now.toLocalDate()
        val day = (0..WakePlanner.DAYS).map { today.plusDays(it.toLong()) }.firstOrNull { d ->
            val o = WakePlanner.forDay(d, old, oneOffs, free, appts, now.zone)
            val n = WakePlanner.forDay(d, new, oneOffs, free, appts, now.zone)
            o?.at != n?.at && (d > today || listOfNotNull(o, n).any { it.instant > now.toInstant() })
        } ?: return null
        return Stays(before, day, WakePlanner.forDay(day, new, oneOffs, free, appts, now.zone)?.at?.toLocalTime())
    }
}

/** Whether the coming morning is a day off, for the note under "On days off". Pure. */
sealed class DayOffNote {
    /** The coming morning is in the holiday, until [until] (null: until it is turned off). */
    data class Holiday(val until: LocalDate?) : DayOffNote()
    /** The coming morning ([today]: this morning, else tomorrow's) is a weekend day. */
    data class Off(val today: Boolean) : DayOffNote()
    /** The coming morning is a work day; the next day off is [next] (null: none in the next two weeks). */
    data class Work(val today: Boolean, val next: LocalDate?) : DayOffNote()

    companion object {
        /**
         * The coming morning: today between midnight and today's wake-up ([todayAt], the alarm's time today; null: none
         * today), else tomorrow.
         */
        fun comingMorning(now: LocalDateTime, todayAt: LocalTime?): LocalDate =
            if (todayAt != null && now.toLocalTime() < todayAt) now.toLocalDate() else now.toLocalDate().plusDays(1)

        fun of(now: LocalDateTime, todayAt: LocalTime?, free: FreeDays): DayOffNote {
            val morning = comingMorning(now, todayAt)
            val isToday = morning == now.toLocalDate()
            return when (SmartAlarmPlanner.kindOf(morning, free)) {
                DayKind.HOLIDAY -> Holiday(free.holiday?.until)
                DayKind.WEEKEND -> Off(isToday)
                DayKind.WORK -> Work(isToday, (1..WakePlanner.DAYS).map { morning.plusDays(it.toLong()) }.firstOrNull { SmartAlarmPlanner.kindOf(it, free) != DayKind.WORK })
            }
        }
    }
}

/** The day a one-off day starts at in "Add a day": today while a wake-up today is still to come ([next]), else tomorrow. Pure. */
object OneOffDefault {
    fun date(today: LocalDate, next: Collection<ZonedDateTime>): LocalDate = if (next.any { it.toLocalDate() == today }) today else today.plusDays(1)
}

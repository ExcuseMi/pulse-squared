package io.github.excusemi.pulsesquared.routine.builtin

import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.Moment
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Routine
import java.time.Instant
import java.time.ZoneId

/** The app's own moment feeds: the calendars' events, and the clock's times. Pure. */
object BuiltinFeeds {
    /** How far ahead the feeds reach. */
    const val HORIZON_MS = 3 * 24 * 3_600_000L

    /** The longest "before" of a calendar routine (minutes). */
    const val MAX_LEAD_MIN = 7 * 24 * 60

    /**
     * How far ahead the calendar feed reaches: the longest lead and a day, so an event is in the feed before its
     * reminder is due (with 3 days a "5 days before" fired when the event entered the feed).
     */
    const val CALENDAR_HORIZON_MS = MAX_LEAD_MIN * 60_000L + 24 * 3_600_000L

    /**
     * [minute] after the start of [day] on the wall clock in [zone] (1440 is the next day's midnight): on the days the
     * clock changes "08:00" stays 08:00 (adding minutes to midnight's instant gave 09:00 or 07:00).
     */
    fun wallClock(day: java.time.LocalDate, minute: Int, zone: ZoneId): Long =
        day.plusDays((minute / 1440).toLong()).atTime(java.time.LocalTime.ofSecondOfDay((minute % 1440) * 60L)).atZone(zone).toInstant().toEpochMilli()

    /**
     * Each event as a moment: its key the calendar and the event's id, its instant the start (an all-day event's
     * day at midnight in [zone], a whole day the routine's time of day places), tagged with its calendar and kind. One moment per event: two at the same minute give
     * one message each.
     */
    fun calendar(events: List<CalEvent>, zone: ZoneId): List<Moment> = events.map { e ->
        val at = if (e.allDay) Instant.ofEpochMilli(e.start).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli() else e.start
        Moment(
            key = "cal:${e.calendarId}:${e.id}",
            at = at,
            end = e.end.takeIf { it > at },
            attrs = mapOf(B.CALENDARS to listOf(e.calendarId), B.KINDS to listOf(if (e.allDay) B.ALL_DAY else B.TIMED)),
            values = buildMap {
                put("title", e.title)
                if (!e.allDay) put("time", e.start.toString())
                if (!e.allDay && e.end > e.start) put("end", e.end.toString())
                if (e.location.isNotBlank()) put("location", e.location)
                put("calendar", e.calendar)
            },
            wholeDay = e.allDay,
        )
    }

    /** Each event with a time of its own as the moment it ends ([calendar] gives the starts); an all-day event has no such moment. */
    fun calendarEnds(events: List<CalEvent>, zone: ZoneId): List<Moment> =
        calendar(events.filter { !it.allDay && !it.todo && it.end > it.start }, zone).map { it.copy(at = it.end!!, end = null) }

    /** Whether [title] has none of the routine's skip words (comma separated, any case). */
    fun noSkipWord(r: Routine, title: String): Boolean {
        val words = Params.text(r.trigger.arg(B.SKIP_WORDS)).orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val t = title.lowercase()
        return words.none { it in t }
    }

    /**
     * The clock's moments for the routines on "At a time": each distinct time they ask, on each day from [now] to the
     * horizon, tagged with the time as the routine wrote it and the day.
     */
    fun times(routines: List<Routine>, now: Long, zone: ZoneId): List<Moment> {
        val asked = routines.filter { it.on && it.trigger.key == B.TIME_AT }.mapNotNull { r ->
            val raw = Params.text(r.trigger.arg(B.TIME)) ?: return@mapNotNull null
            Params.clock(r.trigger.arg(B.TIME))?.let { raw to it }
        }.distinct()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return (-1..3).flatMap { d ->
            val day = today.plusDays(d.toLong())
            asked.map { (raw, minute) ->
                val at = wallClock(day, minute, zone)
                Moment("time:$raw:$day", at, attrs = mapOf(B.TIME to listOf(raw), B.DAYS to listOf(B.DAY_IDS[day.dayOfWeek.ordinal])))
            }
        }.filter { it.at in (now - 24 * 3_600_000L)..(now + HORIZON_MS) }
    }
}

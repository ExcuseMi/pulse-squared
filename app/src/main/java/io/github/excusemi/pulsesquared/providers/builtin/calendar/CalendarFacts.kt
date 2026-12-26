package io.github.excusemi.pulsesquared.providers.builtin.calendar

import android.content.Context
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.providers.core.ConditionSpec
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.routine.live.RoutineWork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The calendar's fact "In an event of <calendar>", one per shared calendar (`app:calendar/in_event:<id>`). Busy events
 * only: a timed event; an all-day event and a to-do do not count. (The shared calendars carry no free or busy mark, so
 * every timed event counts as busy.) Pure, apart from [refresh].
 */
object CalendarFacts {
    /** A "no" holds until the next event starts, or this long at most (the calendar may change meanwhile). */
    const val HORIZON_MS = 6 * 3_600_000L

    fun id(calendarId: String) = "in_event:$calendarId"
    fun key(calendarId: String) = SourceKeys.of(CalendarProvider.ID, id(calendarId))
    val PREFIX = SourceKeys.of(CalendarProvider.ID, "in_event:")

    /** Each calendar fact's key with its calendar's name, as last read ([refresh]). */
    private val names = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** [calendars]' names kept for [logKey] (a calendar no longer shared keeps its name for its last line). */
    fun rememberNames(calendars: List<CalendarInfo>) {
        calendars.forEach { c -> if (c.name.isNotBlank()) names[key(c.id)] = c.name }
    }

    /** [key] for the log: a calendar's fact with the calendar's name in place of its id (the id when it has none). */
    fun logKey(key: String): String = if (key.startsWith(PREFIX)) names[key]?.let { PREFIX + it } ?: key else key

    fun spec(c: CalendarInfo, name: (String) -> String): ConditionSpec =
        ConditionSpec(id(c.id), name(c.name.ifEmpty { c.id }), validMinutes = (HORIZON_MS / 60_000).toInt())

    private fun busy(e: CalEvent) = !e.allDay && !e.todo && e.end > e.start

    /**
     * Whether [now] is in a busy event of calendar [calendarId], and until when that holds: the end of the events that
     * follow on without a gap, or the start of the next one (at most [HORIZON_MS] ahead).
     */
    fun of(events: List<CalEvent>, calendarId: String, now: Long): Pair<Boolean, Long> {
        val busy = events.filter { it.calendarId == calendarId && busy(it) }
        if (busy.any { it.start <= now && now < it.end }) {
            var end = busy.filter { it.start <= now && now < it.end }.maxOf { it.end }
            while (true) {
                val next = busy.filter { it.start <= end && it.end > end }.maxOfOrNull { it.end } ?: break
                end = next
            }
            return true to end
        }
        val next = busy.filter { it.start > now }.minOfOrNull { it.start }
        return false to minOf(next ?: Long.MAX_VALUE, now + HORIZON_MS)
    }

    /** The facts of every calendar, keyed for the FactStore. */
    fun all(calendars: List<CalendarInfo>, events: List<CalEvent>, now: Long): Map<String, Pair<Boolean?, Long?>> =
        calendars.associate { c -> of(events, c.id, now).let { (v, until) -> key(c.id) to (v to until) } }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timer: Job? = null

    /**
     * Works the facts out again from the shared calendars, forgets those of calendars no longer shared, and (while the
     * app runs) does it again when the first one runs out. Reads the calendars: not on the main thread. [first]: nothing
     * used them until now ([FactStore.putAll]). False when the calendars are not open yet.
     */
    fun refresh(context: Context, store: FactStore = FactStore.app, first: Boolean = false): Boolean {
        val cal = CalendarData.shared() ?: return false
        val now = System.currentTimeMillis()
        val calendars = runCatching { cal.calendars() }.getOrDefault(emptyList())
        // An event that started up to a day ago may still run; the next ones up to the horizon.
        val events = runCatching { cal.events(now - 24 * 3_600_000L, now + HORIZON_MS) }.getOrDefault(emptyList())
        val facts = all(calendars, events, now)
        rememberNames(calendars)
        store.putAll(facts, now, first)
        store.removeAll(PREFIX, keep = facts.keys)
        val next = facts.values.mapNotNull { it.second }.filter { it > now }.minOrNull()
        synchronized(this) {
            timer?.cancel()
            if (next != null) timer = RoutineWork.track("calendar facts", scope.launch {
                delay((next - System.currentTimeMillis()).coerceIn(1_000L, HORIZON_MS))
                runCatching { if (CalendarRuntime.wanted(context)) refresh(context, store) }
            })
        }
        return true
    }

    /** Nothing needs the facts any more: no next time. */
    @Synchronized
    fun stop() { timer?.cancel(); timer = null }
}

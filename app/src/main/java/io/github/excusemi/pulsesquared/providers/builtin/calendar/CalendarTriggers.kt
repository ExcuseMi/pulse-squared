package io.github.excusemi.pulsesquared.providers.builtin.calendar

import android.content.Context
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.providers.core.BindingStore
import io.github.excusemi.pulsesquared.providers.core.LiveTriggers
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.core.TriggerSpec
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The calendar's triggers, two per shared calendar: "An event of <calendar> starts" (`starts:<id>`) and
 * "... ends" (`ends:<id>`), with the event's title and location as fields. Timed events only, as the "In an event"
 * fact: an all-day event and a to-do do not count. A trigger fires only while a binding that is on uses it; one that
 * comes more than [GRACE_MS] late (the app was not running) is logged as missed, not fired. Pure, apart from [refresh].
 */
object CalendarTriggers {
    const val TITLE = "title"
    const val LOCATION = "location"
    val FIELDS = listOf(TITLE, LOCATION)

    /** How late a start or end may still fire (the phone slept through the timer). */
    const val GRACE_MS = 10 * 60_000L

    /** How far ahead the next one is looked for; the timer checks again after it at most. */
    const val HORIZON_MS = CalendarFacts.HORIZON_MS

    enum class Edge { START, END }

    fun startsId(calendarId: String) = "starts:$calendarId"
    fun endsId(calendarId: String) = "ends:$calendarId"
    fun key(calendarId: String, edge: Edge) = SourceKeys.of(CalendarProvider.ID, if (edge == Edge.START) startsId(calendarId) else endsId(calendarId))

    /** The two triggers of each calendar; [name] gives "An event of <calendar> starts" or "... ends". */
    fun specs(calendars: List<CalendarInfo>, name: (String, Edge) -> String): List<TriggerSpec> = calendars.flatMap { c ->
        val n = c.name.ifEmpty { c.id }
        listOf(TriggerSpec(startsId(c.id), name(n, Edge.START), fields = FIELDS), TriggerSpec(endsId(c.id), name(n, Edge.END), fields = FIELDS))
    }

    /** One start or end of an event, at [at], as trigger [key]. */
    data class Due(val key: String, val at: Long, val edge: Edge, val event: CalEvent)

    private fun timed(e: CalEvent) = !e.allDay && !e.todo && e.end > e.start

    /** Every start and end of a timed event in ([from], [to]], in time order. */
    fun due(events: List<CalEvent>, from: Long, to: Long): List<Due> = events.filter(::timed).flatMap { e ->
        listOfNotNull(
            Due(key(e.calendarId, Edge.START), e.start, Edge.START, e).takeIf { e.start in (from + 1)..to },
            Due(key(e.calendarId, Edge.END), e.end, Edge.END, e).takeIf { e.end in (from + 1)..to },
        )
    }.sortedBy { it.at }

    /** The first start or end after [after] (at most [HORIZON_MS] ahead); null for none. */
    fun next(events: List<CalEvent>, after: Long): Long? = events.filter(::timed).flatMap { listOf(it.start, it.end) }.filter { it > after && it <= after + HORIZON_MS }.minOrNull()

    /** The values a fire carries: the title and the location (only those the event has). */
    fun values(e: CalEvent): Map<String, String> = buildMap {
        put(TITLE, e.title)
        if (e.location.isNotBlank()) put(LOCATION, e.location)
    }

    /**
     * What to do with the starts and ends since [last] up to [now]: fire those a binding [uses] that are at most
     * [GRACE_MS] late, and miss the older ones. [last] null (the first look): from [now] - [GRACE_MS].
     */
    fun plan(events: List<CalEvent>, last: Long?, now: Long, uses: (String) -> Boolean): Pair<List<Due>, List<Due>> {
        val from = last?.coerceAtMost(now) ?: (now - GRACE_MS)
        val used = due(events, from, now).filter { uses(it.key) }
        return used.partition { now - it.at <= GRACE_MS }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timer: Job? = null
    private const val LAST = "trig.calendar.last"

    /**
     * Fires the starts and ends that came since the last look (bindings on them only), then waits for the next one
     * while the app runs. Reads the calendars: not on the main thread.
     */
    fun refresh(context: Context) {
        val c = context.applicationContext
        val cal = CalendarData.shared() ?: return
        val now = System.currentTimeMillis()
        val store = AppStores.watchStore(c)
        val last = runCatching { store.get(SourceStore.ALL, LAST)?.value?.toLong() }.getOrNull()
        val events = runCatching { cal.events(now - 24 * 3_600_000L, now + HORIZON_MS) }.getOrDefault(emptyList())
        val used = runCatching {
            BindingStore(store).all().filter { it.on && it.trigger.kind == TriggerKind.PROVIDER && it.trigger.param.startsWith("${CalendarProvider.ID}/") }.map { it.trigger.param }.toSet()
        }.getOrDefault(emptySet())
        if (used.isNotEmpty()) {
            val (fire, missed) = plan(events, last, now, used::contains)
            val by = runCatching { c.getString(io.github.excusemi.pulsesquared.R.string.src_group_calendars) }.getOrDefault("Calendars")
            missed.forEach { AppLog.log(LogSource.App, "Triggers: ${it.key} at ${hm(it.at)} missed (${(now - it.at) / 60_000} min late, the app was not running)") }
            fire.forEach { d -> LiveTriggers.fire(d.key, null, values(d.event), Actor.app("Calendars"), by, reason = "event ${if (d.edge == Edge.START) "starts" else "ends"} at ${hm(d.at)}") }
        }
        runCatching { store.put(SourceStore.ALL, LAST, now.toString()) }
        val next = next(events, now)
        synchronized(this) {
            timer?.cancel()
            timer = scope.launch {
                delay(((next ?: (now + HORIZON_MS)) - System.currentTimeMillis()).coerceIn(1_000L, HORIZON_MS))
                runCatching { refresh(c) }
            }
        }
    }

    private fun hm(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).let { "%02d:%02d".format(it.hour, it.minute) }

    /** The trigger a binding has for [calendarId]'s [edge]. */
    fun trigger(calendarId: String, edge: Edge) = Trigger(TriggerKind.PROVIDER, key(calendarId, edge))
}

package io.github.excusemi.pulsesquared.providers.plugin

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.plugin.api.CalendarEvent
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginCalendarRow
import io.github.excusemi.pulsesquared.plugin.jsruntime.SharedCalendars
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** One calendar a plugin published: its provider, the plugin's name, its own id and name, its events and when. */
data class PublishedCalendar(
    val provider: String,
    val plugin: String,
    val id: String,
    val name: String,
    val events: List<CalendarEvent>,
    val at: Long,
) {
    /** Its id in Manage calendars and the calendar sources: `plugin:<plugin>.<id>` or `js:<plugin>.<id>`. */
    val calendarId: String get() = PluginCalendars.calendarId(ProviderId(provider), id)
}

/**
 * The plugins' calendars (role DATA, plugin interface 0.4.19), as the app's data side reads them ([SharedCalendars],
 * added to [io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData]): next to the phone calendars and
 * the links, they get reminders and the "In an event of" fact like those. Each calendar is kept on the phone in [dir]
 * (private app data, never exported: titles are the person's), one file each, so a restart keeps them before the
 * plugin publishes again. A calendar of a plugin that is not running ([running]) is listed on the Manage calendars page
 * ([rows]) but not used.
 */
class PluginCalendars(
    private val dir: File?,
    private val running: (ProviderId) -> Boolean,
) : SharedCalendars {
    private val gson = Gson()
    private val all = ConcurrentHashMap<String, PublishedCalendar>()
    @Volatile private var loaded = false

    /** What changed for the App log, null when nothing did. */
    @Synchronized
    fun publish(provider: ProviderId, plugin: String, id: String, name: String, events: List<CalendarEvent>, now: Long): PluginResult<String?> {
        load()
        if (!CalendarEvent.CALENDAR_ID.matches(id)) return PluginResult.Failed(FailReason.INVALID, "calendar id $id: lower case letters, digits and _ (at most 40)")
        val cid = calendarId(provider, id)
        if (!all.containsKey(cid) && all.values.count { it.provider == provider.value } >= CalendarEvent.MAX_CALENDARS) {
            return PluginResult.Failed(FailReason.INVALID, "at most ${CalendarEvent.MAX_CALENDARS} calendars")
        }
        problem(events)?.let { return PluginResult.Failed(FailReason.INVALID, it) }
        val clean = name.trim().take(NAME_MAX).ifEmpty { id }
        val before = all[cid]
        if (before != null && before.name == clean && before.events == events && before.plugin == plugin) return PluginResult.Ok(null)
        val c = PublishedCalendar(provider.value, plugin, id, clean, events, now)
        all[cid] = c
        save(c)
        return PluginResult.Ok(
            if (before == null) "calendar $id published (${events.size} events)"
            else "calendar $id: ${events.size} events" + (if (before.name != clean) ", renamed" else "") + " (were ${before.events.size})",
        )
    }

    /** Removes [provider]'s calendar [id]; true when there was one. */
    @Synchronized
    fun remove(provider: ProviderId, id: String): Boolean {
        load()
        val cid = calendarId(provider, id)
        val gone = all.remove(cid) ?: return false
        file(gone.calendarId)?.delete()
        return true
    }

    /** Every published calendar, running or not. */
    fun published(): List<PublishedCalendar> { load(); return all.values.sortedWith(compareBy({ it.plugin.lowercase() }, { it.name.lowercase() })) }

    /** The calendars [provider] published (their ids in Manage calendars). */
    fun of(provider: ProviderId): List<String> = published().filter { it.provider == provider.value }.map { it.calendarId }

    /** The Manage calendars page's rows. */
    fun rows(): List<PluginCalendarRow> = published().map { c ->
        PluginCalendarRow(c.calendarId, c.name, c.plugin, c.events.size, c.at, running(ProviderId(c.provider)))
    }

    private fun live(): List<PublishedCalendar> = published().filter { runCatching { running(ProviderId(it.provider)) }.getOrDefault(false) }

    override fun calendars(): List<CalendarInfo> = live().map { CalendarInfo(it.calendarId, it.name, CalendarSource.PLUGIN, plugin = it.plugin) }

    override fun events(from: Long, to: Long, filter: Set<String>?): List<CalEvent> {
        val want = filter?.map { it.lowercase() }?.toSet()
        return live().filter { want == null || it.calendarId.lowercase() in want || it.name.lowercase() in want }.flatMap { c ->
            c.events.filter { e -> if (e.todo) e.start in from until to else e.start < to && e.end > from }.map { e ->
                CalEvent("${c.calendarId}:${e.id}", c.calendarId, c.name, e.title, e.start, e.end, e.allDay, e.location, e.reminders, todo = e.todo)
            }
        }.sortedBy { it.start }
    }

    /** Remote help's part: each calendar's id, plugin, name, event count, when, and whether it is used. No titles. */
    fun stateJson(): JsonArray = JsonArray().also { a ->
        published().forEach { c ->
            a.add(JsonObject().apply {
                addProperty("id", c.calendarId); addProperty("plugin", c.plugin); addProperty("name", c.name)
                addProperty("events", c.events.size); addProperty("at", java.time.Instant.ofEpochMilli(c.at).toString())
                addProperty("used", runCatching { running(ProviderId(c.provider)) }.getOrDefault(false))
            })
        }
    }

    private fun load() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            dir?.listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
                // Gson may leave a field null whatever its type says: such a file is left out, the others still load.
                runCatching {
                    gson.fromJson(f.readText(), PublishedCalendar::class.java)
                        ?.takeIf { c -> (c.provider as String?).orEmpty().isNotEmpty() && (c.id as String?).orEmpty().isNotEmpty() && (c.plugin as String?) != null && (c.name as String?) != null }
                        ?.let { c -> all[c.calendarId] = c.copy(events = c.events.orEmpty().filterNotNull()) }
                }
            }
            loaded = true
        }
    }

    private fun save(c: PublishedCalendar) {
        val f = file(c.calendarId) ?: return
        runCatching { f.parentFile?.mkdirs(); f.writeText(gson.toJson(c)) }
    }

    private fun file(calendarId: String): File? = dir?.let { File(it, calendarId.replace(':', '_') + ".json") }

    companion object {
        const val NAME_MAX = 80

        fun calendarId(provider: ProviderId, id: String) = "${provider.kind}:${provider.value.substringAfter(':')}.$id"

        /** Why [events] cannot be published (named by their place), null when they can. */
        fun problem(events: List<CalendarEvent>): String? {
            if (events.size > CalendarEvent.MAX_EVENTS) return "at most ${CalendarEvent.MAX_EVENTS} events"
            val ids = HashSet<String>()
            events.forEachIndexed { i, e ->
                when {
                    e.id.isBlank() || e.id.length > 200 -> return "events[$i]: an id of 1 to 200 characters"
                    !ids.add(e.id) -> return "events[$i]: id ${e.id} twice"
                    e.start < 0 || e.end < e.start -> return "events[$i]: its end is before its start"
                    e.reminders.any { it !in 0..40_320 } -> return "events[$i]: reminders are minutes from 0 to 40320"
                }
            }
            return null
        }
    }
}

package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.plugin.api.CalendarEvent

/**
 * A JS plugin's conditions and calendars (plugin interface 0.4.19): `conditions.set(id, value, {validMinutes})` for an
 * id of `provides.conditions`, `calendars.publish(id, name, events)` for an id of `provides.calendars`. Pure: the
 * checks; the runner hands what passes to the host ([JsSourceCalls]).
 */
object JsProvides {
    const val SET = "conditions.set"
    const val PUBLISH = "calendars.publish"
    const val ID_MAX = 200
    const val TEXT_MAX = 500
    const val NAME_MAX = 80
    /** The most minutes before an event a reminder may be (four weeks). */
    const val REMINDER_MAX = 40_320

    /** A checked `conditions.set`: the fact's id, its value (null unknown) and how long it holds (null: as declared). */
    data class SetCall(val id: String, val value: Boolean?, val validForMs: Long?)

    /** A checked `calendars.publish`. */
    data class PublishCall(val id: String, val name: String, val events: List<CalendarEvent>)

    private fun obj(argsJson: String): JsonObject = runCatching { Gson().fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: JsonObject()

    /** `conditions.set` of [m]: refused for an undeclared id, a value that is not true, false or null, or a bad time. */
    fun set(m: Manifest, argsJson: String): SetCall {
        val a = obj(argsJson)
        val id = a.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (m.conditions.isEmpty()) throw JsRefused("$SET: condition $id is not declared (manifest.yaml provides.conditions)")
        val spec = m.conditions.firstOrNull { it.id == id } ?: throw JsRefused("$SET: id is one of ${m.conditions.joinToString { it.id }}")
        val v = a.get("value")
        val value = when {
            v == null || v.isJsonNull -> null
            v.isJsonPrimitive && v.asJsonPrimitive.isBoolean -> v.asBoolean
            else -> throw JsRefused("$SET(id, value): value is true, false or null (not known)")
        }
        val minutes = a.get("validMinutes")?.takeIf { !it.isJsonNull }?.let { n ->
            val d = runCatching { n.asDouble }.getOrNull()
            if (d == null || d.isNaN() || d <= 0 || d > ManifestCondition.MAX_VALID_MINUTES) throw JsRefused("$SET: validMinutes from 1 to ${ManifestCondition.MAX_VALID_MINUTES}")
            d
        }
        return SetCall(spec.id, value, minutes?.let { (it * 60_000).toLong() } ?: spec.validMinutes?.let { it * 60_000L })
    }

    /** `calendars.publish` of [m]: refused for an undeclared id or a bad event (named by its place in the list). */
    fun publish(m: Manifest, argsJson: String): PublishCall {
        val a = obj(argsJson)
        val id = a.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (m.calendars.isEmpty()) throw JsRefused("$PUBLISH: calendar $id is not declared (manifest.yaml provides.calendars)")
        val spec = m.calendars.firstOrNull { it.id == id } ?: throw JsRefused("$PUBLISH: id is one of ${m.calendars.joinToString { it.id }}")
        val name = a.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.take(NAME_MAX)?.ifEmpty { null } ?: spec.name
        val list = a.get("events")?.takeIf { it.isJsonArray }?.asJsonArray ?: throw JsRefused("$PUBLISH(id, name, events): events is a list")
        if (list.size() > CalendarEvent.MAX_EVENTS) throw JsRefused("$PUBLISH: at most ${CalendarEvent.MAX_EVENTS} events")
        val ids = HashSet<String>()
        val events = list.mapIndexed { i, e -> event(e, "events[$i]").also { if (!ids.add(it.id)) throw JsRefused("$PUBLISH: events[$i].id ${it.id} twice") } }
        return PublishCall(spec.id, name, events)
    }

    /** One event as `calendar.events` gives them: id, title, start, end, allDay, location, reminders, todo. */
    fun event(e: JsonElement, at: String): CalendarEvent {
        if (!e.isJsonObject) throw JsRefused("$PUBLISH: $at is an event {id, title, start, end}")
        val o = e.asJsonObject
        fun text(k: String, max: Int): String? = o.get(k)?.takeIf { !it.isJsonNull }?.let {
            if (!it.isJsonPrimitive) throw JsRefused("$PUBLISH: $at.$k is a text")
            it.asString.take(max)
        }
        fun time(k: String): Long? = o.get(k)?.takeIf { !it.isJsonNull }?.let {
            val d = runCatching { it.asDouble }.getOrNull()
            if (d == null || d.isNaN() || d < 0) throw JsRefused("$PUBLISH: $at.$k is epoch milliseconds or a Date")
            d.toLong()
        }
        fun flag(k: String): Boolean = o.get(k)?.takeIf { !it.isJsonNull }?.let {
            if (!it.isJsonPrimitive || !it.asJsonPrimitive.isBoolean) throw JsRefused("$PUBLISH: $at.$k is true or false")
            it.asBoolean
        } ?: false
        val id = text("id", ID_MAX)?.trim()?.ifEmpty { null } ?: throw JsRefused("$PUBLISH: $at.id missing")
        val title = text("title", TEXT_MAX)?.trim().orEmpty()
        val start = time("start") ?: throw JsRefused("$PUBLISH: $at.start missing")
        val todo = flag("todo")
        val end = time("end") ?: if (todo) start else throw JsRefused("$PUBLISH: $at.end missing")
        if (end < start) throw JsRefused("$PUBLISH: $at.end before its start")
        val reminders = o.get("reminders")?.takeIf { !it.isJsonNull }?.let { r ->
            if (!r.isJsonArray) throw JsRefused("$PUBLISH: $at.reminders is a list of minutes")
            r.asJsonArray.map { x -> runCatching { x.asInt }.getOrNull()?.takeIf { it in 0..REMINDER_MAX } ?: throw JsRefused("$PUBLISH: $at.reminders: minutes from 0 to $REMINDER_MAX") }
        }.orEmpty()
        return CalendarEvent(id, title, start, if (todo) start else end, flag("allDay"), text("location", TEXT_MAX)?.trim().orEmpty(), reminders.distinct().take(5), todo)
    }
}

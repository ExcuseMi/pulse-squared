package io.github.excusemi.pulsesquared.providers.core

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.Instant

/**
 * `{name}` placeholders: an action's text with the values a trigger carried ("{title} starts" gives "Stand-up starts").
 * A name the fire did not carry stays as it is, so the person sees what is missing. Pure.
 */
object Placeholders {
    private val NAME = Regex("""\{([a-z0-9_]{1,40})\}""")

    fun fill(text: String, values: Map<String, String>): String =
        if (values.isEmpty() || '{' !in text) text else NAME.replace(text) { m -> values[m.groupValues[1]] ?: m.value }

    fun fill(params: Map<String, String>, values: Map<String, String>): Map<String, String> =
        if (values.isEmpty()) params else params.mapValues { (_, v) -> fill(v, values) }
}

/** One fire of a trigger, as kept for Remote help: never its values, only their names. [by]: who fired it. */
data class TriggerFire(val at: Long, val watch: String, val fields: List<String>, val by: String)

/** One refused fire (an undeclared id, a bad field), as kept for Remote help. */
data class TriggerRefusal(val at: Long, val why: String)

/**
 * The triggers of every provider in the app: a fire is a TRIGGER_FIRED event (its
 * trigger and its field names), an App log line, and the last fire per trigger (Remote help). The values travel only in
 * memory, by the event's id, to the bindings it runs ([values]): never in a log, the activity log or the store.
 */
object LiveTriggers {
    /** The values of the last fires, by event id; the oldest go first. */
    private val values = object : LinkedHashMap<String, Map<String, String>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>?) = size > KEEP_VALUES
    }
    private val gson = Gson()
    @Volatile private var store: WatchStore? = null

    fun install(context: Context) {
        if (store == null) store = AppStores.watchStore(context.applicationContext)
    }

    /** The values the fire of event [eventId] carried; empty for any other event. */
    fun values(eventId: String): Map<String, String> = synchronized(values) { values[eventId] }.orEmpty()

    /**
     * Fires trigger [key] for [watch] ("" or null: the watch connected now) with [fields] (already checked). [by]: who
     * fired it, in the App log's words ("Home Assistant", "Calendars"). Null when the chain was too deep.
     */
    fun fire(key: String, watch: String?, fields: Map<String, String>, actor: Actor, by: String, reason: String? = null, causedBy: String? = null): Event? {
        val w = watch?.takeIf { it.isNotBlank() && it != SourceStore.ALL } ?: runCatching { Events.currentWatch() }.getOrDefault("")
        val id = Events.newId()
        if (fields.isNotEmpty()) synchronized(values) { values[id] = fields }
        val names = fields.keys.sorted()
        AppLog.log(LogSource.App, "Triggers: $key fired" + (if (w.isNotBlank()) " [$w]" else "") + " by $by" +
            (if (names.isEmpty()) "" else " (fields: ${names.joinToString()})"))
        val e = Events.emit(EventKind.TRIGGER_FIRED, actor, mapOf(
            TRIGGER to EventField(key),
            FIELDS to EventField(names.joinToString(",")),
        ), watch = w, reason = reason, causedBy = causedBy, id = id)
        if (e == null) synchronized(values) { values.remove(id) }
        record(key) { it.copy(last = TriggerFire(System.currentTimeMillis(), w, names, by)) }
        return e
    }

    /** A fire of [key] was refused ([why]): an App log line and the last refusal (Remote help). */
    fun refused(key: String, why: String, by: String) {
        AppLog.log(LogSource.App, "Triggers: $key refused ($by): $why")
        record(key) { it.copy(refused = TriggerRefusal(System.currentTimeMillis(), why)) }
    }

    /** What is kept per trigger: its last fire and its last refusal. */
    data class Kept(val last: TriggerFire? = null, val refused: TriggerRefusal? = null)

    @Synchronized
    private fun record(key: String, change: (Kept) -> Kept) {
        val s = store ?: return
        runCatching {
            val all = read(s).toMutableMap()
            all[key] = change(all[key] ?: Kept())
            // The newest few only: a trigger that is gone drops out in time.
            val keep = all.entries.sortedByDescending { maxOf(it.value.last?.at ?: 0, it.value.refused?.at ?: 0) }.take(KEEP_KEYS)
            s.put(SourceStore.ALL, KEY, JsonObject().apply { keep.forEach { (k, v) -> add(k, gson.toJsonTree(v)) } }.toString())
        }
    }

    private fun read(s: WatchStore): Map<String, Kept> = runCatching {
        val o = JsonParser.parseString(s.get(SourceStore.ALL, KEY)?.value ?: return emptyMap()).asJsonObject
        o.entrySet().associate { (k, v) -> k to gson.fromJson(v, Kept::class.java) }
    }.getOrDefault(emptyMap())

    /**
     * Remote help's triggers: each declared trigger (its name, provider, fields) and each one fired or refused, with
     * the last fire (when, watch, field names, by) and the last refusal. Never a value.
     */
    fun stateJson(registry: ProviderRegistry = ProviderRegistry.app): JsonObject = JsonObject().apply {
        val kept = store?.let(::read).orEmpty()
        val declared = registry.all.value.flatMap { p -> p.triggers.map { TriggerRef(p, it) } }.associateBy { it.key }
        for (k in (declared.keys + kept.keys).sorted()) add(k, JsonObject().apply {
            declared[k]?.let { r ->
                addProperty("name", r.spec.name)
                addProperty("provider", r.provider.name)
                addProperty("on", r.provider.state == ProviderState.ON)
                if (r.spec.fields.isNotEmpty()) addProperty("fields", r.spec.fields.joinToString())
            } ?: addProperty("declared", false)
            kept[k]?.last?.let { f ->
                add("lastFired", JsonObject().apply {
                    addProperty("at", Instant.ofEpochMilli(f.at).toString())
                    addProperty("watch", f.watch)
                    addProperty("by", f.by)
                    addProperty("fields", f.fields.joinToString())
                })
            } ?: addProperty("lastFired", "never")
            kept[k]?.refused?.let { r -> add("lastRefused", JsonObject().apply { addProperty("at", Instant.ofEpochMilli(r.at).toString()); addProperty("why", r.why) }) }
        })
    }

    const val TRIGGER = "trigger"
    const val FIELDS = "fields"
    const val KEY = "trig.fired"
    const val KEEP_VALUES = 32
    const val KEEP_KEYS = 50
}

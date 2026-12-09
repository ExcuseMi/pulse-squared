package io.github.excusemi.pulsesquared.events

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * The stored event history: newest first, at most [maxPerWatch] events per watch (events without a watch count as
 * one more) and none older than [maxAgeMs]. Kept in one JSON-lines file that survives an app restart; a line that
 * cannot be read (a kind a later version removed) is left out. Android-free.
 */
class EventStore(
    private val file: File?,
    val maxPerWatch: Int = MAX_PER_WATCH,
    val maxAgeMs: Long = MAX_AGE_MS,
) {
    /** [events] (newest first) within the bounds at [now]. */
    fun bound(events: List<Event>, now: Long): List<Event> {
        val counts = HashMap<String, Int>()
        return events.filter { e ->
            now - e.createdAt <= maxAgeMs && (counts.merge(e.watch.orEmpty(), 1, Int::plus) ?: 0) <= maxPerWatch
        }
    }

    fun load(now: Long): List<Event> {
        val f = file ?: return emptyList()
        if (!f.exists()) return emptyList()
        val read = runCatching { f.readLines() }.getOrDefault(emptyList()).mapNotNull { EventJson.read(it) }
        return bound(read.sortedByDescending { it.createdAt }, now)
    }

    /** Writes [events] whole (a temp file renamed over the old one, so a crash leaves the old file). */
    fun save(events: List<Event>) {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.bufferedWriter().use { w -> events.forEach { w.write(EventJson.write(it)); w.write("\n") } }
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    companion object {
        const val MAX_PER_WATCH = 1000
        const val MAX_AGE_MS = 7 * 24 * 3_600_000L
    }
}

/** One event as one line of JSON; absent values are left out (never null or 0). */
object EventJson {
    fun write(e: Event): String = JsonObject().apply {
        addProperty("id", e.id)
        addProperty("kind", e.kind.name)
        add("actor", JsonObject().apply {
            addProperty("type", e.actor.type.name)
            addProperty("id", e.actor.id)
            addProperty("name", e.actor.name)
            e.actor.version?.let { addProperty("version", it) }
            e.actor.pluginKind?.let { addProperty("kind", it.name) }
            if (e.actor.via.isNotEmpty()) add("via", JsonArray().apply { e.actor.via.forEach { add(it) } })
        })
        addProperty("createdAt", e.createdAt)
        addProperty("zone", e.zone)
        e.watch?.let { addProperty("watch", it) }
        e.correlationId?.let { addProperty("correlationId", it) }
        e.causedBy?.let { addProperty("causedBy", it) }
        if (e.depth != 0) addProperty("depth", e.depth)
        e.outcome?.let { o ->
            add("outcome", JsonObject().apply {
                addProperty("status", o.status.name)
                o.code?.let { addProperty("code", it) }
                o.why?.let { addProperty("why", it) }
            })
        }
        e.reason?.let { addProperty("reason", it) }
        if (e.fields.isNotEmpty()) add("fields", JsonObject().apply { e.fields.forEach { (k, f) -> add(k, field(f)) } })
        e.queuedAt?.let { addProperty("queuedAt", it) }
        e.startedAt?.let { addProperty("startedAt", it) }
        e.executedAt?.let { addProperty("executedAt", it) }
        e.receivedAt?.let { addProperty("receivedAt", it) }
        e.watchTime?.let { addProperty("watchTime", it) }
        if (e.contextVersion != 0L) addProperty("contextVersion", e.contextVersion)
    }.toString()

    private fun field(f: EventField) = fieldJson(f)

    /** One field as JSON: its type, value, text and unit. */
    fun fieldJson(f: EventField) = JsonObject().apply {
        when (val v = f.value) {
            is Long -> { addProperty("type", "int"); addProperty("value", v) }
            is Double -> { addProperty("type", "decimal"); addProperty("value", v) }
            is Boolean -> { addProperty("type", "bool"); addProperty("value", v) }
            else -> { addProperty("type", "text"); addProperty("value", v.toString()) }
        }
        f.text?.let { addProperty("text", it) }
        f.unit?.let { addProperty("unit", it) }
    }

    /** The event of [line]; null when it is not one this version knows. */
    fun read(line: String): Event? = runCatching {
        val o = JsonParser.parseString(line).asJsonObject
        val a = o.getAsJsonObject("actor")
        fun JsonObject.str(k: String): String? = get(k)?.takeIf { !it.isJsonNull }?.asString
        fun JsonObject.long(k: String): Long? = get(k)?.takeIf { !it.isJsonNull }?.asLong
        Event(
            id = o.str("id")!!,
            kind = EventKind.valueOf(o.str("kind")!!),
            actor = Actor(
                ActorType.valueOf(a.str("type")!!), a.str("id")!!, a.str("name")!!, a.str("version"),
                a.str("kind")?.let { PluginKind.valueOf(it) }, a.getAsJsonArray("via")?.map { it.asString }.orEmpty(),
            ),
            createdAt = o.long("createdAt")!!,
            zone = o.str("zone")!!,
            watch = o.str("watch"),
            correlationId = o.str("correlationId"),
            causedBy = o.str("causedBy"),
            depth = o.get("depth")?.asInt ?: 0,
            outcome = o.getAsJsonObject("outcome")?.let { Outcome(OutcomeStatus.valueOf(it.str("status")!!), it.str("code"), it.str("why")) },
            reason = o.str("reason"),
            fields = o.getAsJsonObject("fields")?.entrySet()?.associate { (k, v) ->
                k to fieldOf(v.asJsonObject)
            }.orEmpty(),
            queuedAt = o.long("queuedAt"),
            startedAt = o.long("startedAt"),
            executedAt = o.long("executedAt"),
            receivedAt = o.long("receivedAt"),
            watchTime = o.long("watchTime"),
            contextVersion = o.long("contextVersion") ?: 0,
        )
    }.getOrNull()

    /** The field of [f] ([fieldJson]). */
    fun fieldOf(f: JsonObject): EventField {
        fun str(k: String): String? = f.get(k)?.takeIf { !it.isJsonNull }?.asString
        val value: Any = when (str("type")) {
            "int" -> f.get("value").asLong
            "decimal" -> f.get("value").asDouble
            "bool" -> f.get("value").asBoolean
            else -> str("value")!!
        }
        return EventField(value, str("text"), str("unit"))
    }
}

package io.github.excusemi.pulsesquared.events

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import java.io.File

/**
 * The context the event stream builds ([StateNames]): the current [ContextState] and what each of the last [keep]
 * versions changed, so [at] gives the context of an earlier version. Kept in one JSON file (current state and the undo
 * steps), so it survives a restart and the event store's bound. Android-free; the caller serialises the calls.
 */
class ContextStore(private val file: File?, val keep: Int = io.github.excusemi.pulsesquared.plugin.api.PluginHost.CONTEXT_HISTORY) {
    private class Step(val version: Long, val undo: Map<String, StateEntry?>)

    var current: ContextState = ContextState.EMPTY
        private set

    private val steps = ArrayDeque<Step>()

    /** Applies [e] (a state event): the new version; the current version for any other event. */
    fun apply(e: Event): Long {
        if (!e.kind.isState) return current.version
        val version = current.version + 1
        val (next, undo) = StateNames.apply(current, e, version)
        current = next
        steps.addLast(Step(version, undo))
        while (steps.size > keep) steps.removeFirst()
        return version
    }

    /** The context at [version]; null for one older than the kept steps or newer than now. */
    fun at(version: Long): ContextState? {
        if (version > current.version || version < 0) return null
        if (version == current.version) return current
        val oldest = steps.firstOrNull()?.version ?: return null
        if (version < oldest - 1) return null
        val out = LinkedHashMap(current.entries)
        for (s in steps.reversed()) {
            if (s.version <= version) break
            for ((k, old) in s.undo) if (old == null) out.remove(k) else out[k] = old
        }
        return ContextState(version, out)
    }

    /** Forgets everything (tests). */
    fun clear() { current = ContextState.EMPTY; steps.clear() }

    fun load() {
        val f = file ?: return
        if (!f.exists()) return
        runCatching {
            val o = JsonParser.parseString(f.readText()).asJsonObject
            val entries = o.getAsJsonArray("entries").mapNotNull { entry(it.asJsonObject) }
            current = ContextState(o.get("version").asLong, entries.associateBy { it.key })
            steps.clear()
            o.getAsJsonArray("steps")?.forEach { s ->
                val so = s.asJsonObject
                val undo = LinkedHashMap<String, StateEntry?>()
                so.getAsJsonArray("undo").forEach { u ->
                    val uo = u.asJsonObject
                    undo[uo.get("key").asString] = uo.getAsJsonObject("entry")?.let(::entry)
                }
                steps.addLast(Step(so.get("version").asLong, undo))
            }
        }.onFailure { current = ContextState.EMPTY; steps.clear() }
    }

    /** The whole store as text, to [save] off the caller's thread. */
    fun snapshotText(): String = JsonObject().apply {
        addProperty("version", current.version)
        add("entries", JsonArray().apply { current.entries.values.forEach { add(json(it)) } })
        add("steps", JsonArray().apply {
            steps.forEach { s ->
                add(JsonObject().apply {
                    addProperty("version", s.version)
                    add("undo", JsonArray().apply {
                        s.undo.forEach { (k, v) -> add(JsonObject().apply { addProperty("key", k); v?.let { add("entry", json(it)) } }) }
                    })
                })
            }
        })
    }.toString()

    /** Writes [text] (from [snapshotText]) through a temp file, so a crash leaves the old one. */
    fun save(text: String) {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    private fun json(e: StateEntry) = JsonObject().apply {
        addProperty("scope", e.scope.name)
        e.watch?.let { addProperty("watch", it) }
        addProperty("name", e.name)
        add("field", EventJson.fieldJson(e.field))
        addProperty("kind", e.kind.name)
        addProperty("event", e.eventId)
        addProperty("version", e.version)
        addProperty("at", e.at)
        addProperty("actorType", e.actorType.name)
        addProperty("actorId", e.actorId)
        addProperty("group", e.group)
    }

    private fun entry(o: JsonObject): StateEntry? = runCatching {
        StateEntry(
            ContextScope.valueOf(o.get("scope").asString), o.get("watch")?.asString, o.get("name").asString,
            EventJson.fieldOf(o.getAsJsonObject("field")), EventKind.valueOf(o.get("kind").asString), o.get("event").asString,
            o.get("version").asLong, o.get("at").asLong, ActorType.valueOf(o.get("actorType").asString), o.get("actorId").asString,
            o.get("group").asString,
        )
    }.getOrNull()
}

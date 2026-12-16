package io.github.excusemi.pulsesquared.routine.model

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive

/**
 * The routines as JSON: the store's file (`{"v":1,"routines":[...]}`), the export and the setup import use the same
 * shape per routine. An argument is a string (a scalar), an array of strings (enum ids, durations) or an array of
 * reference objects (`{kind, id, label, opts?}`). Pure.
 */
object RoutineJson {
    const val VERSION = 1

    fun encode(list: List<Routine>): String = JsonObject().apply {
        addProperty("v", VERSION)
        add("routines", JsonArray().apply { list.forEach { add(routine(it)) } })
    }.toString()

    /**
     * The routines of [text]; a file of another version, or one that does not read, gives none (no migrations before
     * the first release). A routine without an id or a trigger key is left out, never the others.
     */
    fun decode(text: String?): List<Routine> {
        val o = runCatching { JsonParser.parseString(text ?: return emptyList()).asJsonObject }.getOrNull() ?: return emptyList()
        if (o.get("v")?.takeIf { it.isJsonPrimitive }?.asInt != VERSION) return emptyList()
        return list(o.getAsJsonArray("routines"))
    }

    /** Routines of a JSON array, as the store and the import have them. */
    fun list(arr: JsonArray?): List<Routine> = arr?.mapNotNull { runCatching { routine(it.asJsonObject) }.getOrNull() }.orEmpty().distinctBy { it.id }

    fun routine(r: Routine): JsonObject = JsonObject().apply {
        addProperty("id", r.id)
        r.name?.let { addProperty("name", it) }
        addProperty("on", r.on)
        addProperty("watch", r.watch)
        add("trigger", call(r.trigger))
        if (r.conditions.isNotEmpty()) add("conditions", JsonArray().apply {
            r.conditions.forEach { c -> add(call(c.call).apply { if (c.not) addProperty("not", true) }) }
        })
        r.otherwise?.let { add("otherwise", otherwise(it)) }
        add("steps", JsonArray().apply {
            r.steps.forEach { s -> add(call(s.call).apply { addProperty("id", s.id); if (s.stopOnFail) addProperty("stopOnFail", true) }) }
        })
        r.origin?.let { addProperty("origin", it) }
        if (r.summary.isNotEmpty()) addProperty("summary", r.summary)
    }

    fun routine(o: JsonObject): Routine? {
        val id = o.str("id")?.takeIf { RoutineIds.ID.matches(it) } ?: return null
        val trigger = o.getAsJsonObject("trigger")?.let(::call) ?: return null
        val steps = o.getAsJsonArray("steps")?.mapIndexedNotNull { i, e ->
            val so = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val c = call(so) ?: return@mapIndexedNotNull null
            StepCall(so.str("id")?.takeIf { RoutineIds.ID.matches(it) } ?: "s${i + 1}", c, so.bool("stopOnFail") == true)
        }.orEmpty().distinctBy { it.id }
        return Routine(
            id = id,
            name = o.str("name")?.takeIf { it.isNotBlank() },
            on = o.bool("on") == true,
            watch = o.str("watch")?.takeIf { it.isNotBlank() } ?: Routine.ALL,
            trigger = trigger,
            conditions = o.getAsJsonArray("conditions")?.mapNotNull { e ->
                val co = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                call(co)?.let { ConditionCall(it, co.bool("not") == true) }
            }.orEmpty(),
            otherwise = o.get("otherwise")?.let(::otherwise),
            steps = steps,
            origin = o.str("origin"),
            summary = o.str("summary").orEmpty(),
        )
    }

    fun call(c: Call): JsonObject = JsonObject().apply {
        addProperty("key", c.key)
        if (c.args.isNotEmpty()) add("args", JsonObject().apply { c.args.toSortedMap().forEach { (k, v) -> add(k, arg(v)) } })
    }

    fun call(o: JsonObject): Call? {
        val key = o.str("key")?.trim()?.takeIf { '/' in it } ?: return null
        val args = o.getAsJsonObject("args")?.entrySet()?.mapNotNull { (k, v) -> arg(v)?.let { k to it } }?.toMap().orEmpty()
        return Call(key, args)
    }

    fun arg(a: Arg): JsonElement = when (a) {
        is Arg.Scalar -> JsonPrimitive(a.v)
        is Arg.Ids -> JsonArray().apply { a.v.forEach { add(it) } }
        is Arg.Refs -> JsonArray().apply { a.v.forEach { add(ref(it)) } }
    }

    /** An argument; numbers and switches read as their text. An empty array is an empty enum. */
    fun arg(e: JsonElement): Arg? = when {
        e.isJsonPrimitive -> Arg.Scalar(e.asJsonPrimitive.let { p -> if (p.isNumber) number(p) else p.asString })
        e.isJsonArray -> {
            val a = e.asJsonArray
            if (a.size() > 0 && a.all { it.isJsonObject }) Arg.Refs(a.mapNotNull { ref(it.asJsonObject) })
            else Arg.Ids(a.filter { it.isJsonPrimitive }.map { p -> p.asJsonPrimitive.let { if (it.isNumber) number(it) else it.asString } })
        }
        else -> null
    }

    fun ref(r: Ref): JsonObject = JsonObject().apply {
        addProperty("kind", r.kind)
        addProperty("id", r.id)
        addProperty("label", r.label)
        if (r.opts.isNotEmpty()) add("opts", JsonObject().apply { r.opts.toSortedMap().forEach { (k, v) -> addProperty(k, v) } })
    }

    fun ref(o: JsonObject): Ref? {
        val kind = o.str("kind")?.takeIf { it.isNotBlank() } ?: return null
        val id = o.str("id").orEmpty()
        val label = o.str("label").orEmpty()
        if (id.isBlank() && label.isBlank()) return null
        return Ref(kind, id, label, o.getAsJsonObject("opts")?.entrySet()?.mapNotNull { (k, v) -> if (v.isJsonPrimitive) k to v.asString else null }?.toMap().orEmpty())
    }

    private fun otherwise(o: Otherwise): JsonElement = when (o) {
        Otherwise.Skip -> JsonPrimitive("skip")
        is Otherwise.Wait -> JsonObject().apply { add("wait", o.maxMinutes?.let(::JsonPrimitive) ?: JsonNull.INSTANCE) }
    }

    private fun otherwise(e: JsonElement): Otherwise? = when {
        e.isJsonPrimitive && e.asString == "skip" -> Otherwise.Skip
        e.isJsonPrimitive && e.asString == "wait" -> Otherwise.Wait()
        e.isJsonObject && e.asJsonObject.has("wait") -> Otherwise.Wait(e.asJsonObject.get("wait").takeIf { it.isJsonPrimitive }?.asInt)
        else -> null
    }

    private fun number(p: JsonPrimitive): String = p.asDouble.let { d -> if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString() }
    private fun JsonObject.str(k: String): String? = get(k)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.bool(k: String): Boolean? = get(k)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.let { if (it.isBoolean) it.asBoolean else it.asString == "true" }
}

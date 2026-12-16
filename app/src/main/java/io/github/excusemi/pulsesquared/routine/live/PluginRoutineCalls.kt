package io.github.excusemi.pulsesquared.routine.live

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRoutines
import io.github.excusemi.pulsesquared.routine.engine.Fire
import io.github.excusemi.pulsesquared.routine.engine.Moment
import io.github.excusemi.pulsesquared.routine.engine.RoutineState
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import java.util.concurrent.ConcurrentHashMap

/**
 * A JS plugin's calls for routines ([JsRoutines], checked by the runtime against its manifest) in the app: moments to
 * the planner, fires and ends to the engine (in the order they came), typed facts to [FactValues] (a yes/no one to the
 * fact store through [setBool]), a dynamic param's options to [AppRefs.Options], and the args of the routines that
 * are on for `routines.uses`. [provider]: "js:<id>".
 */
object PluginRoutineCalls {
    fun call(c: Context, provider: String, name: String, json: String, setBool: (String, Boolean?, Long?) -> PluginResult<Unit>): PluginResult<String> {
        val o = JsonParser.parseString(json).asJsonObject
        val trigger = o.get("trigger")?.asString?.let { "$provider/$it" }
        val now = System.currentTimeMillis()
        return when (name) {
            JsRoutines.PUBLISH -> {
                val list = moments(o.getAsJsonArray("list"))
                LiveRoutines.submit(c, "$name $trigger") { LiveRoutines.publish(trigger!!, list) }
                OK
            }
            JsRoutines.FIRE, JsRoutines.UPDATE -> {
                val f = fire(o, now)
                LiveRoutines.submit(c, "$name $trigger") { LiveRoutines.fire(trigger!!, f) }
                OK
            }
            JsRoutines.END -> {
                val key = o.get("key").asString
                LiveRoutines.submit(c, "$name $trigger") { LiveRoutines.end(trigger!!, key) }
                OK
            }
            JsRoutines.FACT -> {
                val id = o.get("id").asString
                val ms = o.get("validMs")?.asLong
                val v = o.get("value")?.takeIf { !it.isJsonNull }?.asJsonPrimitive
                if (o.get("type")?.asString == "bool") setBool(id, v?.asBoolean, ms).let { r -> if (r is PluginResult.Failed) r else OK }
                else {
                    val value: Any? = when (o.get("type")?.asString) {
                        "number" -> v?.asDouble
                        "time" -> v?.asLong
                        else -> v?.asString
                    }
                    if (FactValues.set("$provider/$id", value, ms?.let { now + it })) LiveRoutines.poke("fact $provider/$id")
                    OK
                }
            }
            JsRoutines.OPTIONS -> {
                val list = o.getAsJsonArray("list").map { e -> e.asJsonObject.let { it.get("id").asString to it.get("label").asString } }
                AppRefs.Options.set("$trigger/${o.get("param").asString}", list)
                OK
            }
            JsRoutines.USES -> PluginResult.Ok(uses(RoutineStore.of(c).all.value, trigger.orEmpty()))
            else -> PluginResult.Failed(FailReason.INVALID, "unknown call $name")
        }
    }

    private val OK = PluginResult.Ok("{}")

    fun moments(a: JsonArray?): List<Moment> = a?.map { e ->
        val m = e.asJsonObject
        Moment(m.get("key").asString, m.get("at").asLong, m.get("end")?.asLong, attrs(m), values(m))
    }.orEmpty()

    fun fire(o: JsonObject, now: Long): Fire = Fire(o.get("key").asString, now, attrs(o), values(o), until = o.get("until")?.asLong, watch = o.get("watch")?.asString)

    private fun attrs(o: JsonObject): Map<String, List<String>> =
        o.getAsJsonObject("attrs")?.entrySet()?.associate { (k, v) -> k to v.asJsonArray.map { it.asString } }.orEmpty()

    private fun values(o: JsonObject): Map<String, String> = o.getAsJsonObject("values")?.entrySet()?.associate { (k, v) -> k to v.asString }.orEmpty()

    /** `routines.uses`: the args of each routine that is on with [trigger], a text or a list of ids each. Pure. */
    fun uses(routines: List<Routine>, trigger: String): String = JsonArray().apply {
        routines.filter { it.on && it.trigger.key == trigger }.forEach { r ->
            add(JsonObject().apply {
                r.trigger.args.forEach { (k, a) ->
                    when (a) {
                        is Arg.Scalar -> addProperty(k, a.v)
                        else -> add(k, JsonArray().apply { a.texts.forEach { add(it) } })
                    }
                }
            })
        }
    }.toString()
}

/**
 * The typed facts of plugins (`facts.set` with a number, a text, an option or a time): the conditions that compare
 * them read them here. Kept in the routines' state ([attach]) so they outlast a restart. A yes/no fact is in the
 * FactStore.
 */
object FactValues {
    private data class V(val value: Any, val until: Long?)
    private val all = ConcurrentHashMap<String, V>()
    @Volatile private var state: RoutineState? = null
    private const val PREFIX = "fact:"

    /** Reads the kept facts from [s] and keeps every change there from now on. */
    fun attach(s: RoutineState) {
        state = s
        runCatching {
            s.values(PREFIX).forEach { (k, json) ->
                val o = JsonParser.parseString(json).asJsonObject
                val p = o.get("v").asJsonPrimitive
                val v: Any = when (o.get("t")?.asString) { "n" -> p.asDouble; "l" -> p.asLong; else -> p.asString }
                all[k.removePrefix(PREFIX)] = V(v, o.get("u")?.takeIf { !it.isJsonNull }?.asLong)
            }
        }
    }

    /** Sets [key] ([value] null: not known); true when what a condition sees changed. */
    fun set(key: String, value: Any?, validUntil: Long?): Boolean {
        val before = all[key]
        if (value == null) all.remove(key) else all[key] = V(value, validUntil)
        runCatching {
            state?.putValue(PREFIX + key, value?.let {
                JsonObject().apply {
                    when (it) {
                        is Long -> { addProperty("t", "l"); addProperty("v", it) }
                        is Number -> { addProperty("t", "n"); addProperty("v", it.toDouble()) }
                        else -> { addProperty("t", "s"); addProperty("v", it.toString()) }
                    }
                    validUntil?.let { u -> addProperty("u", u) }
                }.toString()
            })
        }
        return before?.value != value
    }

    fun get(key: String, now: Long = System.currentTimeMillis()): Any? = all[key]?.takeIf { it.until == null || it.until > now }?.value

    /** The facts that are still valid. */
    fun all(now: Long = System.currentTimeMillis()): Map<String, Any?> = all.filterValues { it.until == null || it.until > now }.mapValues { it.value.value }

    /** For tests. */
    fun clear() { all.clear(); state = null }
}

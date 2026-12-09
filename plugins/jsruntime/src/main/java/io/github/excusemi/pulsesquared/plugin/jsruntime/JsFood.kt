package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.api.FoodEntry
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.UserPlugin
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.time.Instant

/** One `food.add`, `food.update` or `food.remove` a JS plugin asked for, checked ([JsFood.parse]). */
data class FoodRequest(val op: String, val id: String?, val entry: FoodEntry?, val plugin: UserPlugin) {
    /** "food add" for a run line: never what was eaten. */
    fun describe(): String = "${JsFood.NAME} $op" + (id?.let { " $it" } ?: "")
}

/** The host's food writes ([io.github.excusemi.pulsesquared.plugin.api.PluginHost.addFood]) as the user plugin [FoodRequest.plugin]. */
fun interface FoodSink {
    suspend fun write(request: FoodRequest, watch: WatchId?): PluginResult<String?>
}

/**
 * `food.add({time, kcal, name, amount, unit, protein, carbs, fat})`, `food.update(id, {...})`, `food.remove(id)` for JS
 * plugins (plugin interface 0.4.27): the app's food entries, which every plugin with `food` under
 * `permissions.history` reads (`history("food")`), the export and Health Connect too. Needs `permissions.food: write`
 * and the person's yes. A plugin changes and removes only its own entries.
 */
object JsFood {
    const val NAME = "food"
    const val ADD = "food.add"
    const val UPDATE = "food.update"
    const val REMOVE = "food.remove"
    val CALLS = setOf(ADD, UPDATE, REMOVE)
    const val PERMISSION = "food:write"
    /** The one value of `permissions.food`. */
    const val WRITE = "write"
    const val MAX_WAITING = 8
    const val PER_MINUTE = 60
    const val PER_HOUR = 600
    private val ID = Regex("[A-Za-z0-9]{1,40}")

    /** [argsJson] of call [name] from the prelude as a request of [plugin], else [JsRefused]; [denied] is the permission check. */
    fun parse(name: String, argsJson: String, plugin: UserPlugin, denied: () -> String?): FoodRequest {
        denied()?.let { throw JsRefused(it) }
        val a = runCatching { JsonParser.parseString(argsJson).asJsonObject }.getOrNull() ?: throw JsRefused("$name: bad arguments")
        val op = name.removePrefix("$NAME.")
        val id = if (name == ADD) null else a.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { ID.matches(it) } ?: throw JsRefused("$name: the id food.add gave")
        val entry = if (name == REMOVE) null else entry(name, a.get("entry")?.takeIf { it.isJsonObject }?.asJsonObject ?: throw JsRefused("$name: an entry {time, kcal, ...}"))
        return FoodRequest(op, id, entry, plugin)
    }

    private val FIELDS = setOf("time", "kcal", "name", "amount", "unit", "protein", "carbs", "fat")

    private fun entry(call: String, o: JsonObject): FoodEntry {
        o.keySet().firstOrNull { it !in FIELDS }?.let { throw JsRefused("$call: unknown field $it (${FIELDS.joinToString()})") }
        fun num(k: String): Double? = o.get(k)?.takeIf { !it.isJsonNull }?.let { v ->
            v.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble?.takeIf { it.isFinite() } ?: throw JsRefused("$call: $k a number")
        }
        fun text(k: String): String? = o.get(k)?.takeIf { !it.isJsonNull }?.let { v ->
            v.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: throw JsRefused("$call: $k a text")
        }
        val time = num("time")?.toLong()?.let(Instant::ofEpochMilli) ?: throw JsRefused("$call: time in epoch milliseconds (Date.now())")
        val kcal = num("kcal") ?: throw JsRefused("$call: kcal")
        return FoodEntry(time, kcal, text("name"), num("amount"), text("unit"), num("protein"), num("carbs"), num("fat"))
    }

    /** The answer to [r] through [sink]: `{id}` for an add, `{}` else; a refusal rejects with the host's reason. */
    suspend fun serve(r: FoodRequest, watch: WatchId?, sink: FoodSink?): Served {
        val s = sink ?: return Served(false, "food: not available", r.describe() + ": not available")
        return when (val res = s.write(r, watch)) {
            is PluginResult.Ok -> Served(true, JsonObject().apply { res.value?.let { addProperty("id", it) } }.toString(), r.describe() + ": done")
            is PluginResult.Failed -> Served(false, "food: ${res.message}", r.describe() + ": ${res.reason}")
        }
    }
}

package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.TriggerSpec
import io.github.excusemi.pulsesquared.plugin.api.WatchId

/**
 * One trigger the person names on the plugin's page ("doorbell", "Doorbell"): Home Assistant fires it by publishing to
 * `<base>/<watch>/trigger/<id>`, and the app offers it in the trigger picker of Automations under the plugin's name.
 */
data class TriggerName(val id: String, val name: String) {
    fun spec(topic: String) = TriggerSpec(id, name, topic)
}

/** The named triggers as kept in the plugin's storage (one JSON list), and their checks. Pure apart from the storage. */
object TriggerNames {
    const val KEY = "triggers.names"
    const val MAX = TriggerSpec.MAX

    fun load(storage: PluginStorage?): List<TriggerName> = parse(storage?.get(KEY))

    fun save(storage: PluginStorage?, list: List<TriggerName>) {
        if (list.isEmpty()) storage?.delete(KEY) else storage?.put(KEY, write(list))
    }

    fun write(list: List<TriggerName>): String = Json.write(list.map { mapOf("id" to it.id, "name" to it.name) })

    fun parse(text: String?): List<TriggerName> {
        val list = text?.let { runCatching { JsonReader.read(it) }.getOrNull() } as? List<*> ?: return emptyList()
        return list.mapNotNull { e ->
            val m = e as? Map<*, *> ?: return@mapNotNull null
            val id = m["id"] as? String ?: return@mapNotNull null
            TriggerName(id, m["name"] as? String ?: id)
        }.filter { TriggerSpec.ID.matches(it.id) }.distinctBy { it.id }.take(MAX)
    }

    /** The key ([HaTexts]) of what is wrong with a new trigger, null when it can be added. */
    fun problem(list: List<TriggerName>, id: String, name: String): String? = when {
        list.size >= MAX -> "triggers_problem_max"
        !TriggerSpec.ID.matches(id.trim()) -> "triggers_problem_id"
        list.any { it.id == id.trim() } -> "triggers_problem_taken"
        name.isBlank() -> "triggers_problem_name"
        else -> null
    }
}

/**
 * The payload of a trigger message: empty (no fields), or a JSON object whose values (texts, numbers, true/false)
 * become the trigger's fields, `{name}` placeholders in the actions. Field names that are not lower case letters,
 * digits and `_` are left out (named in [dropped]); a payload that is not an object gives no fields.
 */
object TriggerPayload {
    data class Parsed(val fields: Map<String, String>, val dropped: List<String> = emptyList(), val notJson: Boolean = false)

    fun parse(payload: String): Parsed {
        val p = payload.trim()
        if (p.isEmpty()) return Parsed(emptyMap())
        val m = runCatching { JsonReader.read(p) }.getOrNull() as? Map<*, *> ?: return Parsed(emptyMap(), notJson = true)
        val fields = LinkedHashMap<String, String>()
        val dropped = mutableListOf<String>()
        m.forEach { (k, v) ->
            val name = k.toString()
            val text = when (v) {
                null -> ""
                is String -> v
                is Double -> if (v % 1.0 == 0.0 && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()
                is Number, is Boolean -> v.toString()
                else -> null
            }
            if (text == null || !TriggerSpec.FIELD.matches(name) || fields.size >= TriggerSpec.MAX_FIELDS) dropped += name else fields[name] = text.take(TriggerSpec.VALUE_MAX)
        }
        return Parsed(fields, dropped)
    }
}

/**
 * The triggers at run time: declared to the app ([PluginHost.declareTriggers]) with their topic as description, and a
 * message on `<base>/<watch>/trigger/<id>` fired ([PluginHost.fireTrigger]) with a log line (the field names, never the
 * values). An id the person did not name is refused by the app, and the log line says to name it on this page.
 */
class HaTriggers(
    private val host: () -> PluginHost?,
    private val base: () -> String,
    private val log: (String) -> Unit,
) {
    @Volatile var names: List<TriggerName> = emptyList()
        private set

    /** Loads the named triggers and declares them (the plugin turned on). */
    fun start(storage: PluginStorage?) {
        names = TriggerNames.load(storage)
        declare()
    }

    /** The topic Home Assistant publishes to for [id] ("pulsesquared/<watch>/trigger/doorbell"). */
    fun topic(id: String) = "${base()}/<watch>/trigger/$id"

    fun declare() { runCatching { host()?.declareTriggers(names.map { it.spec(topic(it.id)) }) } }

    /** The person changed the list: kept and declared. */
    fun setNames(storage: PluginStorage?, list: List<TriggerName>) {
        names = list
        TriggerNames.save(storage, list)
        declare()
        log("triggers: " + list.joinToString { it.id }.ifEmpty { "none" })
    }

    /** A message on [watch]'s trigger topic [id]: fired, or refused with why. The result in words, for the result topic. */
    fun fire(watch: WatchId, id: String, payload: String): PluginResult<Unit> {
        val h = host() ?: return PluginResult.Failed(io.github.excusemi.pulsesquared.plugin.api.FailReason.STOPPED, "the plugin is off")
        val parsed = TriggerPayload.parse(payload)
        val r = runCatching { h.fireTrigger(id, watch, parsed.fields) }.getOrElse { PluginResult.Failed(io.github.excusemi.pulsesquared.plugin.api.FailReason.INTERNAL, "not fired") }
        val extra = buildList {
            if (parsed.fields.isNotEmpty()) add("fields " + parsed.fields.keys.joinToString())
            if (parsed.dropped.isNotEmpty()) add("left out " + parsed.dropped.joinToString())
            if (parsed.notJson) add("payload is not a JSON object, no fields")
        }.joinToString("; ")
        when (r) {
            is PluginResult.Ok -> log("MQTT: trigger $id fired" + if (extra.isEmpty()) "" else " ($extra)")
            is PluginResult.Failed -> log("MQTT: trigger $id refused: ${r.message}" +
                if (names.none { it.id == id }) " (name it under Triggers on the Home Assistant page)" else "")
        }
        return r
    }
}

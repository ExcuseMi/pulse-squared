package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.plugin.api.TriggerSpec

/**
 * A JS plugin's triggers (plugin interface 0.4.21): manifest.yaml `provides.triggers` and `triggers.fire(id, fields,
 * {watch})`. The app runs the person's bindings on it. Pure: the checks; the runner hands what passes to the host
 * ([JsSourceCalls.fireTrigger]).
 */
object JsTriggers {
    const val FIRE = "triggers.fire"

    /** A checked `triggers.fire`: the trigger, its fields (text values) and the watch (null: the connected one). */
    data class FireCall(val id: String, val fields: Map<String, String>, val watch: String?)

    /**
     * `triggers.fire` of [m]: refused for an undeclared id, fields that are not an object of names to texts, numbers or
     * true/false, a field the trigger does not declare (when it declares some), or too many.
     */
    fun fire(m: Manifest, argsJson: String): FireCall {
        val a = runCatching { Gson().fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: JsonObject()
        val id = a.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (m.providedTriggers.isEmpty()) throw JsRefused("$FIRE: trigger $id is not declared (manifest.yaml provides.triggers)")
        val spec = m.providedTriggers.firstOrNull { it.id == id } ?: throw JsRefused("$FIRE: id is one of ${m.providedTriggers.joinToString { it.id }}")
        val f = a.get("fields")?.takeIf { !it.isJsonNull }
        if (f != null && !f.isJsonObject) throw JsRefused("$FIRE(id, fields): fields is an object {name: value}")
        val fields = f?.asJsonObject?.entrySet().orEmpty().associate { (k, v) ->
            if (!TriggerSpec.FIELD.matches(k)) throw JsRefused("$FIRE: field name $k is lower case letters, digits and _")
            if (spec.fields.isNotEmpty() && k !in spec.fields) throw JsRefused("$FIRE: field $k is not declared (one of ${spec.fields.joinToString()})")
            if (!v.isJsonNull && !v.isJsonPrimitive) throw JsRefused("$FIRE: field $k is a text, a number or true/false")
            k to (if (v.isJsonNull) "" else v.asString).take(TriggerSpec.VALUE_MAX)
        }
        if (fields.size > TriggerSpec.MAX_FIELDS) throw JsRefused("$FIRE: at most ${TriggerSpec.MAX_FIELDS} fields")
        val watch = a.get("watch")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.ifEmpty { null }
        return FireCall(spec.id, fields, watch)
    }
}

package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.plugin.api.ContentSlots

/**
 * A JS plugin's watch content (plugin interface 0.4.22): manifest.yaml `provides.content` and `content.set(slot, value,
 * {watch})`. The app writes only while the plugin owns the slot (the person picks it on the Watch tab, On the watch);
 * it logs every write, wait and refusal. Pure: the checks.
 */
object JsContent {
    const val SET = "content.set"
    const val VALUE_MAX = 80
    /** `content.set` without a watch and none seen yet. */
    const val NO_WATCH = "no watch"

    /** A checked `content.set`: the slot ("FACE", "WORLD_CITY:2"), its value and the watch (null: the plugin's last). */
    data class SetCall(val slot: String, val value: String, val watch: String?)

    /** `content.set` of [m]: refused for a slot kind `provides.content` does not declare, a bad number or an empty value. */
    fun set(m: Manifest, argsJson: String): SetCall {
        val a = runCatching { Gson().fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: JsonObject()
        val slot = a.get("slot")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.uppercase().orEmpty()
        val kind = ContentSlots.kind(slot)
        val declared = m.content.flatMap { it.slots }.toSet()
        if (declared.isEmpty()) throw JsRefused("$SET: slot $slot is not declared (manifest.yaml provides.content)")
        if (kind !in declared) throw JsRefused("$SET: slot is one of ${declared.joinToString()}")
        if (kind in ContentSlots.NUMBERED) {
            val n = slot.substringAfter(':', "").toIntOrNull()
            if (n == null || n < 1) throw JsRefused("$SET: $kind takes its number, $kind:1")
        } else if (':' in slot) throw JsRefused("$SET: $kind has no number")
        val value = a.get("value")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.take(VALUE_MAX).orEmpty()
        if (value.isEmpty()) throw JsRefused("$SET(slot, value): a value")
        val watch = a.get("watch")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.ifEmpty { null }
        return SetCall(slot, value, watch)
    }
}

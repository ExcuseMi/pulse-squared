package io.github.excusemi.pulsesquared.providers.builtin.automations

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.TriggerKind as k

/**
 * The fields of "Set watch settings": the settings and their values in one JSON object ([F_SETTINGS], catalog id to
 * the value as kept by [io.github.excusemi.pulsesquared.routines.SettingValue]). Pure.
 */
object SettingsStep {
    const val F_SETTINGS = "settings"

    /** The settings of [params] in their order, each with its value ("" while none is picked). */
    fun values(params: Map<String, String>): Map<String, String> {
        val text = params[F_SETTINGS] ?: return emptyMap()
        return runCatching { JsonParser.parseString(text).asJsonObject.entrySet().associateTo(LinkedHashMap()) { (k, v) -> k to (if (v.isJsonNull) "" else v.asString) } }
            .getOrNull().orEmpty()
    }

    /**
     * The trigger that sets it otherwise, for "Add the routine that sets it otherwise": arrived and left (home, a
     * place), fell asleep and woke up, connected and disconnected, a condition yes and no. Null where there is none.
     */
    fun opposite(t: io.github.excusemi.pulsesquared.providers.core.Trigger): io.github.excusemi.pulsesquared.providers.core.Trigger? {
        val other = when (t.kind) {
            k.HOME_ENTERED -> k.HOME_LEFT
            k.HOME_LEFT -> k.HOME_ENTERED
            k.AREA_ENTERED -> k.AREA_LEFT
            k.AREA_LEFT -> k.AREA_ENTERED
            k.FELL_ASLEEP -> k.WOKE_UP
            k.WOKE_UP -> k.FELL_ASLEEP
            k.WATCH_CONNECTED -> k.WATCH_DISCONNECTED
            k.WATCH_DISCONNECTED -> k.WATCH_CONNECTED
            k.FACT_TRUE -> k.FACT_FALSE
            k.FACT_FALSE -> k.FACT_TRUE
            else -> return null
        }
        return t.copy(kind = other)
    }

    /** [step] with [values] as its settings. */
    fun with(step: ActionStep, values: Map<String, String>): ActionStep = step.copy(
        params = step.params +
            (F_SETTINGS to JsonObject().apply { values.forEach { (k, v) -> addProperty(k, v) } }.toString()))
}

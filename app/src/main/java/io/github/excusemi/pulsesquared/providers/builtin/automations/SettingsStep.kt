package io.github.excusemi.pulsesquared.providers.builtin.automations

import com.google.gson.JsonParser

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
}

package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.RequestContext

/**
 * Why a command was sent, from its payload: an automation may wrap a setting's value as JSON
 * `{"value": "Tide", "reason": "User went outside", "caused_by": "<event id>"}` (a plain value stays as it was), and
 * give `reason` and `caused_by` in a notify or refresh JSON (top level or in `data`). No reason gives none, never "null".
 */
object CommandPayload {
    /** A setting payload: the value as the plain payload would have it, and why. */
    data class Setting(val value: String, val context: RequestContext)

    fun setting(payload: String): Setting {
        val json = obj(payload) ?: return Setting(payload, RequestContext())
        val v = json["value"]
        if (!json.containsKey("value") || v is Map<*, *> || v is List<*>) return Setting(payload, RequestContext())
        return Setting(Values.format(v).orEmpty(), context(json))
    }

    /** The reason and cause of a notify or refresh payload; none for plain text. */
    fun context(payload: String): RequestContext = obj(payload)?.let(::context) ?: RequestContext()

    private fun context(json: Map<String, Any?>): RequestContext {
        val data = json["data"] as? Map<*, *>
        fun field(name: String): String? = sequenceOf(json[name], data?.get(name))
            .mapNotNull { (it as? String)?.trim()?.takeIf { v -> v.isNotEmpty() } }.firstOrNull()
        return RequestContext(reason = field("reason"), causedBy = field("caused_by"))
    }

    private fun obj(payload: String): Map<String, Any?>? = payload.trim().takeIf { it.startsWith("{") }?.let(JsonReader::obj)
}

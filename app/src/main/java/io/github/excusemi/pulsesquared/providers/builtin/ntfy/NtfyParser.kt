package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Reads ntfy's JSON lines (https://docs.ntfy.sh/subscribe/api/). Pure. */
object NtfyParser {
    const val DEFAULT_PRIORITY = 3

    /** The lines of a poll or stream body; [bad] counts lines that are not an ntfy event (blank lines are not counted). */
    data class Parsed(val events: List<NtfyEvent>, val bad: Int)

    fun parse(body: String): Parsed {
        var bad = 0
        val events = body.lineSequence().filter { it.isNotBlank() }.mapNotNull { line -> line(line).also { if (it == null) bad++ } }.toList()
        return Parsed(events, bad)
    }

    /** One line, or null when it is not a JSON object with an id and an event. */
    fun line(text: String): NtfyEvent? {
        val o = runCatching { JsonParser.parseString(text) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val event = o.str("event") ?: return null
        return NtfyEvent(
            id = id,
            time = o.long("time") ?: 0L,
            event = event,
            topic = o.str("topic"),
            title = o.str("title"),
            message = o.str("message"),
            priority = (o.long("priority")?.toInt() ?: DEFAULT_PRIORITY).let { if (it in 1..5) it else DEFAULT_PRIORITY },
            tags = o.get("tags")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.prim() }?.filter { it.isNotBlank() }.orEmpty(),
            click = o.str("click")?.takeIf { it.isNotBlank() },
            expires = o.long("expires"),
        )
    }

    /** ntfy's error body, else just the HTTP status. */
    fun error(http: Int, body: String): NtfyError {
        val o = runCatching { JsonParser.parseString(body) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
        return NtfyError(http, o?.long("code")?.toInt(), o?.str("error"))
    }

    private fun JsonElement.prim(): String? = takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.str(name: String): String? = get(name)?.prim()
    private fun JsonObject.long(name: String): Long? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.let { p -> if (p.isNumber) p.asLong else p.asString.toLongOrNull() }
}

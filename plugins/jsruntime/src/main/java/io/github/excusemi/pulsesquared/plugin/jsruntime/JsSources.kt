package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonObject

/** What `sources.*` reaches of the app: the host's source calls for this plugin ([JsRuntimePlugin] gives them). */
interface JsSourceCalls {
    /** `sources.skipped(source, reason)`: the plugin's own filter skipped a message; [watch] null for every watch. */
    fun skipped(source: String, watch: String?, reason: String)

    /** `sources.setup(source, watch?)` as JSON (`{on, remindOn, wait, fields}`), null for an unknown source or no watch. */
    fun setup(source: String, watch: String?): String?

    /** `conditions.set` (checked, [JsProvides]): null when the app took it, else why not. */
    fun setCondition(id: String, value: Boolean?, validForMs: Long?): String? = "this app has no conditions for plugins"

    /** `calendars.publish` (checked, [JsProvides]): null when the app took it, else why not. */
    fun publishCalendar(id: String, name: String, events: List<io.github.excusemi.pulsesquared.plugin.api.CalendarEvent>): String? = "this app has no calendars from plugins"

    /** `content.set` (checked, [JsContent]): null when the app took it (it logs how the write ended), else why not. */
    fun setContent(slot: String, value: String, watch: String?): String? = "this app has no watch content for plugins"
    /** `triggers.fire` (checked, [JsTriggers]): null when the app took it, else why not. */
    fun fireTrigger(id: String, watch: String?, fields: Map<String, String>): String? = "this app has no triggers for plugins"
}

/**
 * A JS plugin's notification sources (`provides.sources` in manifest.yaml, plugin interface 0.4.18): `watch.notify`
 * with `{source, key, deadline}`, `sources.skipped` and `sources.setup`. Every message goes through the person's
 * settings of its source in the app.
 */
object JsSources {
    const val SKIPPED = "sources.skipped"
    const val SETUP = "sources.setup"
    const val REASON_MAX = 80
    const val KEY_MAX = 200

    /** The source of a call ([argsJson] `{source, ...}`), checked against [m]'s sources, and the other arguments. */
    fun args(m: Manifest, argsJson: String): Pair<String, JsonObject> {
        val a = runCatching { Gson().fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: JsonObject()
        val source = a.get("source")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        check(m, source, "sources")
        return source to a
    }

    /** Refuses [source] when [m] does not declare it ([what]: the call, for the message). */
    fun check(m: Manifest, source: String, what: String) {
        if (m.sources.isEmpty()) throw JsRefused("$what: source $source is not declared (manifest.yaml provides.sources)")
        if (m.sources.none { it.id == source }) throw JsRefused("$what: source is one of ${m.sources.joinToString { it.id }}")
    }
}

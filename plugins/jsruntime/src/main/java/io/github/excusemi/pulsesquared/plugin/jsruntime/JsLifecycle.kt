package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson

/**
 * The plugin's own life (plugin interface 0.4.28), events every JS plugin may listen to without a permission (nothing
 * personal): [STARTED] once per instance each time it starts (turned on, installed or updated, the app started, its
 * watches changed), [SETTINGS_CHANGED] once per instance the change is for when the person changes one of its
 * settings (`fields.key`; a per-watch one: `watch` is that watch and only its instance gets it). Neither carries a value.
 */
object JsLifecycle {
    const val STARTED = "PLUGIN_STARTED"
    const val SETTINGS_CHANGED = "SETTINGS_CHANGED"
    const val SINCE = "0.4.28"

    val KINDS: Set<String> = setOf(STARTED, SETTINGS_CHANGED)

    private val gson = Gson()

    /** The event of [kind] as the handlers get it, about [watch] (an instance's watch, a per-watch setting's). */
    fun eventJson(kind: String, time: Long, watch: String?, fields: Map<String, Any> = emptyMap()): String = gson.toJson(
        buildMap {
            put("id", "$kind-$time")
            put("kind", kind)
            put("family", "APP")
            put("actor", mapOf("type" to "APP", "id" to "app", "name" to "App"))
            put("fields", fields)
            put("time", time)
            watch?.let { put("watch", it) }
        },
    )
}

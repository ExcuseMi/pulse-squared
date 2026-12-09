package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson

/** One message a plugin sent (`emit`), checked: [name] and its [dataJson]. Delivered by the runtime after the call. */
data class PlannedEmit(val name: String, val dataJson: String)

/**
 * Plugin-to-plugin messages: `emit(name, data)` sends, `on("plugin:<name>", fn)` receives. A name is global (any plugin may
 * listen to it), declared by the sender under `permissions.emits` and by each receiver under `permissions.listens`.
 */
object JsMessages {
    const val NAME = "emit"
    const val EMIT_PREFIX = "emit:"
    const val LISTEN_PREFIX = "listen:"
    /** The kind `on()` takes for a message: `plugin:<name>`. */
    const val KIND_PREFIX = "plugin:"
    const val MAX_NAME = 64
    const val MAX_DATA_BYTES = 8 * 1024
    /** A message handled this deep in a chain of messages is the last; one more is dropped. */
    const val MAX_DEPTH = 5
    const val PER_MINUTE = 30
    val NAME_RULE = Regex("[a-z][a-z0-9_.]*")

    fun validName(name: String): Boolean = name.length <= MAX_NAME && NAME_RULE.matches(name)

    fun kind(name: String): String = KIND_PREFIX + name

    /** The event a listener's handler gets: `{kind: "plugin:<name>", name, from, data, time}`. */
    fun eventJson(name: String, from: String, dataJson: String, time: Long): String {
        val g = Gson()
        return """{"kind":${g.toJson(kind(name))},"name":${g.toJson(name)},"from":${g.toJson(from)},"data":$dataJson,"time":$time}"""
    }
}

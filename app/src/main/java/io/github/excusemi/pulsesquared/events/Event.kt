package io.github.excusemi.pulsesquared.events

// The kind table, families, roles and actor types are the plugin interface's (plugin-api ActivityLog.kt): one table.
typealias EventFamily = io.github.excusemi.pulsesquared.plugin.api.EventFamily
typealias EventRole = io.github.excusemi.pulsesquared.plugin.api.EventRole
typealias EventKind = io.github.excusemi.pulsesquared.plugin.api.EventKind
typealias ActorType = io.github.excusemi.pulsesquared.plugin.api.ActorType
typealias PluginKind = io.github.excusemi.pulsesquared.plugin.api.PluginKind
typealias OutcomeStatus = io.github.excusemi.pulsesquared.plugin.api.OutcomeStatus

/**
 * The actor of an event. [id]: the watch's key, a plugin's stable id (never its display name), "app", "user" or
 * "phone". [name] is for display (for the app, the part of it: "App", "Health", "Workouts"). [via]: the way the
 * request came, outermost last (a plugin's MQTT command, a script through its plugin); empty when direct.
 */
data class Actor(
    val type: ActorType,
    val id: String,
    val name: String,
    val version: String? = null,
    val pluginKind: PluginKind? = null,
    val via: List<String> = emptyList(),
) {
    companion object {
        fun app(part: String = "App") = Actor(ActorType.APP, "app", part)
        /** A While routine of the app, by its name (Activity files it under Changing by itself). */
        fun routine(name: String) = Actor(ActorType.APP, ROUTINE, name)
        fun user() = Actor(ActorType.USER, "user", "You")
        fun phone() = Actor(ActorType.PHONE, "phone", "Phone")
        fun watch(key: String) = Actor(ActorType.WATCH, key, "Watch")
        fun plugin(id: String, name: String, version: String?, kind: PluginKind = PluginKind.OFFICIAL) =
            Actor(ActorType.PLUGIN, id, name, version, kind)

        const val ROUTINE = "routine"
    }
}

/** How a request ended: [code] is a stable reason code (FailReason name), [why] the reason in words. */
data class Outcome(val status: OutcomeStatus, val code: String? = null, val why: String? = null)

/**
 * A typed value: a whole number (Long), a decimal (Double), a text or a yes/no; [text] how it reads ("Long" for a
 * light duration of 2), [unit] where it has one ("steps").
 */
data class EventField(val value: Any, val text: String? = null, val unit: String? = null) {
    init {
        require(value is Long || value is Double || value is String || value is Boolean) { "a field is a Long, Double, String or Boolean" }
    }

    companion object {
        /** [v] as a field: whole numbers as Long, other numbers as Double; null for null or another type. */
        fun of(v: Any?, text: String? = null, unit: String? = null): EventField? = when (v) {
            null -> null
            is Int, is Long, is Short, is Byte -> EventField((v as Number).toLong(), text, unit)
            is Number -> v.toDouble().let { d ->
                if (d == Math.floor(d) && !d.isInfinite() && kotlin.math.abs(d) < 1e15) EventField(d.toLong(), text, unit) else EventField(d, text, unit)
            }
            is String, is Boolean -> EventField(v, text, unit)
            is Enum<*> -> EventField(v.name, text, unit)
            // A list or a map (slots, stages): its JSON as text.
            is Collection<*>, is Map<*, *> -> EventField(com.google.gson.Gson().toJson(v), text, unit)
            else -> null
        }
    }
}

/**
 * One event. Times are epoch millis: [createdAt] when it was made (a request: when it was asked), and where they
 * apply [queuedAt] / [startedAt] / [executedAt] (a request in the app's write queue: queued, taken, carried out on the
 * watch) and, for a watch event, [receivedAt] and the watch's own [watchTime]. A missing time is null, never 0.
 * A request and its results share [correlationId] (the request's id); a reaction names the event it reacts to in
 * [causedBy], and [depth] counts that chain. [reason] is the asker's free text. The words shown are rendered from the
 * event ([io.github.excusemi.pulsesquared.log.EventText]); they are not stored.
 */
data class Event(
    val id: String,
    val kind: EventKind,
    val actor: Actor,
    val createdAt: Long,
    val zone: String,
    val watch: String? = null,
    val correlationId: String? = null,
    val causedBy: String? = null,
    val depth: Int = 0,
    val outcome: Outcome? = null,
    val reason: String? = null,
    val fields: Map<String, EventField> = emptyMap(),
    val queuedAt: Long? = null,
    val startedAt: Long? = null,
    val executedAt: Long? = null,
    val receivedAt: Long? = null,
    val watchTime: Long? = null,
    /** The context version ([ContextStore]) this event was made at: a state event's own. */
    val contextVersion: Long = 0,
) {
    val family: EventFamily get() = kind.family
}

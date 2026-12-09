package io.github.excusemi.pulsesquared.events

import io.github.excusemi.pulsesquared.plugin.api.ContextScope

/**
 * One piece of state: [name] in [scope] (and [watch]), its latest [field], and the event that set it. [group] is the
 * state it belongs to ([StateNames.group]): an event of a whole state replaces every entry of its group.
 */
data class StateEntry(
    val scope: ContextScope,
    val watch: String?,
    val name: String,
    val field: EventField,
    val kind: EventKind,
    val eventId: String,
    val version: Long,
    val at: Long,
    val actorType: ActorType,
    val actorId: String,
    val group: String,
) {
    val key: String get() = StateNames.key(scope, watch, name)
}

/** The context at [version]: every state's latest entry, by [StateEntry.key]. */
data class ContextState(val version: Long, val entries: Map<String, StateEntry>) {
    companion object {
        val EMPTY = ContextState(0, emptyMap())
    }
}

/**
 * How a state event becomes context entries. A watch's state goes under its watch, the phone's (family PHONE) under
 * the phone, the rest under the app. Names: a value key as it is, a setting `setting.<key>`, a watch's connection
 * `connected`, what it is `info.<field>` (also its picked model), where it was last seen `last_seen.<field>`, a
 * plugin's `plugin.<id>.<field>`, an area `area.<name>`, a pair of facts its state (`driving`, `home`, `sleep`: yes on
 * STARTED / ENTERED) and its fields under it; any other `<state>.<field>` (`dnd.mode`, `locale.region`). Values and
 * settings are partial (an event names the ones that changed); every other event says its whole state, so a field it
 * leaves out is gone. Pure.
 */
object StateNames {
    /** Fields that say how an event came about, not state ([io.github.excusemi.pulsesquared.log.EventText.CHANGE], NOT_SHOWN). */
    val META: Set<String> = setOf(io.github.excusemi.pulsesquared.log.EventText.CHANGE, io.github.excusemi.pulsesquared.log.EventText.NOT_SHOWN)

    private val PARTIAL = setOf(EventKind.WATCH_VALUES_CHANGED, EventKind.WATCH_SETTING_CHANGED)
    private val PAIRS = mapOf("_STARTED" to true, "_STOPPED" to false, "_ENTERED" to true, "_LEFT" to false, "_ENDED" to false)
    private val AREAS = setOf(EventKind.AREA_ENTERED, EventKind.AREA_LEFT)
    private const val AREA_FIELD = "area"
    private const val INSIDE_FIELD = "inside"

    fun key(scope: ContextScope, watch: String?, name: String): String = "${scope.name}|${watch.orEmpty()}|$name"

    fun scopeOf(e: Event): ContextScope = when {
        e.watch != null -> ContextScope.WATCH
        e.family == EventFamily.PHONE -> ContextScope.PHONE
        else -> ContextScope.APP
    }

    fun isPartial(kind: EventKind): Boolean = kind in PARTIAL

    /** The group of [e]'s state: what a whole event replaces. */
    fun group(e: Event): String = when {
        e.kind in AREAS -> "AREA|${area(e)}"
        e.actor.type == ActorType.PLUGIN -> "${e.kind.state}|${e.actor.id}"
        else -> e.kind.state.orEmpty()
    }

    /** The entries [e] says, at [version]; none for an event that is not a state event. */
    fun entriesOf(e: Event, version: Long): List<StateEntry> {
        val state = e.kind.state ?: return emptyList()
        val scope = scopeOf(e)
        val group = group(e)
        fun entry(name: String, f: EventField) = StateEntry(scope, e.watch, name, f, e.kind, e.id, version, e.createdAt, e.actor.type, e.actor.id, group)
        val fields = e.fields.filterKeys { it !in META }
        val pair = PAIRS.entries.firstOrNull { e.kind.name.endsWith(it.key) }?.value
        return when {
            e.kind == EventKind.WATCH_VALUES_CHANGED || e.kind == EventKind.WATCH_CONNECTION_CHANGED -> fields.map { (k, f) -> entry(k, f) }
            e.kind == EventKind.WATCH_SETTING_CHANGED -> fields.map { (k, f) -> entry(io.github.excusemi.pulsesquared.plugin.api.ContextNames.setting(k), f) }
            e.kind == EventKind.WATCH_INFO_CHANGED || e.kind == EventKind.WATCH_MODEL_CHANGED -> fields.map { (k, f) -> entry("info.$k", f) }
            e.kind == EventKind.WATCH_LAST_SEEN_CHANGED -> fields.map { (k, f) -> entry("last_seen.$k", f) }
            e.actor.type == ActorType.PLUGIN -> fields.map { (k, f) -> entry("plugin.${e.actor.id}.$k", f) }
            pair != null && e.kind in AREAS -> {
                val root = "area.${area(e)}"
                listOf(entry(root, EventField(pair))) + fields.filterKeys { it != AREA_FIELD && it != INSIDE_FIELD }.map { (k, f) -> entry("$root.$k", f) }
            }
            pair != null -> {
                val root = state.lowercase()
                listOf(entry(root, EventField(pair))) + fields.map { (k, f) -> entry("$root.$k", f) }
            }
            else -> {
                val root = state.removeSuffix("_CHANGED").lowercase()
                fields.map { (k, f) -> entry("$root.$k", f) }
            }
        }
    }

    private fun area(e: Event): String = e.fields[AREA_FIELD]?.value?.toString().orEmpty()

    /**
     * [state] after [e] at [version]: a whole state replaces its group, a partial one sets the names it has. The second
     * part is what it took away or changed (each key with the entry it had, null for none), to undo it.
     */
    fun apply(state: ContextState, e: Event, version: Long): Pair<ContextState, Map<String, StateEntry?>> {
        val new = entriesOf(e, version)
        val out = LinkedHashMap(state.entries)
        val undo = LinkedHashMap<String, StateEntry?>()
        if (!isPartial(e.kind)) {
            val scope = scopeOf(e)
            val group = group(e)
            state.entries.values.filter { it.scope == scope && it.watch == e.watch && it.group == group }.forEach { old ->
                undo[old.key] = old
                out.remove(old.key)
            }
        }
        for (n in new) {
            if (n.key !in undo) undo[n.key] = state.entries[n.key]
            out[n.key] = n
        }
        return ContextState(version, out) to undo
    }

    /** The context of [events] (oldest first) from nothing: what the store must equal. */
    fun replay(events: List<Event>): ContextState {
        var s = ContextState.EMPTY
        for (e in events) if (e.kind.isState) s = apply(s, e, s.version + 1).first
        return s
    }

    /**
     * Does [state] already say what [kind] with [fields] would say for [watch] (and the actor for a plugin's)? A whole
     * state must be the same entries, a partial one each of its names. Field texts and units count too.
     */
    fun says(state: ContextState, kind: EventKind, actor: Actor, fields: Map<String, EventField>, watch: String?): Boolean {
        val probe = Event("", kind, actor, 0, "", watch = watch, fields = fields)
        val wanted = entriesOf(probe, 0)
        if (isPartial(kind)) return wanted.all { w -> state.entries[w.key]?.field == w.field }
        val scope = scopeOf(probe)
        val group = group(probe)
        val have = state.entries.values.filter { it.scope == scope && it.watch == watch && it.group == group }
        // A pair's two kinds share a group: the same name with the other kind is a change.
        return have.size == wanted.size && wanted.all { w -> state.entries[w.key]?.let { it.field == w.field && it.kind == kind } == true }
    }
}

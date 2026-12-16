package io.github.excusemi.pulsesquared.ui.activity

import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventFamily
import io.github.excusemi.pulsesquared.events.EventKind

/**
 * The Activity page's filter chips, in order: few, so the page stays simple. What the app changes by itself counts as
 * Routines; plugins and connections show under All (and under their own item from a page's "Last:" line).
 * [APP_LOG] shows the App log in place of the list (only in a build with the support tools).
 */
enum class ActivityKind(val key: String) {
    WATCH("watch"),
    NOTIFICATIONS("notifications"),
    ROUTINES("routines"),
    APP_LOG("log");

    companion object {
        fun of(key: String?): ActivityKind? = entries.firstOrNull { it.key == key }
    }
}

/**
 * What Activity shows: one kind (null: all but the App log), or one item ([item]: "plugin:<plugin id>"), which wins
 * over the kind. A page's "Last:" line opens Activity with its item.
 */
data class ActivityFilter(val kind: ActivityKind? = null, val item: String? = null) {
    fun keeps(e: ActivityEntry): Boolean = item?.let { e.item == it } ?: (if (kind == null) e.kind != ActivityKind.APP_LOG else e.kind == kind)

    companion object {
        fun plugin(id: String) = ActivityFilter(null, pluginItem(id))
        fun pluginItem(id: String) = "plugin:$id"
    }
}

/** One thing that happened: an event. */
sealed class ActivityEntry {
    abstract val at: Long
    /** Its chip; null: only All shows it (the phone's own facts, the app's settings). */
    abstract val kind: ActivityKind?
    abstract val item: String?
    /** The item's name for its chip ("Rain ahead"); null: none. */
    abstract val itemName: String?

    data class Happened(val event: Event, override val kind: ActivityKind?, override val item: String? = null, override val itemName: String? = null) : ActivityEntry() {
        override val at get() = event.createdAt
    }

    /** A routine ran: [title] the routine's name or sentence, [line] how it ended; a tap opens the why page of [run]. */
    data class RoutineRan(val run: String, val routine: String, override val at: Long, val title: String, val line: String) : ActivityEntry() {
        override val kind get() = ActivityKind.ROUTINES
        override val item get() = routineItem(routine)
        override val itemName get() = title
    }

    companion object {
        fun routineItem(id: String) = "routine:$id"
    }
}

/** Everything that happened in one list, newest first, and what each entry is. Pure. */
object ActivityFeed {
    /** The actors of what the app changes by itself (the old Automatic group): under Routines. */
    val CHANGING_ACTORS = setOf(
        io.github.excusemi.pulsesquared.conditions.WhenRunner.ACTOR, io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.ACTOR_NAME, io.github.excusemi.pulsesquared.hrsensor.HrSensor.ACTOR,
    )
    const val ROUTINE_REASON = "Automations:"
    val NOTIFICATION_KINDS = setOf(
        EventKind.WATCH_NOTIFICATION_REQUESTED, EventKind.WATCH_NOTIFICATION_DONE, EventKind.WATCH_NOTIFICATION_FAILED,
        EventKind.NOTIFICATION_RECEIVED, EventKind.PHONE_NOTIFICATION_RECEIVED,
    )

    /** The chip an event belongs to; null for one only All shows (the phone's own facts, the app's settings, plugins). */
    fun kindOf(e: Event): ActivityKind? {
        val a = e.actor
        if (a.type == ActorType.PLUGIN) return null
        if (e.reason == io.github.excusemi.pulsesquared.conditions.WhenRunner.REASON || (a.type == ActorType.APP && (a.name in CHANGING_ACTORS || a.id == io.github.excusemi.pulsesquared.events.Actor.ROUTINE))) return ActivityKind.ROUTINES
        if (e.reason?.startsWith(ROUTINE_REASON) == true || e.kind == EventKind.TRIGGER_FIRED || (a.type == ActorType.APP && a.name == "Automations")) return ActivityKind.ROUTINES
        if (e.kind in NOTIFICATION_KINDS) return ActivityKind.NOTIFICATIONS
        if (e.family == EventFamily.WATCH || e.kind.name.startsWith("WATCH_")) return ActivityKind.WATCH
        return null
    }

    /** [e] as an entry: its chip, and for a plugin's event the plugin as its item. */
    fun entry(e: Event): ActivityEntry.Happened {
        val plugin = e.actor.takeIf { it.type == ActorType.PLUGIN }
        return ActivityEntry.Happened(e, kindOf(e), plugin?.let { ActivityFilter.pluginItem(it.id) }, plugin?.name)
    }

    /** The whole list: [events] (of the watch, with words) and the routines' [runs], newest first. */
    fun build(events: List<Event>, runs: List<ActivityEntry.RoutineRan> = emptyList()): List<ActivityEntry> =
        (events.map(::entry) + runs).sortedByDescending { it.at }

    /** The newest entry [filter] keeps; null: none yet (the "Last:" line). */
    fun last(all: List<ActivityEntry>, filter: ActivityFilter): ActivityEntry? = all.filter(filter::keeps).maxByOrNull { it.at }
}

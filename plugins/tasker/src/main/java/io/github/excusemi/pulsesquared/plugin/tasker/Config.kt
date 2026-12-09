package io.github.excusemi.pulsesquared.plugin.tasker

import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.WatchId

/** A text of [TaskerTexts] by key, with its placeholders. */
typealias Words = (String, Map<String, Any?>) -> String

private val english: Words = { k, a -> TaskerTexts.english(k, a) }

/** Which watch a configuration is about. */
sealed interface WatchChoice {
    /** The watch connected now (or, for an action, the one connected last). */
    data object Connected : WatchChoice

    data class Specific(val id: WatchId, val name: String) : WatchChoice

    /** "connected watch" or the watch's name, worded by [tr]. */
    fun label(tr: Words = english): String = when (this) {
        Connected -> tr("blurb.connected_watch", emptyMap())
        is Specific -> name
    }
}

/** An event or state a Tasker profile can wait for. [threshold] names the number the person gives, null for none. */
enum class EventKind(val id: String, val label: String, val threshold: String? = null, val isState: Boolean = false) {
    BUTTON("button", "Watch button pressed"),
    CONNECTED("connected", "Watch connected", isState = true),
    DISCONNECTED("disconnected", "Watch disconnected"),
    STEP_GOAL("step_goal", "Step goal reached", isState = true),
    HR_ABOVE("hr_above", "Heart rate above", "bpm", isState = true),
    HR_BELOW("hr_below", "Heart rate below", "bpm", isState = true),
    WORKOUT("workout", "Workout stored"),
    BATTERY_BELOW("battery_below", "Watch battery below", "%", isState = true),
    HEALTH_READ("health_read", "Health read done");

    companion object {
        fun of(id: String?): EventKind? = entries.firstOrNull { it.id == id }

        /** The key of [kind]'s name in [TaskerTexts]: "event.button"; [EventKind.label] is its English. */
        fun key(kind: EventKind): String = "event." + kind.id
        val states: List<EventKind> get() = entries.filter { it.isState }
    }
}

/** Config bundle keys (strings only, so every host keeps them). */
object Keys {
    const val MODE = "gs.mode"
    const val KIND = "gs.kind"
    const val WATCH = "gs.watch"
    const val WATCH_NAME = "gs.watch_name"
    const val THRESHOLD = "gs.threshold"
    const val ACTION = "gs.action"
    const val TITLE = "gs.title"
    const val TEXT = "gs.text"
    const val APP = "gs.app"
    const val TYPE = "gs.type"
    const val SETTING = "gs.setting"
    const val VALUE = "gs.value"
    const val TRIGGER = "gs.trigger"
    const val TRIGGER_NAME = "gs.trigger_name"
    const val FIELDS = "gs.fields"
    const val CONNECTED = "connected"
    const val MODE_EVENT = "event"
    const val MODE_STATE = "state"
}

private fun watchToMap(w: WatchChoice): Map<String, String> = when (w) {
    WatchChoice.Connected -> mapOf(Keys.WATCH to Keys.CONNECTED)
    is WatchChoice.Specific -> mapOf(Keys.WATCH to w.id.key, Keys.WATCH_NAME to w.name)
}

private fun watchFromMap(m: Map<String, String>): WatchChoice? = when (val w = m[Keys.WATCH]) {
    null -> null
    Keys.CONNECTED -> WatchChoice.Connected
    else -> WatchChoice.Specific(WatchId(w), m[Keys.WATCH_NAME] ?: w)
}

/** One event or state configuration of a Tasker profile. */
data class EventConfig(val kind: EventKind, val watch: WatchChoice, val threshold: Long? = null, val state: Boolean = false) {
    fun toMap(): Map<String, String> = buildMap {
        put(Keys.MODE, if (state) Keys.MODE_STATE else Keys.MODE_EVENT)
        put(Keys.KIND, kind.id)
        putAll(watchToMap(watch))
        threshold?.let { put(Keys.THRESHOLD, it.toString()) }
    }

    /** The line the host shows: "Heart rate above 120 bpm, connected watch", worded by [tr]. */
    fun blurb(tr: Words = english): String {
        val t = if (kind.threshold != null && threshold != null) " $threshold ${kind.threshold}" else ""
        return tr("blurb.event", mapOf("event" to tr(EventKind.key(kind), emptyMap()), "threshold" to t, "watch" to watch.label(tr)))
    }

    companion object {
        fun fromMap(m: Map<String, String>): EventConfig? {
            val kind = EventKind.of(m[Keys.KIND]) ?: return null
            val watch = watchFromMap(m) ?: return null
            val threshold = m[Keys.THRESHOLD]?.toLongOrNull()
            if (kind.threshold != null && threshold == null) return null
            return EventConfig(kind, watch, threshold, m[Keys.MODE] == Keys.MODE_STATE)
        }
    }
}

/** What an action does. */
enum class ActionKind(val id: String, val label: String) {
    NOTIFY("notify", "Send a notification"),
    SETTING("setting", "Change a watch setting"),
    ALARM("alarm", "Set an alarm or timer"),
    READ("read", "Read the watch values now"),
    /** Fires one of the app's triggers (plugin interface 0.4.21): its bindings run. */
    TRIGGER("trigger", "Fire a Pulse Squared trigger");

    companion object {
        fun of(id: String?): ActionKind? = entries.firstOrNull { it.id == id }

        /** The key of [kind]'s name in [TaskerTexts]: "action.notify"; [ActionKind.label] is its English. */
        fun key(kind: ActionKind): String = "action." + kind.id
    }
}

/** One action configuration of a Tasker task. Text fields may hold Tasker variables, filled in by the host. */
data class ActionConfig(
    val kind: ActionKind,
    val watch: WatchChoice,
    val title: String = "",
    val text: String = "",
    val app: String = "Tasker",
    val type: NotificationKind = NotificationKind.GENERIC,
    val setting: String = "",
    val value: String = "",
    /** [ActionKind.TRIGGER]: the trigger's id, its name in the app, and its fields ("name=value" per line). */
    val trigger: String = "",
    val triggerName: String = "",
    val fields: String = "",
) {
    fun toMap(): Map<String, String> = buildMap {
        put(Keys.ACTION, kind.id)
        putAll(watchToMap(watch))
        when (kind) {
            ActionKind.NOTIFY -> {
                put(Keys.TITLE, title); put(Keys.TEXT, text); put(Keys.APP, app); put(Keys.TYPE, type.name)
                put(Protocol.BUNDLE_VARIABLE_REPLACE_KEYS, "${Keys.TITLE} ${Keys.TEXT} ${Keys.APP}")
            }
            ActionKind.SETTING, ActionKind.ALARM -> {
                put(Keys.SETTING, setting); put(Keys.VALUE, value)
                put(Protocol.BUNDLE_VARIABLE_REPLACE_KEYS, Keys.VALUE)
            }
            ActionKind.READ -> Unit
            ActionKind.TRIGGER -> {
                put(Keys.TRIGGER, trigger); put(Keys.TRIGGER_NAME, triggerName); put(Keys.FIELDS, fields)
                put(Protocol.BUNDLE_VARIABLE_REPLACE_KEYS, Keys.FIELDS)
            }
        }
    }

    /** The line the host shows: "Notify connected watch: Door", worded by [tr]. */
    fun blurb(settingLabel: String = setting, tr: Words = english): String = when (kind) {
        ActionKind.NOTIFY -> tr("blurb.notify", mapOf("watch" to watch.label(tr), "title" to title))
        ActionKind.SETTING, ActionKind.ALARM -> tr("blurb.set", mapOf("setting" to settingLabel, "value" to value, "watch" to watch.label(tr)))
        ActionKind.READ -> tr("blurb.read", mapOf("watch" to watch.label(tr)))
        ActionKind.TRIGGER -> tr("blurb.trigger", mapOf("name" to triggerName.ifBlank { trigger }))
    }

    companion object {
        fun fromMap(m: Map<String, String>): ActionConfig? {
            val kind = ActionKind.of(m[Keys.ACTION]) ?: return null
            val watch = watchFromMap(m) ?: return null
            return ActionConfig(
                kind, watch,
                title = m[Keys.TITLE].orEmpty(),
                text = m[Keys.TEXT].orEmpty(),
                app = m[Keys.APP] ?: "Tasker",
                type = NotificationKind.entries.firstOrNull { it.name == m[Keys.TYPE] } ?: NotificationKind.GENERIC,
                setting = m[Keys.SETTING].orEmpty(),
                value = m[Keys.VALUE].orEmpty(),
                trigger = m[Keys.TRIGGER].orEmpty(),
                triggerName = m[Keys.TRIGGER_NAME].orEmpty(),
                fields = m[Keys.FIELDS].orEmpty(),
            )
        }
    }
}

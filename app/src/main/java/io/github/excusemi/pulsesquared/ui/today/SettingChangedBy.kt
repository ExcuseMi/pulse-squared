package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.EventText

/**
 * Who made the last change of a watch setting, and when: [who], the actor's display [name] (a plugin's, an app part's
 * such as "Wake-up" or "Remote help"), [atMs] and its [zone]; [pluginOff] when the plugin that made it is off now.
 */
data class SettingChangedBy(val who: Who, val name: String, val atMs: Long, val zone: String, val pluginOff: Boolean = false) {
    enum class Who { WATCH, YOU, APP, PLUGIN }

    companion object {
        /** A write without its request's id: its request is at most this much older than the change. */
        const val REQUEST_WINDOW_MS = 10 * 60_000L

        /**
         * The last change of setting [key] on [watch] that left [value], from the kept [events] (newest first, as
         * [io.github.excusemi.pulsesquared.events.Events.events]): changed on the watch, or written for the actor of
         * its request. Null when the newest change of [key] is not to [value], was first seen (who set it is not
         * known), its request is no longer kept, or there is none (older than the store keeps). [isOn]: a plugin
         * runs now. Pure.
         */
        fun of(events: List<Event>, watch: String, key: String, value: Any?, isOn: (String) -> Boolean = { true }): SettingChangedBy? {
            if (watch.isBlank() || value == null) return null
            val change = events.firstOrNull { it.kind == EventKind.WATCH_SETTING_CHANGED && it.watch == watch && key in it.fields } ?: return null
            if (change.fields[key]?.value?.toString() != value.toString()) return null
            return when (change.fields[EventText.CHANGE]?.value ?: EventText.Change.WATCH.name) {
                EventText.Change.WATCH.name -> SettingChangedBy(Who.WATCH, change.actor.name, change.createdAt, change.zone)
                EventText.Change.WRITE.name -> {
                    val request = change.causedBy?.let { id -> events.firstOrNull { it.id == id } }
                        ?: events.firstOrNull {
                            it.kind == EventKind.WATCH_SETTING_CHANGE_REQUESTED && (it.watch == null || it.watch == watch) &&
                                it.fields[key]?.value?.toString() == value.toString() &&
                                it.createdAt <= change.createdAt && change.createdAt - it.createdAt <= REQUEST_WINDOW_MS
                        }
                        ?: return null
                    if (request.kind != EventKind.WATCH_SETTING_CHANGE_REQUESTED) return null
                    val a = request.actor
                    val who = when (a.type) {
                        ActorType.USER -> Who.YOU
                        ActorType.PLUGIN -> Who.PLUGIN
                        ActorType.WATCH -> Who.WATCH
                        else -> Who.APP
                    }
                    SettingChangedBy(who, a.name, change.createdAt, change.zone, pluginOff = who == Who.PLUGIN && !isOn(a.id))
                }
                else -> null
            }
        }
    }
}

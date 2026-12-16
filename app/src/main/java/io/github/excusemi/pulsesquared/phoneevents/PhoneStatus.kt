package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind

/** What the Phone card shows: the latest state of each source, null where nothing is known (the source is off). */
data class PhoneStatus(
    val driving: Boolean? = null,
    val activity: String? = null,
    val asleep: Boolean? = null,
    val atHome: Boolean? = null,
    val areas: List<String> = emptyList(),
    val dnd: String? = null,
    val charging: Boolean? = null,
    val battery: Int? = null,
) {
    companion object {
        /**
         * From the kept events (newest first): the latest of each state. A state whose last event is older than the
         * kept events (Home after a long day at home) is read from [context], which keeps every state's latest.
         */
        fun of(events: List<Event>, context: io.github.excusemi.pulsesquared.events.ContextState? = null): PhoneStatus {
            fun value(name: String) = context?.entries?.get(io.github.excusemi.pulsesquared.events.StateNames.key(
                io.github.excusemi.pulsesquared.plugin.api.ContextScope.PHONE, null, name))?.field?.value
            fun kept(name: String) = value(name) as? Boolean
            return fromEvents(events).let { s ->
                s.copy(driving = s.driving ?: kept("driving"), asleep = s.asleep ?: kept("sleep"), atHome = s.atHome ?: kept("home"),
                    dnd = s.dnd ?: value("dnd.${PhoneEventKinds.MODE}") as? String)
            }
        }

        private fun fromEvents(events: List<Event>): PhoneStatus {
            val phone = events.filter { it.actor.type == ActorType.PHONE }
            fun latest(vararg kinds: EventKind) = phone.firstOrNull { it.kind in kinds }
            val inside = LinkedHashMap<String, Boolean>()
            phone.filter { it.kind == EventKind.AREA_ENTERED || it.kind == EventKind.AREA_LEFT }.forEach { e ->
                (e.fields[PhoneEventKinds.AREA]?.value as? String)?.let { inside.putIfAbsent(it, e.kind == EventKind.AREA_ENTERED) }
            }
            return PhoneStatus(
                driving = latest(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED)?.let { it.kind == EventKind.DRIVING_STARTED },
                activity = latest(EventKind.PHONE_ACTIVITY_CHANGED)?.fields?.get(PhoneEventKinds.ACTIVITY)?.value as? String,
                asleep = latest(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED)?.let { it.kind == EventKind.SLEEP_STARTED },
                atHome = latest(EventKind.HOME_ENTERED, EventKind.HOME_LEFT)?.let { it.kind == EventKind.HOME_ENTERED },
                areas = inside.filterValues { it }.keys.sorted(),
                dnd = latest(EventKind.DND_CHANGED)?.fields?.get(PhoneEventKinds.MODE)?.value as? String,
                charging = latest(EventKind.CHARGING_CHANGED)?.fields?.get(PhoneEventKinds.CHARGING)?.value as? Boolean,
                battery = (latest(EventKind.PHONE_BATTERY_CHANGED)?.fields?.get(PhoneEventKinds.LEVEL)?.value as? Number)?.toInt(),
            )
        }
    }
}

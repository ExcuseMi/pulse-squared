package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.ContextState
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.phoneevents.PhoneStatus
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import java.time.LocalDateTime

/** Which phone sources (App settings > Phone events) are on: a fact of a source that is off is unknown. */
data class SourcesOn(val sleep: Boolean = false, val driving: Boolean = false, val places: Boolean = false, val dnd: Boolean = false)

/**
 * The snapshot from the phone's facts as the app keeps them. Pure: the live source ([LiveConditions]) reads the
 * stores and the events, this maps them. A source that is off, or one that said nothing yet, gives an unknown fact.
 */
object ConditionsFacts {
    /**
     * [events]: the kept events, newest first; [places]: home and the areas; [dark] and [worn] as worked out by auto
     * light (null: not known). [context]: every state's latest ([io.github.excusemi.pulsesquared.events.Events.context]),
     * for a state whose last event left the kept history (a long weekend at home): it stays known.
     */
    fun snapshot(
        time: LocalDateTime, free: FreeDays?, on: SourcesOn, events: List<Event>, places: List<Place>,
        dark: Boolean? = null, worn: Boolean? = null, context: ContextState? = null,
    ): ConditionsSnapshot {
        val status = PhoneStatus.of(events, context)
        return ConditionsSnapshot(
            time = time,
            freeDay = free?.let { FreeKind.of(time, it) },
            asleep = if (on.sleep) status.asleep else null,
            driving = if (on.driving) status.driving else null,
            areas = if (on.places) areas(events, places, context) else null,
            dark = dark,
            dnd = if (on.dnd) status.dnd?.let { it != "ALL" } else null,
            worn = worn,
        )
    }

    /**
     * The ids of the places the phone is in: home by its own events, an area by the events with its name. Null (an
     * unknown location, never away) when no place has an event yet; a place without one counts as not entered. A place
     * whose last event left the kept history is read from [context] (its kept state, `home` or `area.<name>`).
     */
    fun areas(events: List<Event>, places: List<Place>, context: ContextState? = null): Set<String>? {
        if (places.isEmpty()) return null
        val phone = events.filter { it.actor.type == ActorType.PHONE }
        val known = places.mapNotNull { p -> (inside(phone, p) ?: kept(context, p))?.let { p.id to it } }
        if (known.isEmpty()) return null
        return known.filter { it.second }.map { it.first }.toSet()
    }

    /** [p]'s state as the context keeps it; null when it has none. */
    private fun kept(context: ContextState?, p: Place): Boolean? =
        io.github.excusemi.pulsesquared.phoneevents.PhoneFacts.kept(context, if (p.id == PhonePlaces.HOME_ID) "home" else "area.${p.name}")

    private fun inside(phone: List<Event>, p: Place): Boolean? = if (p.id == PhonePlaces.HOME_ID) {
        phone.firstOrNull { it.kind == EventKind.HOME_ENTERED || it.kind == EventKind.HOME_LEFT }?.let { it.kind == EventKind.HOME_ENTERED }
    } else {
        phone.firstOrNull { (it.kind == EventKind.AREA_ENTERED || it.kind == EventKind.AREA_LEFT) && it.fields[PhoneEventKinds.AREA]?.value == p.name }
            ?.let { it.kind == EventKind.AREA_ENTERED }
    }

    /**
     * The snapshot for a JS plugin (`context().phone`): as [ConditionsSnapshot.toJson], with the areas by their names
     * (the ids are the app's own), and without the areas and away unless it may read the location ([location]).
     */
    fun forPlugins(s: ConditionsSnapshot, places: List<Place>, location: Boolean): Map<String, Any?> {
        val out = LinkedHashMap(s.toJson())
        if (location) out["areas"] = s.areas?.map { id -> places.firstOrNull { it.id == id }?.name ?: id }?.sorted()
        else { out.remove("areas"); out.remove("away") }
        return out
    }
}

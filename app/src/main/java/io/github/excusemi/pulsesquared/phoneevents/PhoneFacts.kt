package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugins.PluginActivityLog

/** The phone sources' event kinds: their field names and what a plugin must declare to see them. */
object PhoneEventKinds {
    const val ACTIVITY = "activity"
    const val VIA = "via"
    const val AT_HOME = "at_home"
    const val AREA = "area"
    const val INSIDE = "inside"
    /** On a drive's stop: the place whose arrival ended it (an area's name, or home's id). */
    const val ARRIVED = "arrived"
    /** On a drive's stop: that place's id. */
    const val ARRIVED_ID = "arrived_id"
    const val DND = "dnd"
    const val MODE = "mode"
    const val CHARGING = "charging"
    const val PLUG = "plug"
    const val LEVEL = "level"
    const val CONFIDENCE = "confidence"
    const val BASIS = "basis"
    const val HEART_RATE = "heart_rate"
    const val ASLEEP_FROM = "asleep_from"
    const val ASLEEP_UNTIL = "asleep_until"
    const val MINUTES = "minutes"
    const val UNTIL = "until"

    /** Besides [DataUse.ACTIVITY_LOG]: a plugin without it sees none of these events. */
    val NEEDS: Map<EventKind, DataUse> = mapOf(
        EventKind.DRIVING_STARTED to DataUse.PHONE_STATE,
        EventKind.DRIVING_STOPPED to DataUse.PHONE_STATE,
        EventKind.PHONE_ACTIVITY_CHANGED to DataUse.PHONE_STATE,
        EventKind.DND_CHANGED to DataUse.PHONE_STATE,
        EventKind.HOLIDAY_STARTED to DataUse.PHONE_STATE,
        EventKind.HOLIDAY_ENDED to DataUse.PHONE_STATE,
        EventKind.SLEEP_STARTED to DataUse.PHONE_STATE,
        EventKind.SLEEP_STOPPED to DataUse.PHONE_STATE,
        EventKind.HOME_ENTERED to DataUse.PHONE_LOCATION,
        EventKind.HOME_LEFT to DataUse.PHONE_LOCATION,
        EventKind.AREA_ENTERED to DataUse.PHONE_LOCATION,
        EventKind.AREA_LEFT to DataUse.PHONE_LOCATION,
        EventKind.CHARGING_CHANGED to DataUse.PHONE_BATTERY,
        EventKind.PHONE_BATTERY_CHANGED to DataUse.PHONE_BATTERY,
    )

    /**
     * Fields that are data of their own: the watch's heart rate on a sleep event needs [DataUse.HEART_RATE] too, the
     * place a drive ended at needs [DataUse.PHONE_LOCATION].
     */
    val FIELD_USES: Map<String, DataUse> = mapOf(HEART_RATE to DataUse.HEART_RATE, ARRIVED to DataUse.PHONE_LOCATION, ARRIVED_ID to DataUse.PHONE_LOCATION)
}

/**
 * Puts a phone fact on the event stream: actor PHONE, no watch. [post] skips a fact that says what the latest of its
 * state already says (a geofence that fires "inside" again after a restart). Android-free.
 */
object PhoneFacts {
    fun latest(kind: EventKind, area: String? = null): Event? {
        val probe = Event("", kind, Actor.phone(), 0, "", fields = area?.let { mapOf(PhoneEventKinds.AREA to EventField(it)) } ?: emptyMap())
        val key = PluginActivityLog.stateKey(probe)
        return Events.events.value.firstOrNull { it.kind.isState && it.actor.type == probe.actor.type && PluginActivityLog.stateKey(it) == key }
    }

    /**
     * Whether the phone is known to be inside Home ([home]) or the area [area]: its latest kept event, else the kept
     * context (a state whose event is older than the kept events, across restarts); null when neither knows.
     */
    fun inside(home: Boolean, area: String?): Boolean? {
        val event = if (home) latest(EventKind.HOME_ENTERED) else area?.let { latest(EventKind.AREA_ENTERED, it) }
        if (event != null) return event.kind == EventKind.HOME_ENTERED || event.kind == EventKind.AREA_ENTERED
        return kept(Events.context.value, placeName(home, area) ?: return null)
    }

    /** Whether the phone is driving: the latest drive event, else the kept context (a drive older than the kept events). */
    fun driving(): Boolean? =
        latest(EventKind.DRIVING_STARTED)?.let { it.kind == EventKind.DRIVING_STARTED } ?: kept(Events.context.value, "driving")

    /** The context's name of Home ([home]) or the area [area]: "home", "area.<name>". */
    fun placeName(home: Boolean, area: String?): String? = if (home) "home" else area?.let { "area.$it" }

    /** The phone's yes/no state [name] in [context] ("home", "driving", "area.<name>"); null: not kept. */
    fun kept(context: io.github.excusemi.pulsesquared.events.ContextState?, name: String): Boolean? =
        context?.entries?.get(io.github.excusemi.pulsesquared.events.StateNames.key(
            io.github.excusemi.pulsesquared.plugin.api.ContextScope.PHONE, null, name))?.field?.value as? Boolean

    /** Emits [kind] unless the latest event of its state is the same kind with the same fields; true when emitted. */
    fun post(kind: EventKind, fields: Map<String, EventField>): Boolean {
        val last = latest(kind, fields[PhoneEventKinds.AREA]?.value as? String)
        if (last != null && last.kind == kind && last.fields == fields) return false
        val emitted = Events.emit(kind, Actor.phone(), fields, watch = "") != null
        if (emitted && (kind == EventKind.HOME_ENTERED || kind == EventKind.HOME_LEFT)) runCatching { onPlace(PhonePlaces.HOME_ID, true, kind == EventKind.HOME_ENTERED) }
        if (emitted && (kind == EventKind.AREA_ENTERED || kind == EventKind.AREA_LEFT)) (fields[PhoneEventKinds.AREA]?.value as? String)?.let { area ->
            runCatching { onPlace(area, false, kind == EventKind.AREA_ENTERED) }
        }
        return emitted
    }

    /** The reason on a place's leave or entry that an edit made, not a move: no routine fires on it ([io.github.excusemi.pulsesquared.providers.core.Trigger.matches]). */
    const val PLACE_EDITED = "place edited"

    /**
     * The places went from [before] to [after]: a place the phone is known inside that was removed is left, one that was
     * renamed is left under its old name and entered under the new one, with [PLACE_EDITED] as the reason. Nobody
     * moved: the driving detector is not told, and no routine fires.
     */
    fun placesEdited(before: List<Place>, after: List<Place>) {
        for (old in before) {
            val now = after.firstOrNull { it.id == old.id }
            if (now != null && now.name == old.name) continue
            val home = old.id == PhonePlaces.HOME_ID
            if (home && now != null) continue
            if (inside(home, if (home) null else old.name) != true) continue
            PhoneSignals.place(old, false).let { (k, f) -> Events.emit(k, Actor.phone(), f, watch = "", reason = PLACE_EDITED) }
            if (now != null) PhoneSignals.place(now, true).let { (k, f) -> Events.emit(k, Actor.phone(), f, watch = "", reason = PLACE_EDITED) }
        }
    }

    /** Home (true, [PhonePlaces.HOME_ID]) or an area entered or left: the driving detector hears it ([DrivingDetector.onPlace]). Set by the runtime. */
    @Volatile var onPlace: (place: String, home: Boolean, inside: Boolean) -> Unit = { _, _, _ -> }
}

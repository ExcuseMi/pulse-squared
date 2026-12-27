package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.Fire

/**
 * The app's events as routine triggers: a connection, the watch button, a place, sleep, the wake-up alarm, a health
 * signal or a provider's trigger, a fact that turned. Pure: [places] finds an area's id by its name, [values] the
 * values a TRIGGER_FIRED carried, [home] what home is called.
 */
object RoutineEvents {
    const val CONNECTED = "connected"

    fun of(e: Event, places: (String) -> String?, values: (String) -> Map<String, String> = { emptyMap() }, home: String? = null): Pair<String, Fire>? {
        fun field(n: String) = e.fields[n]?.value
        val at = e.createdAt
        val w = e.watch?.takeIf { it.isNotBlank() }
        fun fire(trigger: String, key: String, attrs: Map<String, List<String>> = emptyMap(), v: Map<String, String> = emptyMap(), watch: String? = null) =
            trigger to Fire(key, at, attrs, v, watch = watch, causedBy = e.id)
        // A place removed or renamed while inside: its leave and entry are no arrival or departure.
        if (e.reason == io.github.excusemi.pulsesquared.phoneevents.PhoneFacts.PLACE_EDITED) return null
        return when (e.kind) {
            EventKind.WATCH_CONNECTION_CHANGED -> when (field(CONNECTED)) {
                true -> fire(B.CONNECTED, "link:$w:$at", watch = w)
                false -> fire(B.DISCONNECTED, "unlink:$w:$at", watch = w)
                else -> null
            }
            EventKind.WATCH_BUTTON_PRESSED -> fire(B.BUTTON, "button:$w:$at", watch = w)
            EventKind.HOME_ENTERED -> fire(B.ARRIVED, "home:$at", mapOf(B.PLACES to listOf(B.HOME)), listOfNotNull(home?.let { "place" to it }).toMap())
            EventKind.HOME_LEFT -> fire(B.LEFT, "home:$at", mapOf(B.PLACES to listOf(B.HOME)), listOfNotNull(home?.let { "place" to it }).toMap())
            EventKind.AREA_ENTERED, EventKind.AREA_LEFT -> {
                val name = field(io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.AREA) as? String ?: return null
                val id = places(name) ?: return null
                fire(if (e.kind == EventKind.AREA_ENTERED) B.ARRIVED else B.LEFT, "$id:$at", mapOf(B.PLACES to listOf(id)), mapOf("place" to name))
            }
            EventKind.SLEEP_STARTED -> fire(B.FELL_ASLEEP, "sleep:$at")
            EventKind.SLEEP_STOPPED -> fire(B.WOKE_UP, "wake:$at")
            EventKind.WAKEUP_ALARM_STOPPED -> fire(B.ALARM_STOPPED, "alarm:$at", watch = w)
            EventKind.AWAKE_CHECK_CONFIRMED -> fire(B.AWAKE_OK, "awake:$at", watch = w)
            EventKind.AWAKE_CHECK_MISSED -> fire(B.AWAKE_MISSED, "awake:$at", watch = w)
            EventKind.TRIGGER_FIRED -> {
                val key = field(io.github.excusemi.pulsesquared.providers.core.LiveTriggers.TRIGGER) as? String ?: return null
                val sleepLeft = io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.PREFIX
                if (key.startsWith(sleepLeft)) fire(B.SLEEP_LEFT, "left:$at", mapOf(B.MINUTES to listOf(key.removePrefix(sleepLeft))), values(e.id))
                else fire(key, "$key:$at", v = values(e.id), watch = w)
            }
            EventKind.CONDITION_CHANGED -> {
                val key = field("key") as? String ?: return null
                val value = field("value")
                // A real turn only: not the same value again after a stale gap or an app start.
                if (value != "yes" && value != "no" || field("said_before") == value) return null
                val to = if (value == "yes") B.ON else B.OFF
                fire(B.FACT, "fact:$key:$at", mapOf(B.FACT_PARAM to listOf(key), B.TO to listOf(to)))
            }
            else -> null
        }
    }
}

package io.github.excusemi.pulsesquared.phoneevents

import android.app.NotificationManager
import android.os.BatteryManager
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Driving from two signals, Android Auto connected and activity recognition's in-a-vehicle: started on the first,
 * stopped only when both have been off for [stopAfterMs] (a red light or a short loss of the car link is no stop).
 * While the phone is at home ([atHome]) neither starts a drive: the car's Bluetooth link alone (someone else drove the
 * car off) made Android say "in a vehicle" while the phone lay still at home. The drive starts when the
 * phone leaves home with a signal still on ([onHome]). Each start says which signals decided it.
 * Another activity entered (still, walking, running, cycling) is out of the vehicle, as Android's own vehicle exit.
 * A new process (each update restarts the app) takes the drive from the kept events ([wasDriving]): a drive that was on
 * stays on, as in a vehicle, until an activity says otherwise (Android repeats the current one when the app registers
 * again), so its stop is never lost with the old process. An in-a-vehicle that happened before the last stop
 * ([lastStopAt]) is Android repeating an old one and starts nothing.
 * Arriving at home or one of the person's areas ends a drive at once ([onPlace]): the signals that are still on (the car
 * link, in a vehicle not yet left) start no drive there. A new drive starts once the phone leaves that place with a
 * signal on, or on an in-a-vehicle that is newer than the arrival; leaving any other place with a signal on starts it
 * too (an area around home: the drive out of home leaves home inside it). The hold is the place's (by its id, so a
 * rename keeps it) and ends when the place is removed, Home and areas are turned off ([placeKept]) or after
 * [PARK_MAX_MS]. The arrival is kept on its stop event, so a new process holds it too ([lastArrival]); one past
 * [PARK_MAX_MS] is not restored, so its end is said once, not again after every start.
 * The stop window runs on the wall clock: the in-app timer stands still while the phone sleeps in a pocket, so a phone
 * alarm ([wake]) wakes it at the window's end ([checkStop]), and any signal after the end ends the drive first.
 * The drive ends only [resumeGraceMs] after the stop window: activity recognition can say walking in slow traffic for
 * a little over the window, then in a vehicle again; a signal in that grace is the same drive (no stop, no start, so
 * no face or routine flips twice).
 */
class DrivingDetector(
    private val scope: CoroutineScope,
    private val stopAfterMs: Long = STOP_AFTER_MS,
    /** After the stop window, how long a vehicle signal still goes on with the same drive. */
    private val resumeGraceMs: Long = RESUME_GRACE_MS,
    private val post: (EventKind, Map<String, EventField>) -> Unit = { k, f -> PhoneFacts.post(k, f) },
    private val wasDriving: () -> Boolean = { PhoneFacts.driving() == true },
    private val lastStopAt: () -> Long? = { PhoneFacts.latest(EventKind.DRIVING_STOPPED)?.takeIf { it.kind == EventKind.DRIVING_STOPPED }?.createdAt },
    private val log: (String) -> Unit = {},
    /** The phone is at home now: true, false, or null when not known (Home under Phone events off). */
    private val atHome: () -> Boolean? = { PhoneFacts.inside(home = true, area = null) },
    /** The arrival the last drive ended at, while the phone is still in that place; null: none. */
    private val lastArrival: () -> Arrival? = { keptArrival() },
    private val now: () -> Long = System::currentTimeMillis,
    /** The id of the area named [name] now; null: not known. */
    private val placeId: (name: String) -> String? = { null },
    /** The place with [id] is still there and Home and areas are on. */
    private val placeKept: (id: String) -> Boolean = { true },
    /** Sets the phone alarm that wakes the phone at the stop window's end (epoch ms) and calls [checkStop]; null: none. */
    private val wake: (atMs: Long?) -> Unit = {},
    /** Home and areas are on (Phone events). */
    private val homeOn: () -> Boolean = { true },
    /** The ids of the areas the phone is known to be inside now (their last crossing an entry). */
    private val insideAreas: () -> List<String> = { emptyList() },
) {
    /** A drive ended by arriving at the place [id] (named [name]; [PhonePlaces.HOME_ID] with [home]) at [at]. */
    data class Arrival(val id: String, val name: String, val home: Boolean, val at: Long) {
        val words: String get() = if (home) "home" else name
    }

    private var car = false
    private var vehicle = false
    private var driving = false
    private var restored = false
    private var stop: Job? = null
    /** When the vehicle signals went off and [stop] started. */
    private var stopFrom = 0L
    /** The phone lies still (activity recognition's last entered activity): Android Auto alone is then no drive. */
    private var still = false
    /** A signal came while at home or still: said once, until the signals go off or the phone moves away. */
    private var heldBack = false
    /** The drive ended here by arriving: the signals still on start nothing until the phone leaves or drives again. */
    private var parked: Arrival? = null

    fun onCar(connected: Boolean) = update { car = connected }

    fun onVehicle(inVehicle: Boolean) = update { vehicle = inVehicle }

    /** The phone entered or left home: a signal held at home starts the drive once the phone is away. */
    fun onHome(inside: Boolean) = onPlace(PhonePlaces.HOME_ID, true, inside)

    /**
     * Home ([home]) or the area [place] (its name) entered or left at [atMs]. Entered while driving: the drive ends at
     * once (one stop event, one log line). Left: the arrival place's hold ends, and any place's with a signal still on;
     * a signal still on starts the drive.
     */
    fun onPlace(place: String, home: Boolean, inside: Boolean, atMs: Long = now()) {
        var arrived: Arrival? = null
        synchronized(this) {
            restore()
            val id = if (home) PhonePlaces.HOME_ID else runCatching { placeId(place) }.getOrNull() ?: place
            if (inside && driving) {
                cancelStop()
                driving = false
                heldBack = false
                arrived = Arrival(id, place, home, atMs).also { parked = it }
                log("Phone events: driving true to false (arrived at ${arrived!!.words})")
            } else if (!inside && parked != null && (parked!!.id == id || car || vehicle)) {
                parked = null
                if (car || vehicle) log("Phone events: the phone left ${if (home) "home" else place}, ${signals()}")
                heldBack = false
            }
        }
        arrived?.let {
            post(EventKind.DRIVING_STOPPED, mapOf(PhoneEventKinds.ARRIVED to EventField(if (it.home) PhonePlaces.HOME_ID else it.name),
                PhoneEventKinds.ARRIVED_ID to EventField(it.id)))
        }
        if (!inside) update { if (home && heldBack) log("Phone events: the phone left home, ${signals()}") }
    }

    private fun signals(): String = listOfNotNull("Android Auto".takeIf { car }, "in a vehicle (activity recognition)".takeIf { vehicle })
        .joinToString(" and ").ifEmpty { "no signal" }

    /**
     * An activity transition at [atMs] (null: unknown). False when it is not the phone's activity: an in-a-vehicle
     * from before the last stop, or one at home with no drive started (a car link, or activity recognition's glitch
     * while the phone lies on the nightstand): the activity stays what it was (still), for the routines, the awake
     * signs and the plugins. Leaving home with it still on starts the drive as before.
     */
    fun onActivity(activity: PhoneActivity, enter: Boolean, atMs: Long?): Boolean {
        if (activity == PhoneActivity.IN_VEHICLE) {
            if (enter && atMs != null && stale(atMs)) return false
            if (enter) moveOn(atMs)
            onVehicle(enter)
            if (enter && heldAtHome()) {
                log("Phone events: in a vehicle not taken as the activity: the phone is at home and no drive started")
                return false
            }
        } else if (enter && activity in OUT_OF_VEHICLE) update { vehicle = false; still = activity == PhoneActivity.STILL }
        return true
    }

    @Synchronized
    private fun heldAtHome(): Boolean = !driving && runCatching(atHome).getOrNull() == true

    @Synchronized
    private fun stale(atMs: Long): Boolean {
        restore()
        if (driving) return false
        val stoppedAt = lastStopAt() ?: return false
        if (atMs > stoppedAt) return false
        log("Phone events: in a vehicle from ${clock(atMs)} is older than the last stop (${clock(stoppedAt)}), ignored")
        return true
    }

    /** An in-a-vehicle newer than the arrival: the phone drives on from the place, the hold ends. */
    @Synchronized
    private fun moveOn(atMs: Long?) {
        restore()
        val p = parked ?: return
        if (atMs == null || atMs <= p.at) return
        parked = null
        heldBack = false
        log("Phone events: in a vehicle again after the arrival at ${p.words}")
    }

    private fun restore() {
        if (!restored) {
            restored = true
            if (runCatching(wasDriving).getOrDefault(false)) {
                driving = true; vehicle = true
                log("Phone events: driving before the app started, until an activity says otherwise")
            } else {
                // An arrival past its longest hold ended in an earlier process, which said so: restored silently as none.
                parked = runCatching(lastArrival).getOrNull()?.takeIf { now() - it.at <= PARK_MAX_MS }
            }
        }
        val p = parked ?: return
        val why = when {
            now() - p.at > PARK_MAX_MS -> "${PARK_MAX_MS / 3_600_000} h after it"
            !runCatching { placeKept(p.id) }.getOrDefault(true) -> if (p.home) "Home is off" else "the place is gone or off"
            else -> return
        }
        parked = null
        heldBack = false
        log("Phone events: hold ended ($why): the arrival at ${p.words}")
    }

    /** The phone alarm at the stop window's end: the drive ends when the window is over and no signal came back. */
    fun checkStop(by: String = "phone alarm") {
        if (endStop(by, due = true)) post(EventKind.DRIVING_STOPPED, emptyMap())
    }

    private fun cancelStop() {
        if (stop == null) return
        stop?.cancel(); stop = null
        runCatching { wake(null) }
    }

    /**
     * Ends the drive whose stop window runs, by [by] (the timer, the phone alarm, a signal); with [due] only when the
     * window is over on the wall clock. True when it ended: the caller posts the stop.
     */
    @Synchronized
    private fun endStop(by: String, due: Boolean): Boolean {
        // An arrival in the meantime ended the drive with its own stop.
        if (stop == null || car || vehicle || !driving) return false
        val late = now() - (stopFrom + stopAfterMs + resumeGraceMs)
        if (due && late < -EARLY_MS) return false
        cancelStop()
        driving = false
        log("Phone events: drive ended: stopped ${stopAfterMs / 60_000} min (no vehicle signal since ${clock(stopFrom)}), " +
            "none in the ${resumeGraceMs / 1000} s grace after it, by the $by, ${late.coerceAtLeast(0) / 1000} s after the grace")
        return true
    }

    @Synchronized
    private fun update(change: () -> Unit) {
        restore()
        // The window ended while the phone slept and no alarm came: the drive ends there, before this signal.
        if (endStop("next signal", due = true)) post(EventKind.DRIVING_STOPPED, emptyMap())
        change()
        if (car || vehicle) {
            if (stop != null && driving) {
                val gap = now() - stopFrom
                log(if (gap < stopAfterMs) "Phone events: short stop, still driving (${signals()} again after ${gap / 1000} s, under the ${stopAfterMs / 60_000} min stop window)"
                    else "Phone events: the same drive goes on (${signals()} again after ${gap / 1000} s, in the ${resumeGraceMs / 1000} s grace after the ${stopAfterMs / 60_000} min stop window): no stop")
            }
            cancelStop()
            if (!driving) {
                val home = runCatching(atHome).getOrNull()
                val why = when {
                    parked != null -> "the drive ended at the arrival at ${parked!!.words}"
                    home == true -> "the phone is at home"
                    !vehicle && still -> "the phone is still"
                    else -> null
                }
                if (why != null) {
                    if (!heldBack) log("Phone events: ${signals()}, but $why: not driving" + if (parked == null) " (a car link alone is no drive)" else "")
                    heldBack = true
                    return
                }
                heldBack = false
                driving = true
                log("Phone events: driving: ${signals()}, ${where(home)}")
                post(EventKind.DRIVING_STARTED, mapOf(PhoneEventKinds.VIA to EventField(if (car) VIA_CAR else VIA_ACTIVITY)))
            }
        } else if (heldBack) {
            heldBack = false
            if (parked == null) log("Phone events: the vehicle signals ended before a drive")
        } else if (driving && stop == null) {
            stopFrom = now()
            stop = scope.launch {
                delay(stopAfterMs + resumeGraceMs)
                if (endStop("timer", due = false)) post(EventKind.DRIVING_STOPPED, emptyMap())
            }
            runCatching { wake(stopFrom + stopAfterMs + resumeGraceMs) }
        }
    }

    /**
     * Where the phone is known to be at a drive's start: away from home, not known at home (no crossing seen yet), or
     * not known at all with Home and areas off; plus the areas it is still inside (Android sends an exit late).
     */
    private fun where(home: Boolean?): String {
        val on = runCatching(homeOn).getOrDefault(true)
        val base = when {
            home == false -> "the phone is away from home"
            !on -> return "the phone's place is not known (Home and areas are off)"
            else -> "the phone is not known at home"
        }
        val areas = runCatching(insideAreas).getOrDefault(emptyList())
        return if (areas.isEmpty()) base else "$base, inside ${areas.joinToString()} (its exit not seen yet)"
    }

    private fun clock(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0).toString()

    companion object {
        const val STOP_AFTER_MS = 2 * 60_000L
        /** After the stop window: a vehicle signal in it is the same drive. */
        const val RESUME_GRACE_MS = 60_000L
        /** A phone alarm this much before the window's end still ends the drive. */
        const val EARLY_MS = 1_000L
        const val VIA_CAR = "ANDROID_AUTO"
        const val VIA_ACTIVITY = "ACTIVITY"
        /** The longest an arrival holds the signals still on. */
        const val PARK_MAX_MS = 12 * 3_600_000L
        /** Activities that end being in a vehicle when entered. */
        val OUT_OF_VEHICLE = setOf(PhoneActivity.STILL, PhoneActivity.WALKING, PhoneActivity.RUNNING, PhoneActivity.ON_FOOT, PhoneActivity.ON_BICYCLE)

        /**
         * The kept arrival: the last stop's place, while that place's latest event still says the phone is inside. A
         * stop from before the place's id was kept on it is Home only by Home's id.
         */
        fun keptArrival(): Arrival? {
            val stop = PhoneFacts.latest(EventKind.DRIVING_STOPPED)?.takeIf { it.kind == EventKind.DRIVING_STOPPED } ?: return null
            val place = stop.fields[PhoneEventKinds.ARRIVED]?.value as? String ?: return null
            val id = stop.fields[PhoneEventKinds.ARRIVED_ID]?.value as? String ?: place
            val home = id == PhonePlaces.HOME_ID
            val inside = PhoneFacts.inside(home, if (home) null else place) == true
            return if (inside) Arrival(id, if (home) "home" else place, home, stop.createdAt) else null
        }
    }
}

/** Android's callbacks of each phone source as events. Android-free apart from the constants. */
object PhoneSignals {
    /** Activity recognition's types we listen for, by the name an event carries. */
    val ACTIVITIES: Map<PhoneActivity, String> = mapOf(
        PhoneActivity.STILL to "STILL", PhoneActivity.WALKING to "WALKING", PhoneActivity.RUNNING to "RUNNING",
        PhoneActivity.ON_FOOT to "WALKING", PhoneActivity.ON_BICYCLE to "ON_BICYCLE", PhoneActivity.IN_VEHICLE to "IN_VEHICLE",
    )

    /**
     * One activity transition at [atMs] (null: unknown): it goes to [driving], each entered activity is an
     * ACTIVITY_CHANGED, except an in-a-vehicle the detector does not take as the activity ([DrivingDetector.onActivity]).
     */
    fun onTransition(activity: PhoneActivity, enter: Boolean, driving: DrivingDetector?, atMs: Long? = null, post: (EventKind, Map<String, EventField>) -> Unit = { k, f -> PhoneFacts.post(k, f) }) {
        if (driving?.onActivity(activity, enter, atMs) == false) return
        if (!enter) return
        ACTIVITIES[activity]?.let { post(EventKind.PHONE_ACTIVITY_CHANGED, mapOf(PhoneEventKinds.ACTIVITY to EventField(it))) }
    }

    /** [requestId] ([PhonePlaces.HOME_ID] or an area's) [entered] or left; null for an area we do not know. */
    fun geofence(requestId: String, entered: Boolean, areaName: (String) -> String?): Pair<EventKind, Map<String, EventField>>? {
        if (requestId == PhonePlaces.HOME_ID) {
            return (if (entered) EventKind.HOME_ENTERED else EventKind.HOME_LEFT) to mapOf(PhoneEventKinds.AT_HOME to EventField(entered))
        }
        val name = areaName(requestId) ?: return null
        return (if (entered) EventKind.AREA_ENTERED else EventKind.AREA_LEFT) to
            mapOf(PhoneEventKinds.AREA to EventField(name), PhoneEventKinds.INSIDE to EventField(entered))
    }

    /**
     * A geofence crossing of [requestId] as its event, or null. An exit of a place not known as inside ([insideNow]
     * false or null) is no leave: when the places are watched again after a start, Android's first check reports an
     * exit for every place the phone is outside of. [log] says which it was.
     */
    fun crossing(
        requestId: String, entered: Boolean, areaName: (String) -> String?,
        insideNow: (home: Boolean, area: String?) -> Boolean?, log: (String) -> Unit,
    ): Pair<EventKind, Map<String, EventField>>? {
        val home = requestId == PhonePlaces.HOME_ID
        val event = geofence(requestId, entered, areaName) ?: return null.also { log("Phone events: geofence ${if (entered) "entry" else "exit"} of $requestId ignored: not a known place") }
        if (entered) return event
        val known = insideNow(home, if (home) null else areaName(requestId))
        if (known != true) {
            log("Phone events: geofence exit of $requestId ignored: the phone was ${if (known == false) "already outside" else "not known as inside"} (Android's check of the watched places)")
            return null
        }
        log("Phone events: geofence exit of $requestId: the phone was inside, left")
        return event
    }

    /** Home or an area entered or left, as its event. */
    fun place(p: Place, entered: Boolean): Pair<EventKind, Map<String, EventField>> =
        geofence(p.id, entered) { p.name }!!

    /** NotificationManager's interruption filter as DND_CHANGED fields; null for an unknown one. */
    fun dnd(filter: Int): Map<String, EventField>? {
        val mode = when (filter) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> "ALL"
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "PRIORITY"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "ALARMS"
            NotificationManager.INTERRUPTION_FILTER_NONE -> "NONE"
            else -> return null
        }
        return mapOf(PhoneEventKinds.DND to EventField(mode != "ALL"), PhoneEventKinds.MODE to EventField(mode))
    }

    /** A battery broadcast's `plugged` extra as CHARGING_CHANGED fields. */
    fun charging(plugged: Int): Map<String, EventField> {
        val plug = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "WIRELESS"
            BatteryManager.BATTERY_PLUGGED_DOCK -> "DOCK"
            else -> null
        }
        return buildMap {
            put(PhoneEventKinds.CHARGING, EventField(plugged != 0))
            if (plug != null && plugged != 0) put(PhoneEventKinds.PLUG, EventField(plug))
        }
    }

    /** A SleepClassifyEvent: its confidence (0 to 100, kept in range), time, motion and light (for the log). */
    fun sleepReading(confidence: Int, atMs: Long, motion: Int? = null, light: Int? = null) = SleepReading(confidence.coerceIn(0, 100), atMs, motion, light)

    /** A night's segment: only a [successful] one is a night (missing data and none found are not). */
    fun sleepSegment(startMs: Long, endMs: Long, successful: Boolean) = SleepSegment(startMs, endMs, successful)

    const val BATTERY_STEP = 10

    /** The level to report when the battery is at [level] % and [last] was reported last: null while in the same step. */
    fun batteryStep(level: Int, last: Int?): Int? {
        if (level !in 0..100) return null
        if (last != null && level / BATTERY_STEP == last / BATTERY_STEP) return null
        return level
    }
}

/** One position against the places, without geofencing: what a place added while standing in it needs. Android-free. */
object PlaceCheck {
    /** Metres between two points (haversine). */
    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2).let { it * it } + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun inside(places: List<Place>, lat: Double, lon: Double): List<Place> =
        places.filter { distanceM(lat, lon, it.lat, it.lon) <= it.radiusM }

    /**
     * What to post: entered for each place the position is in and that is not known as entered; left for one known
     * as entered (by [insideNow]) that the position is outside of by more than its [accuracyM]. Never a left for a
     * place never entered.
     */
    fun changes(places: List<Place>, lat: Double, lon: Double, accuracyM: Double, insideNow: (Place) -> Boolean?): List<Pair<Place, Boolean>> =
        places.mapNotNull { p ->
            val d = distanceM(lat, lon, p.lat, p.lon)
            val known = insideNow(p)
            when {
                d <= p.radiusM && known != true -> p to true
                d > p.radiusM + accuracyM && known == true -> p to false
                else -> null
            }
        }
}

package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.watch.KeyValueStore

/** A phone source the person turns on in App settings > Phone events, and the Android permissions it needs. */
enum class PhoneSource(val title: String, val subtitle: String) {
    DRIVING("Driving", "Android Auto and activity recognition: driving, walking, still"),
    SLEEP("Sleep", "Asleep and awake from Android's sleep detection, with the watch's heart rate when it is recent"),
    HOME("At home and areas", "Arriving and leaving home and your areas, on the phone only"),
    DND("Do Not Disturb", "When Do Not Disturb turns on or off"),
    CHARGING("Charging", "Charging started or stopped, battery in steps of 10 percent");

    /**
     * The runtime permissions it needs on Android [sdk], in the order they must be asked. [caps]: what the build can
     * sense; driving without activity recognition (Android Auto only) needs none.
     */
    fun permissions(sdk: Int, caps: Set<Sensing> = Sensing.entries.toSet()): List<String> = when (this) {
        SLEEP -> if (sdk >= 29) listOf("android.permission.ACTIVITY_RECOGNITION") else emptyList()
        DRIVING -> if (sdk >= 29 && Sensing.ACTIVITY in caps) listOf("android.permission.ACTIVITY_RECOGNITION") else emptyList()
        HOME -> listOf("android.permission.ACCESS_FINE_LOCATION") +
            if (sdk >= 29) listOf("android.permission.ACCESS_BACKGROUND_LOCATION") else emptyList()
        DND, CHARGING -> emptyList()
    }

    /** Why it is off when [missing] was refused. */
    fun deniedReason(missing: String): String = when (missing) {
        "android.permission.ACTIVITY_RECOGNITION" -> "Off: Android's physical activity permission was not given"
        "android.permission.ACCESS_FINE_LOCATION" -> "Off: Android's precise location permission was not given"
        "android.permission.ACCESS_BACKGROUND_LOCATION" -> "Off: location needs \"Allow all the time\" in Android's settings"
        else -> "Off: a permission was not given"
    }

    companion object {
        /** The off reason of a source this build cannot run ([SensingSupport]). */
        const val NOT_IN_BUILD = "Off: not in this version"
    }
}

/** On, or off with the reason it was turned off by the app (null: the person turned it off or never on). */
data class SourceState(val on: Boolean, val offReason: String? = null)

/**
 * Which sources are on. Each is off until the person turns it on; a source whose permission is missing is turned off
 * with the reason ([check]), never left on doing nothing. [caps]: what the build can sense; a source it cannot run
 * stays off ([PhoneSource.NOT_IN_BUILD]), also when a backup or another build had it on.
 */
class PhoneSourceSettings(private val store: KeyValueStore, private val caps: Set<Sensing> = Sensing.entries.toSet()) {
    fun state(s: PhoneSource): SourceState {
        if (!SensingSupport.runs(s, caps)) return SourceState(false, PhoneSource.NOT_IN_BUILD)
        val v = store.get(key(s)) ?: return SourceState(false)
        return if (v == ON) SourceState(true) else SourceState(false, v.removePrefix(OFF).ifBlank { null })
    }

    fun setOn(s: PhoneSource) = store.put(key(s), ON)

    fun setOff(s: PhoneSource, reason: String? = null) = store.put(key(s), OFF + reason.orEmpty())

    /** Turns [s] on when every permission it needs is [granted], else off with the first missing one's reason. */
    fun turnOn(s: PhoneSource, sdk: Int, granted: (String) -> Boolean): SourceState {
        if (!SensingSupport.runs(s, caps)) return state(s)
        val missing = s.permissions(sdk, caps).firstOrNull { !granted(it) }
        if (missing == null) setOn(s) else setOff(s, s.deniedReason(missing))
        return state(s)
    }

    /**
     * At start and when the app comes back: a source that is on but lost a permission is turned off with the reason,
     * and one the app turned off for a permission ([offForPermission]) is on again once that permission is back (the
     * person never turned it off). [log] gets one line for each change.
     */
    fun check(sdk: Int, granted: (String) -> Boolean, log: (String) -> Unit = {}): Set<PhoneSource> =
        PhoneSource.entries.filter { state(it).on || offForPermission(it) }.filter { s ->
            val before = state(s)
            val after = turnOn(s, sdk, granted)
            if (before.on && !after.on) log("Phone events: ${s.title} turned off: ${after.offReason?.removePrefix("Off: ")}")
            if (!before.on && after.on) log("Phone events: ${s.title} on again: its permission is back (it was off: ${before.offReason?.removePrefix("Off: ")})")
            after.on
        }.toSet()

    /** Whether the app turned [s] off because a permission was missing ([PhoneSource.deniedReason]), not the person. */
    fun offForPermission(s: PhoneSource): Boolean {
        val reason = state(s).takeIf { !it.on }?.offReason ?: return false
        return reason != PhoneSource.NOT_IN_BUILD && PERMISSIONS.any { s.deniedReason(it) == reason }
    }

    private fun key(s: PhoneSource) = "phone_events.${s.name.lowercase()}"

    private companion object {
        const val ON = "on"
        const val OFF = "off:"
        /** Each permission a source asks for, and "" for the reason of any other ([PhoneSource.deniedReason]). */
        val PERMISSIONS = listOf("android.permission.ACTIVITY_RECOGNITION", "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_BACKGROUND_LOCATION", "")
    }
}

/** Home or one of the person's areas: a circle the phone's geofencing watches. Coordinates stay on the phone. */
data class Place(val id: String, val name: String, val lat: Double, val lon: Double, val radiusM: Int)

/**
 * Home (one, set once) and the person's areas, in [file]: on the phone in its no-backup folder, so the coordinates never
 * go to a cloud backup. Export data carries them into the file the person saves ([io.github.excusemi.pulsesquared.backup.AppDataFiles]).
 */
class PhonePlaces(private val file: java.io.File) {
    private val gson = com.google.gson.Gson()

    fun home(): Place? = all().firstOrNull { it.id == HOME_ID }

    fun areas(): List<Place> = all().filter { it.id != HOME_ID }

    fun all(): List<Place> = runCatching {
        if (!file.exists()) return emptyList()
        gson.fromJson(file.readText(), Array<Place>::class.java)?.toList()
    }.getOrNull().orEmpty()

    fun setHome(lat: Double, lon: Double, radiusM: Int = DEFAULT_RADIUS) =
        save(listOf(Place(HOME_ID, "Home", lat, lon, radiusM.coerceIn(MIN_RADIUS, MAX_RADIUS))) + areas())

    /**
     * Adds an area; its id is new. The name is trimmed; a blank name is refused (false); one another area has gets a
     * number ([uniqueName]).
     */
    fun addArea(name: String, lat: Double, lon: Double, radiusM: Int, id: String = "area:" + java.util.UUID.randomUUID()): Boolean {
        val n = name.trim().take(MAX_NAME)
        if (n.isEmpty()) return false
        val now = all()
        save(now + Place(id, uniqueName(n, now.filter { it.id != HOME_ID && it.id != id }), lat, lon, radiusM.coerceIn(MIN_RADIUS, MAX_RADIUS)))
        return true
    }

    fun remove(id: String) = save(all().filter { it.id != id })

    /**
     * Saves [place] over the stored one with its id, kept in bounds ([PlaceEdit.fit]); false when no place has that id
     * (removed meanwhile) or its name is blank.
     */
    fun update(place: Place): Boolean {
        val now = all()
        if (now.none { it.id == place.id } || place.name.isBlank()) return false
        val fitted = PlaceEdit.fit(place).let { p ->
            if (p.id == HOME_ID) p else p.copy(name = uniqueName(p.name.trim().take(MAX_NAME), now.filter { it.id != HOME_ID && it.id != p.id }))
        }
        save(now.map { if (it.id == place.id) fitted else it })
        return true
    }

    fun name(id: String): String? = all().firstOrNull { it.id == id }?.name

    /** Puts [places] back as they were (an import undone). */
    fun restore(places: List<Place>) = save(places)

    @Synchronized
    private fun save(places: List<Place>) {
        val before = all()
        file.parentFile?.mkdirs()
        val tmp = java.io.File(file.path + ".tmp")
        tmp.writeText(gson.toJson(places))
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        runCatching { onEdited(before, places) }
    }

    companion object {
        const val HOME_ID = "home"
        const val DEFAULT_RADIUS = 150
        /** Geofencing is not reliable below about 100 m. */
        const val MIN_RADIUS = 100
        const val MAX_RADIUS = 5000
        const val MAX_NAME = 40

        fun of(context: android.content.Context) = PhonePlaces(java.io.File(context.noBackupFilesDir, "phone_places.json"))

        /** After each save: the places before and after ([PhoneFacts.placesEdited]: a place left by its removal or rename). */
        @Volatile var onEdited: (before: List<Place>, after: List<Place>) -> Unit = PhoneFacts::placesEdited

        /**
         * [name], or with a number when one of [others] has it (case ignored, as the routines match an area): areas are
         * told apart by name in the events, the rules and the routines, so two of one name would be one.
         */
        fun uniqueName(name: String, others: List<Place>): String {
            val taken = others.map { it.name.trim().lowercase() }.toSet()
            if (name.lowercase() !in taken) return name
            var i = 2
            while (true) {
                val suffix = " $i"
                val n = name.take(MAX_NAME - suffix.length).trimEnd() + suffix
                if (n.lowercase() !in taken) return n
                i++
            }
        }
    }
}

/** The edits on a place's page: each gives the place as it is saved, in the bounds geofencing and the map take. */
object PlaceEdit {
    /** The radius slider's step, in metres. */
    const val STEP = 50

    /** [m] on the slider's steps from [PhonePlaces.MIN_RADIUS], within [PhonePlaces.MIN_RADIUS]..[PhonePlaces.MAX_RADIUS]. */
    fun radius(m: Int): Int {
        val min = PhonePlaces.MIN_RADIUS
        val stepped = min + Math.round((m - min).toDouble() / STEP).toInt() * STEP
        return stepped.coerceIn(min, PhonePlaces.MAX_RADIUS)
    }

    /**
     * The slider's position (0..1) for [m] metres: a square root scale, so the small radii people use most get most of
     * the slider (150 m at a tenth, 1 km near the middle).
     */
    fun sliderOf(m: Int): Float {
        val f = (m.coerceIn(PhonePlaces.MIN_RADIUS, PhonePlaces.MAX_RADIUS) - PhonePlaces.MIN_RADIUS).toDouble() / (PhonePlaces.MAX_RADIUS - PhonePlaces.MIN_RADIUS)
        return kotlin.math.sqrt(f).toFloat()
    }

    /** The radius at slider position [x] (0..1), on the steps ([radius]). */
    fun radiusAt(x: Float): Int {
        val f = x.coerceIn(0f, 1f).toDouble()
        return radius((PhonePlaces.MIN_RADIUS + f * f * (PhonePlaces.MAX_RADIUS - PhonePlaces.MIN_RADIUS)).toInt())
    }

    /** [p] with its middle at [lat],[lon]: the latitude within the map's (85 degrees), the longitude wrapped to -180..180. */
    fun move(p: Place, lat: Double, lon: Double): Place {
        if (!lat.isFinite() || !lon.isFinite()) return p
        val wrapped = if (lon in -180.0..180.0) lon else ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return p.copy(lat = lat.coerceIn(-MAX_LAT, MAX_LAT), lon = wrapped)
    }

    /** [p] named [name] (trimmed, at most [PhonePlaces.MAX_NAME]); a blank name keeps the old one. Home keeps its own. */
    fun rename(p: Place, name: String): Place {
        if (p.id == PhonePlaces.HOME_ID) return p
        val n = name.trim().take(PhonePlaces.MAX_NAME)
        return if (n.isEmpty()) p else p.copy(name = n)
    }

    /** [p] within every bound: the radius in range, the middle on the map. */
    fun fit(p: Place): Place = move(p, p.lat, p.lon).copy(radiusM = p.radiusM.coerceIn(PhonePlaces.MIN_RADIUS, PhonePlaces.MAX_RADIUS))

    private const val MAX_LAT = 85.0
}

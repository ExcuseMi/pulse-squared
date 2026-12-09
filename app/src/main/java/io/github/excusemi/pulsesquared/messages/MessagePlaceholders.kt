package io.github.excusemi.pulsesquared.messages

import io.github.excusemi.pulsesquared.phoneevents.Place
import java.time.LocalTime
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Where the phone is, for a message's placeholders: the general area ([near]: one of the person's places, else the town
 * or district), the straight distance to Home in km, and whether the phone says it is driving. Null parts are unknown.
 */
data class Whereabouts(val near: String? = null, val distanceKm: Double? = null, val driving: Boolean = false, val travel: Travel? = null) {
    /** How the way home goes for {eta}: [travel] when known, else by car while driving, else on foot. */
    val mode: Travel get() = travel?.takeIf { it != Travel.AUTO } ?: if (driving) Travel.CAR else Travel.WALK
}

/** How the person travels for {eta} (the step's "Travel by"): [AUTO] picks from the phone's events. [id]: as kept in the step. */
enum class Travel(val id: String, val kmh: Double, val roadFactor: Double) {
    AUTO("auto", 0.0, 1.0), CAR("car", 50.0, 1.3), BIKE("bike", 15.0, 1.3), WALK("walk", 5.0, 1.0);

    companion object {
        fun of(id: String?): Travel = entries.firstOrNull { it.id == id } ?: AUTO

        /**
         * [choice] as set, or for Automatic: by car while driving now; else the way the person came today (the newest of
         * a drive and a bike ride in [events], newest first, from [dayStartMs] on); else on foot.
         */
        fun resolve(choice: Travel, drivingNow: Boolean, events: List<io.github.excusemi.pulsesquared.events.Event>, dayStartMs: Long): Travel {
            if (choice != AUTO) return choice
            if (drivingNow) return CAR
            return cameBy(events, dayStartMs) ?: WALK
        }

        /** The newest way of moving of the phone today: a drive (or in a vehicle) is the car, a bike ride the bike; null: neither. */
        fun cameBy(events: List<io.github.excusemi.pulsesquared.events.Event>, dayStartMs: Long): Travel? {
            for (e in events) {
                if (e.createdAt < dayStartMs) break
                if (e.actor.type != io.github.excusemi.pulsesquared.events.ActorType.PHONE) continue
                when (e.kind) {
                    io.github.excusemi.pulsesquared.events.EventKind.DRIVING_STARTED, io.github.excusemi.pulsesquared.events.EventKind.DRIVING_STOPPED -> return CAR
                    io.github.excusemi.pulsesquared.events.EventKind.PHONE_ACTIVITY_CHANGED -> when (e.fields[io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.ACTIVITY]?.value) {
                        "IN_VEHICLE" -> return CAR
                        "ON_BICYCLE" -> return BIKE
                    }
                    else -> Unit
                }
            }
            return null
        }
    }
}

/** A town and district from the Geocoder (never the street or the number). */
data class AreaName(val locality: String? = null, val subLocality: String? = null)

/**
 * The placeholders of a message's text: {near}, {distance} and {eta}, filled when it is sent. One that cannot be filled
 * takes its clause with it ("On my way home, {near}, about {distance} away." without a location is "On my way home."),
 * so the sentence stays readable. Pure.
 */
object MessagePlaceholders {
    const val NEAR = "near"
    const val DISTANCE = "distance"
    const val ETA = "eta"
    val NAMES = listOf(NEAR, DISTANCE, ETA)

    /** Rough speeds for the arrival time ([Travel] has the bike's): driving when the phone says so, else walking. */
    const val DRIVING_KMH = 50.0
    const val WALKING_KMH = 5.0

    /** The way home in [values] ([Travel.id]), for the preview's line; not a placeholder. */
    const val TRAVEL = "travel"

    fun token(name: String) = "{$name}"

    /** Whether [text] holds one of the placeholders. */
    fun uses(text: String?): Boolean = text != null && NAMES.any { token(it) in text }

    /**
     * The general area of [lat],[lon]: the smallest of the person's places it is inside (Home as [homeName]), else the
     * town, else the district. Never a street, a number or coordinates.
     */
    fun near(lat: Double, lon: Double, places: List<Place>, homeName: String, area: AreaName?): String? {
        val inside = places.filter { distanceKm(lat, lon, it.lat, it.lon) * 1000 <= it.radiusM }.minByOrNull { it.radiusM }
        if (inside != null) return if (inside.id == io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID) homeName else inside.name
        return area?.locality?.trim()?.takeIf { it.isNotEmpty() } ?: area?.subLocality?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** "3.2 km", "800 m", "12 km"; in miles "2.0 mi", "0.3 mi". */
    fun distanceText(km: Double, miles: Boolean, locale: Locale = Locale.getDefault()): String = if (miles) {
        val mi = km / io.github.excusemi.pulsesquared.utils.Distance.KM_PER_MILE
        if (mi < 10) String.format(locale, "%.1f mi", mi) else "${mi.roundToInt()} mi"
    } else when {
        km < 1 -> "${((km * 1000) / 100).roundToInt().coerceAtLeast(1) * 100} m"
        km < 10 -> String.format(locale, "%.1f km", km)
        else -> "${km.roundToInt()} km"
    }

    /** The arrival time: [now] plus the distance at a rough speed, rounded up to the minute, in the phone's clock style. */
    fun eta(now: LocalTime, km: Double, driving: Boolean, hour24: Boolean, locale: Locale = Locale.getDefault()): String =
        eta(now, km, if (driving) Travel.CAR else Travel.WALK, hour24, locale)

    /** As above by [mode]: by road (the straight distance times its [Travel.roadFactor]) at its speed. */
    fun eta(now: LocalTime, km: Double, mode: Travel, hour24: Boolean, locale: Locale = Locale.getDefault()): String {
        val m = if (mode == Travel.AUTO) Travel.WALK else mode
        val minutes = kotlin.math.ceil(km * m.roadFactor / m.kmh * 60).toLong()
        val t = now.plusMinutes(minutes)
        return io.github.excusemi.pulsesquared.i18n.ClockText.time(t.hour, t.minute, hour24, locale)
    }

    /** The values for [w] (null: no location); an unknown one is empty. */
    fun values(w: Whereabouts?, now: LocalTime, miles: Boolean, hour24: Boolean, locale: Locale = Locale.getDefault()): Map<String, String> = mapOf(
        NEAR to w?.near.orEmpty(),
        DISTANCE to (w?.distanceKm?.let { distanceText(it, miles, locale) } ?: ""),
        ETA to (w?.distanceKm?.let { eta(now, it, w.mode, hour24, locale) } ?: ""),
    ) + (w?.let { mapOf(TRAVEL to it.mode.id) } ?: emptyMap())

    /** The preview's values: each [real] one that is known, else its [marks] ("[area]"), so a made-up value never looks real. */
    fun preview(real: Map<String, String>?, marks: Map<String, String>): Map<String, String> =
        NAMES.associateWith { n -> real?.get(n)?.takeIf { it.isNotEmpty() } ?: marks[n].orEmpty() }

    /**
     * [text] with its placeholders filled from [values]. A clause (up to a comma, semicolon or a sentence's end) whose
     * placeholder is empty is left out; when it ended the sentence, the clause before it ends it instead.
     */
    fun fill(text: String, values: Map<String, String>): String {
        if (!uses(text)) return text
        val clauses = split(text)
        val kept = ArrayList<Pair<String, String>>()
        for ((body, end) in clauses) {
            val empty = NAMES.any { token(it) in body && values[it].isNullOrEmpty() }
            if (!empty) { kept += body to end; continue }
            // A stronger end (a sentence's) moves to the clause before.
            if (kept.isNotEmpty() && rank(end) > rank(kept.last().second)) kept[kept.size - 1] = kept.last().first to end
        }
        val joined = kept.joinToString("") { (b, e) -> b + e }
        val filled = NAMES.fold(joined) { t, n -> t.replace(token(n), values[n].orEmpty()) }
        return filled.trimStart().replace(Regex(" {2,}"), " ")
    }

    /** Clauses with their end (",", ". ", "!\n", or "" at the end). A "." inside a word or number does not end one. */
    private fun split(text: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val atEnd = i + 1 >= text.length || text[i + 1].isWhitespace()
            val ends = c == ',' || c == ';' || c == '\n' || ((c == '.' || c == '!' || c == '?') && atEnd)
            if (ends) {
                out += text.substring(start, i) to c.toString()
                start = i + 1
            }
            i++
        }
        if (start < text.length || out.isEmpty()) out += text.substring(start) to ""
        return out
    }

    private fun rank(end: String): Int = when (end) {
        "" -> 0
        ",", ";" -> 1
        else -> 2
    }

    /** Kilometres between two points (haversine). */
    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0088
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = kotlin.math.sin(dLat / 2).let { it * it } +
            kotlin.math.cos(Math.toRadians(lat1)) * kotlin.math.cos(Math.toRadians(lat2)) * kotlin.math.sin(dLon / 2).let { it * it }
        return 2 * r * kotlin.math.asin(kotlin.math.sqrt(a.coerceIn(0.0, 1.0)))
    }
}

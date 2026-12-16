package io.github.excusemi.pulsesquared.messages

import io.github.excusemi.pulsesquared.phoneevents.Place
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Where the phone is, for a message's placeholders: the general area ([near]: one of the person's places, else the town
 * or district) and the straight distance in km to the step's place (Home unless the step picks another). Null parts are unknown.
 */
data class Whereabouts(val near: String? = null, val distanceKm: Double? = null)

/** A town and district from the Geocoder (never the street or the number). */
data class AreaName(val locality: String? = null, val subLocality: String? = null)

/**
 * The placeholders of a message's text: {near} and {distance}, filled when it is sent. One that cannot be filled
 * takes its clause with it ("On my way home, {near}, about {distance} away." without a location is "On my way home."),
 * so the sentence stays readable. Any other "{word}" is a placeholder the app does not know: it is never known, so its
 * clause goes too. Pure.
 */
object MessagePlaceholders {
    const val NEAR = "near"
    const val DISTANCE = "distance"
    val NAMES = listOf(NEAR, DISTANCE)

    fun token(name: String) = "{$name}"

    /** A placeholder's shape: a lower-case word in braces. */
    private val TOKEN = Regex("""\{([a-z][a-z_]*)\}""")

    /** The placeholders in [text] ("{eta}" too, which the app no longer knows), but none of [keep]. */
    fun tokens(text: String?, keep: Set<String> = emptySet()): Set<String> =
        if (text == null) emptySet() else TOKEN.findAll(text).map { it.groupValues[1] }.filterTo(LinkedHashSet()) { it !in keep }

    /** Whether [text] holds a placeholder, known or not ([keep]: names that are not placeholders there, such as a web body's "text"). */
    fun uses(text: String?, keep: Set<String> = emptySet()): Boolean = tokens(text, keep).isNotEmpty()

    /**
     * The general area of [lat],[lon]: the smallest of the person's places it is inside (Home as [homeName]), else the
     * town, else the district. Never a street, a number or coordinates.
     */
    fun near(lat: Double, lon: Double, places: List<Place>, homeName: String, area: AreaName?): String? {
        val inside = places.filter { distanceKm(lat, lon, it.lat, it.lon) * 1000 <= it.radiusM }.minByOrNull { it.radiusM }
        if (inside != null) return if (inside.id == io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID) homeName else inside.name
        return area?.locality?.trim()?.takeIf { it.isNotEmpty() } ?: area?.subLocality?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * "3.2 km", "800 m", "40 m", "12 km"; in miles "2.0 mi", "0.3 mi". Rounded first, so 0.96 km is "1.0 km" (not
     * "1000 m") and 9.96 km "10 km" (not "10.0 km"); under 100 m by 10 m.
     */
    fun distanceText(km: Double, miles: Boolean, locale: Locale = Locale.getDefault()): String = if (miles) {
        val mi = km / io.github.excusemi.pulsesquared.utils.Distance.KM_PER_MILE
        if (mi < 9.95) String.format(locale, "%.1f mi", (Math.round(mi * 10) / 10.0).coerceAtLeast(0.1)) else "${mi.roundToInt()} mi"
    } else when {
        km < 0.095 -> "${(km * 100).roundToInt().coerceAtLeast(1) * 10} m"
        km < 0.95 -> "${(km * 10).roundToInt() * 100} m"
        km < 9.95 -> String.format(locale, "%.1f km", Math.round(km * 10) / 10.0)
        else -> "${km.roundToInt()} km"
    }

    /** In whole km or miles, at least 1: for a coarse position. */
    fun wholeDistanceText(km: Double, miles: Boolean): String =
        if (miles) "${(km / io.github.excusemi.pulsesquared.utils.Distance.KM_PER_MILE).roundToInt().coerceAtLeast(1)} mi"
        else "${km.roundToInt().coerceAtLeast(1)} km"

    /** The values for [w] (null: no location); an unknown one is empty. */
    fun values(w: Whereabouts?, miles: Boolean, locale: Locale = Locale.getDefault()): Map<String, String> = mapOf(
        NEAR to w?.near.orEmpty(),
        DISTANCE to (w?.distanceKm?.let { distanceText(it, miles, locale) } ?: ""),
    )

    /** The preview's values: each [real] one that is known, else its [marks] ("[area]"), so a made-up value never looks real. */
    fun preview(real: Map<String, String>?, marks: Map<String, String>): Map<String, String> =
        NAMES.associateWith { n -> real?.get(n)?.takeIf { it.isNotEmpty() } ?: marks[n].orEmpty() }

    /**
     * [text] with its placeholders filled from [values]. A clause (up to a comma, semicolon or a sentence's end) whose
     * placeholder is empty (or not one the app knows) is left out; when it ended the sentence, the clause before it ends
     * it instead. [keep]: names left as they are (a web body's "{text}").
     */
    fun fill(text: String, values: Map<String, String>, keep: Set<String> = emptySet()): String {
        if (!uses(text, keep)) return text
        val clauses = split(text)
        val kept = ArrayList<Pair<String, String>>()
        var firstDropped = false
        for ((i, clause) in clauses.withIndex()) {
            val (body, end) = clause
            val empty = tokens(body, keep).any { values[it].isNullOrEmpty() }
            if (!empty) { kept += body to end; continue }
            if (i == 0) firstDropped = true
            // A stronger end (a sentence's) moves to the clause before.
            if (kept.isNotEmpty() && rank(end) > rank(kept.last().second)) kept[kept.size - 1] = kept.last().first to end
        }
        val joined = kept.joinToString("") { (b, e) -> b + e }
        val filled = NAMES.fold(joined) { t, n -> t.replace(token(n), values[n].orEmpty()) }.trimStart().replace(Regex(" {2,}"), " ")
        // The first clause went: the one now first starts the sentence.
        return if (firstDropped && text.firstOrNull { !it.isWhitespace() }?.let { it.isUpperCase() || it == '{' } == true) filled.replaceFirstChar { it.uppercaseChar() } else filled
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

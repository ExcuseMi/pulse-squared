package io.github.excusemi.pulsesquared.tide

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** A place by name and position (degrees, north and east positive). */
data class Place(val name: String, val lat: Double, val lon: Double)

/** One wave train: height (m), period (s), the direction it comes from (degrees, 0 = from the north). */
data class Waves(val heightM: Double, val periodS: Double?, val fromDeg: Double?)

/** Wind at 10 m: speed and gusts in km/h, the direction it comes from. */
data class Wind(val speedKmh: Double, val fromDeg: Double?, val gustKmh: Double?)

/** The sea level at one moment (m above mean sea level, tide included). */
data class Level(val atSec: Long, val m: Double)

/**
 * What the marine source says for one sea point: the point it picked, its time zone offset, the waves now, and the
 * sea level per hour. [wind] comes from the weather source at the same point, null when it did not answer.
 */
data class MarineReport(
    val seaLat: Double,
    val seaLon: Double,
    val utcOffsetSeconds: Int,
    val currentAtSec: Long?,
    /** The sea level now, where the answer has it (the probe of the nearest sea point asks for it). */
    val currentM: Double? = null,
    val waves: Waves?,
    val swell: Waves?,
    val levels: List<Level>,
    val wind: Wind? = null,
) {
    /** True when the point has sea data: a sea level curve or waves. A land cell answers with nulls only. */
    val hasSea: Boolean get() = levels.size >= 3 || waves != null || currentM != null
}

/** Reads the Open-Meteo marine and weather answers (JSON tree only, no reflection: the shrunk build keeps working). */
object MarineParser {
    /** The marine answer for one point; null when it is not an answer of the expected shape. */
    fun parse(marineJson: String, windJson: String? = null): MarineReport? {
        val o = runCatching { JsonParser.parseString(marineJson) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return report(o)?.copy(wind = windJson?.let(::wind))
    }

    /** A probe of several points at once (an array in the order asked; one point gives an object). */
    fun parseMany(json: String): List<MarineReport?> {
        val e = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return emptyList()
        return when {
            e.isJsonArray -> e.asJsonArray.map { if (it.isJsonObject) report(it.asJsonObject) else null }
            e.isJsonObject -> listOf(report(e.asJsonObject))
            else -> emptyList()
        }
    }

    fun wind(json: String): Wind? {
        val o = runCatching { JsonParser.parseString(json) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val c = o.obj("current") ?: return null
        val speed = c.num("wind_speed_10m") ?: return null
        return Wind(speed, c.num("wind_direction_10m"), c.num("wind_gusts_10m"))
    }

    private fun report(o: JsonObject): MarineReport? {
        val lat = o.num("latitude") ?: return null
        val lon = o.num("longitude") ?: return null
        val c = o.obj("current")
        val levels = o.obj("hourly")?.let { h ->
            val times = h.arr("time")
            val values = h.arr("sea_level_height_msl")
            if (times == null || values == null) emptyList()
            else times.zip(values).mapNotNull { (t, v) -> t.longOrNull()?.let { at -> v.doubleOrNull()?.let { Level(at, it) } } }
        }.orEmpty()
        return MarineReport(
            seaLat = lat,
            seaLon = lon,
            utcOffsetSeconds = o.num("utc_offset_seconds")?.toInt() ?: 0,
            currentAtSec = c?.get("time")?.longOrNull(),
            currentM = c?.num("sea_level_height_msl"),
            waves = c?.let { train(it, "wave_height", "wave_period", "wave_direction") },
            swell = c?.let { train(it, "swell_wave_height", "swell_wave_period", "swell_wave_direction") },
            levels = levels,
        )
    }

    private fun train(c: JsonObject, h: String, p: String, d: String): Waves? = c.num(h)?.let { Waves(it, c.num(p), c.num(d)) }

    private fun JsonObject.obj(k: String): JsonObject? = get(k)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.arr(k: String): List<JsonElement>? = get(k)?.takeIf { it.isJsonArray }?.asJsonArray?.toList()
    private fun JsonObject.num(k: String): Double? = get(k)?.doubleOrNull()
    private fun JsonElement.doubleOrNull(): Double? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
    private fun JsonElement.longOrNull(): Long? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong
}

package io.github.excusemi.pulsesquared.surf

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.tide.HttpGet
import io.github.excusemi.pulsesquared.tide.Level
import io.github.excusemi.pulsesquared.tide.MarineProblem
import io.github.excusemi.pulsesquared.tide.SeaPoint
import io.github.excusemi.pulsesquared.tide.Waves

/** One hour of the marine source: the sea level (m against mean sea level, tide included), waves and swell. */
data class SurfHour(val atSec: Long, val seaM: Double?, val waves: Waves?, val swell: Waves?)

/** The hourly sea of one sea point for the next days (the source's forecast). Android-free. */
data class SurfHourly(val seaLat: Double, val seaLon: Double, val utcOffsetSeconds: Int, val hours: List<SurfHour>) {
    val levels: List<Level> by lazy { hours.mapNotNull { h -> h.seaM?.let { Level(h.atSec, it) } } }

    /** The waves at [atSec]: the height straight between the two hours around it, period and direction of the nearer hour. */
    fun wavesAt(atSec: Long): Waves? = trainAt(atSec) { it.waves }

    private fun trainAt(atSec: Long, pick: (SurfHour) -> Waves?): Waves? {
        val with = hours.filter { pick(it) != null }
        if (with.isEmpty() || atSec < with.first().atSec || atSec > with.last().atSec) return null
        val i = with.indexOfLast { it.atSec <= atSec }
        val a = with[i]
        val b = with.getOrNull(i + 1) ?: return pick(a)
        val wa = pick(a)!!
        val wb = pick(b)!!
        val f = (atSec - a.atSec).toDouble() / (b.atSec - a.atSec)
        val near = if (f < 0.5) wa else wb
        return Waves(wa.heightM + (wb.heightM - wa.heightM) * f, near.periodS, near.fromDeg)
    }
}

/** Reads the Open-Meteo marine answer with hourly sea level, waves and swell (JSON tree only, as [io.github.excusemi.pulsesquared.tide.MarineParser]). */
object SurfHourlyParser {
    fun parse(json: String): SurfHourly? {
        val o = runCatching { JsonParser.parseString(json) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val lat = o.num("latitude") ?: return null
        val lon = o.num("longitude") ?: return null
        val h = o.get("hourly")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val times = h.arr("time") ?: return null
        fun col(k: String): List<Double?> = h.arr(k)?.map { it.dbl() } ?: List(times.size) { null }
        val sea = col("sea_level_height_msl")
        val wh = col("wave_height"); val wp = col("wave_period"); val wd = col("wave_direction")
        val sh = col("swell_wave_height"); val sp = col("swell_wave_period"); val sd = col("swell_wave_direction")
        val hours = times.indices.mapNotNull { i ->
            val at = times[i].takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong ?: return@mapNotNull null
            SurfHour(at, sea.getOrNull(i), wh.getOrNull(i)?.let { Waves(it, wp.getOrNull(i), wd.getOrNull(i)) },
                sh.getOrNull(i)?.let { Waves(it, sp.getOrNull(i), sd.getOrNull(i)) })
        }
        return SurfHourly(lat, lon, o.num("utc_offset_seconds")?.toInt() ?: 0, hours)
    }

    private fun JsonObject.num(k: String): Double? = get(k)?.dbl()
    private fun JsonObject.arr(k: String): List<JsonElement>? = get(k)?.takeIf { it.isJsonArray }?.asJsonArray?.toList()
    private fun JsonElement.dbl(): Double? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
}

/**
 * The hourly sea from Open-Meteo's marine API (free, no key, CC BY 4.0, as the Tide page): the forecast of the next
 * days. Positions go out rounded to about 1 km; the source picks the nearest sea cell.
 */
class SurfSource(private val http: HttpGet) {
    fun forecast(lat: Double, lon: Double, days: Int = FORECAST_DAYS): SurfHourly = get(forecastUrl(lat, lon, days))

    private fun get(url: String): SurfHourly {
        val h = SurfHourlyParser.parse(http.get(url)) ?: throw MarineProblem.SourceDown("unexpected answer")
        if (h.levels.size < 3) throw MarineProblem.NoSeaNearby(0)
        return h
    }

    companion object {
        const val FORECAST_DAYS = 3
        private const val HOURLY = "sea_level_height_msl,wave_height,wave_period,wave_direction,swell_wave_height,swell_wave_period,swell_wave_direction"
        private fun base(lat: Double, lon: Double) =
            "https://marine-api.open-meteo.com/v1/marine?latitude=${SeaPoint.round(lat)}&longitude=${SeaPoint.round(lon)}&hourly=$HOURLY"

        fun forecastUrl(lat: Double, lon: Double, days: Int) =
            base(lat, lon) + "&forecast_days=$days&timezone=auto&timeformat=unixtime&cell_selection=sea"
    }
}

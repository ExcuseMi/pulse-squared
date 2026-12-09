package io.github.excusemi.pulsesquared.tide

import com.google.gson.JsonParser
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/** Why the source gave nothing: each one is a line on the page, never a spinner. */
sealed class MarineProblem(message: String) : Exception(message) {
    class NoNetwork : MarineProblem("No network")
    class SourceDown(val detail: String) : MarineProblem("Open-Meteo did not answer ($detail)")
    class NoSeaNearby(val km: Int) : MarineProblem("No sea within $km km")
}

/** One GET that returns the body or throws a [MarineProblem]. */
fun interface HttpGet {
    fun get(url: String): String
}

/** What one fetch brings: the raw answers (kept as they came, the cache parses them again) and the distance to the sea point. */
data class MarineRaw(val marine: String, val wind: String?, val distanceKm: Double)

/**
 * The free Open-Meteo APIs, no account or key: marine (waves, swell, sea level with the tide), weather (wind at the sea
 * point) and geocoding (search a place by name). Free for non-commercial use under CC BY 4.0, with the credit shown on
 * the page. Positions go out rounded to about 1 km.
 */
class OpenMeteo(private val http: HttpGet) {
    /** The marine data at the sea point nearest to [place]; an inland place is searched in rings ([SeaPoint.RINGS_KM]). */
    fun fetch(place: Place): MarineRaw {
        val lat = SeaPoint.round(place.lat)
        val lon = SeaPoint.round(place.lon)
        var raw = http.get(marineUrl(lat, lon))
        var report = MarineParser.parse(raw) ?: throw MarineProblem.SourceDown("unexpected answer")
        if (!report.hasSea) {
            val (sLat, sLon) = nearestSea(lat, lon) ?: throw MarineProblem.NoSeaNearby(SeaPoint.RINGS_KM.last().toInt())
            raw = http.get(marineUrl(sLat, sLon))
            report = MarineParser.parse(raw)?.takeIf { it.hasSea } ?: throw MarineProblem.NoSeaNearby(SeaPoint.RINGS_KM.last().toInt())
        }
        // Wind is extra: the page shows the sea without it when the weather source fails.
        val wind = runCatching { http.get(windUrl(report.seaLat, report.seaLon)) }.getOrNull()?.takeIf { MarineParser.wind(it) != null }
        return MarineRaw(raw, wind, SeaPoint.distanceKm(lat, lon, report.seaLat, report.seaLon))
    }

    /** The nearest point with sea data, ring by ring (one request per ring); null when none within the last ring. */
    private fun nearestSea(lat: Double, lon: Double): Pair<Double, Double>? {
        for (km in SeaPoint.RINGS_KM) {
            val ring = SeaPoint.ring(lat, lon, km).map { SeaPoint.round(it.first) to SeaPoint.round(it.second) }
            val found = MarineParser.parseMany(http.get(probeUrl(ring))).filterNotNull().filter { it.hasSea }
            found.minByOrNull { SeaPoint.distanceKm(lat, lon, it.seaLat, it.seaLon) }?.let { return it.seaLat to it.seaLon }
        }
        return null
    }

    /** Places named [query], most populous first as the source gives them. */
    fun search(query: String): List<Place> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val body = http.get("$GEOCODING?name=${URLEncoder.encode(q, "UTF-8")}&count=8&language=en&format=json")
        val results = runCatching { JsonParser.parseString(body).asJsonObject.getAsJsonArray("results") }.getOrNull() ?: return emptyList()
        return results.mapNotNull { e ->
            val o = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val lat = o.get("latitude")?.asDouble ?: return@mapNotNull null
            val lon = o.get("longitude")?.asDouble ?: return@mapNotNull null
            val parts = listOf("name", "admin1", "country").mapNotNull { k -> o.get(k)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() } }
            Place(parts.distinct().joinToString(", "), lat, lon)
        }
    }

    companion object {
        const val MARINE = "https://marine-api.open-meteo.com/v1/marine"
        const val WEATHER = "https://api.open-meteo.com/v1/forecast"
        const val GEOCODING = "https://geocoding-api.open-meteo.com/v1/search"
        fun marineUrl(lat: Double, lon: Double) = "$MARINE?latitude=$lat&longitude=$lon" +
            "&current=wave_height,wave_direction,wave_period,swell_wave_height,swell_wave_direction,swell_wave_period,sea_level_height_msl" +
            "&hourly=sea_level_height_msl&past_days=1&forecast_days=2&timezone=auto&timeformat=unixtime&cell_selection=sea"

        fun probeUrl(points: List<Pair<Double, Double>>) = "$MARINE?latitude=${points.joinToString(",") { it.first.toString() }}" +
            "&longitude=${points.joinToString(",") { it.second.toString() }}&current=sea_level_height_msl,wave_height&timeformat=unixtime&cell_selection=sea"

        fun windUrl(lat: Double, lon: Double) = "$WEATHER?latitude=$lat&longitude=$lon&current=wind_speed_10m,wind_direction_10m,wind_gusts_10m&timeformat=unixtime"
    }
}

/** [HttpGet] on OkHttp with short timeouts: a dead network ends in a [MarineProblem], not a wait. */
class OkHttpGet(private val client: OkHttpClient = DEFAULT) : HttpGet {
    override fun get(url: String): String {
        val response = try {
            client.newCall(Request.Builder().url(url).header("User-Agent", "pulsesquared").build()).execute()
        } catch (e: UnknownHostException) {
            throw MarineProblem.NoNetwork()
        } catch (e: ConnectException) {
            throw MarineProblem.NoNetwork()
        } catch (e: NoRouteToHostException) {
            throw MarineProblem.NoNetwork()
        } catch (e: IOException) {
            throw MarineProblem.SourceDown(e.message ?: "no answer")
        }
        response.use {
            if (!it.isSuccessful) throw MarineProblem.SourceDown("HTTP ${it.code}")
            return it.body?.string() ?: throw MarineProblem.SourceDown("empty answer")
        }
    }

    companion object {
        val DEFAULT: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
        }
    }
}

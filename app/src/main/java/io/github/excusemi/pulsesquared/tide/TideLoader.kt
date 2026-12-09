package io.github.excusemi.pulsesquared.tide

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/** The data shown for a place: the parsed report, the distance to its sea point, when it was fetched. */
data class TideData(val place: Place, val report: MarineReport, val distanceKm: Double, val fetchedAtMs: Long)

/** A load: the data (fresh or the last kept) and, when the source failed, why. */
data class TideLoad(val data: TideData?, val problem: MarineProblem?)

/**
 * The last answers per place (the raw JSON, parsed again when read), at most [KEEP] places, newest kept. A place is its
 * position rounded to about 1 km. Android-free.
 */
class MarineCache(private val kv: KeyValueStore) {
    fun get(place: Place): TideData? {
        val e = all().getAsJsonObject(key(place)) ?: return null
        val at = runCatching { e.get("at").asLong }.getOrNull() ?: return null
        val marine = e.get("marine")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
        val wind = e.get("wind")?.takeIf { it.isJsonPrimitive }?.asString
        val report = MarineParser.parse(marine, wind) ?: return null
        return TideData(place, report, e.get("km")?.asDouble ?: 0.0, at)
    }

    /** The place fetched last, with its data: what the watch drawing's tide graph shows. */
    fun newest(): TideData? {
        val (key, e) = all().entrySet().maxByOrNull { runCatching { it.value.asJsonObject.get("at").asLong }.getOrDefault(0) } ?: return null
        val (lat, lon) = key.split(',').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 } ?: return null
        val o = runCatching { e.asJsonObject }.getOrNull() ?: return null
        val marine = o.get("marine")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
        val report = MarineParser.parse(marine) ?: return null
        return TideData(Place("", lat, lon), report, o.get("km")?.asDouble ?: 0.0, runCatching { o.get("at").asLong }.getOrDefault(0))
    }

    fun put(place: Place, raw: MarineRaw, atMs: Long) {
        val all = all()
        all.add(key(place), JsonObject().apply {
            addProperty("at", atMs)
            addProperty("marine", raw.marine)
            raw.wind?.let { addProperty("wind", it) }
            addProperty("km", raw.distanceKm)
        })
        val keep = all.entrySet().sortedByDescending { runCatching { it.value.asJsonObject.get("at").asLong }.getOrDefault(0) }.take(KEEP).map { it.key }.toSet()
        all.keySet().filter { it !in keep }.forEach { all.remove(it) }
        kv.put(KEY, all.toString())
    }

    private fun all(): JsonObject = kv.get(KEY)?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() } ?: JsonObject()

    private fun key(p: Place) = "${SeaPoint.round(p.lat)},${SeaPoint.round(p.lon)}"

    companion object {
        const val KEY = "tide.marine_cache"
        const val KEEP = 4
    }
}

/**
 * Loads a place: the kept data while it is younger than [REFRESH_MS], else the source; when the source fails, the kept
 * data (any age) with the reason, so the page works offline with the last data and says how old it is.
 */
class TideLoader(
    private val source: (Place) -> MarineRaw,
    private val cache: MarineCache,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun load(place: Place): TideLoad {
        val kept = cache.get(place)
        val now = clock()
        if (kept != null && now - kept.fetchedAtMs in 0 until REFRESH_MS) return TideLoad(kept, null)
        return try {
            val raw = source(place)
            val report = MarineParser.parse(raw.marine, raw.wind) ?: throw MarineProblem.SourceDown("unexpected answer")
            cache.put(place, raw, now)
            TideLoad(TideData(place, report, raw.distanceKm, now), null)
        } catch (e: Exception) {
            TideLoad(kept, e as? MarineProblem ?: MarineProblem.SourceDown(e.message ?: e.javaClass.simpleName))
        }
    }

    companion object {
        const val REFRESH_MS = 30 * 60 * 1000L
    }
}

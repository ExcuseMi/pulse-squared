package io.github.excusemi.pulsesquared.surf

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.tide.Place
import io.github.excusemi.pulsesquared.tide.SeaPoint
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.LocalDate

/** The alert: on or off, its spot, the day of the last one sent. */
data class SurfAlertState(val on: Boolean = false, val spot: Place? = null, val lastDay: LocalDate? = null)

/**
 * What the surf alert keeps, in the app's key-value store as JSON. Android-free.
 * - [PREFS]: the alert's settings per spot (a spot is its position rounded to about 1 km).
 * - [ALERT]: on or off, for which spot, the day of the last alert.
 */
class SurfStore(private val kv: KeyValueStore) {
    fun prefs(spot: Place): SurfPrefs = obj(PREFS)?.getAsJsonObject(key(spot))?.let(::prefsOf) ?: SurfPrefs()

    fun setPrefs(spot: Place, p: SurfPrefs) {
        val all = obj(PREFS) ?: JsonObject()
        all.add(key(spot), JsonObject().apply {
            addProperty("phases", p.phases.joinToString(",") { it.name })
            addProperty("dir", p.direction.name)
            p.minWaveM?.let { addProperty("wave", it) }
            addProperty("from", p.fromMin)
            addProperty("to", p.toMin)
            addProperty("notify", p.notify.name)
            if (p.pattern != io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL) addProperty("pattern", p.pattern)
        })
        kv.put(PREFS, all.toString())
    }

    fun alert(): SurfAlertState = obj(ALERT)?.let { o ->
        SurfAlertState(
            on = runCatching { o.get("on").asBoolean }.getOrDefault(false),
            spot = o.getAsJsonObject("spot")?.let(::place),
            lastDay = runCatching { LocalDate.parse(o.get("last").asString) }.getOrNull(),
        )
    } ?: SurfAlertState()

    fun setAlert(a: SurfAlertState) = kv.put(ALERT, JsonObject().apply {
        addProperty("on", a.on)
        a.spot?.let { add("spot", placeJson(it)) }
        a.lastDay?.let { addProperty("last", it.toString()) }
    }.toString())

    private fun obj(k: String): JsonObject? = kv.get(k)?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }

    private fun prefsOf(o: JsonObject): SurfPrefs? = runCatching {
        val d = SurfPrefs()
        SurfPrefs(
            phases = o.get("phases")?.asString?.split(',')?.mapNotNull { n -> TidePhase.entries.firstOrNull { it.name == n } }?.toSet()?.ifEmpty { null } ?: d.phases,
            direction = o.get("dir")?.asString?.let { n -> TideDirection.entries.firstOrNull { it.name == n } } ?: d.direction,
            minWaveM = o.get("wave")?.asDouble,
            fromMin = o.get("from")?.asInt ?: d.fromMin,
            toMin = o.get("to")?.asInt ?: d.toMin,
            notify = o.get("notify")?.asString?.let { n -> NotifyAt.entries.firstOrNull { it.name == n } } ?: d.notify,
            pattern = o.get("pattern")?.asString ?: d.pattern,
        )
    }.getOrNull()

    private fun place(o: JsonObject): Place? = runCatching { Place(o.get("name").asString, o.get("lat").asDouble, o.get("lon").asDouble) }.getOrNull()

    private fun placeJson(p: Place) = JsonObject().apply { addProperty("name", p.name); addProperty("lat", p.lat); addProperty("lon", p.lon) }

    companion object {
        const val PREFS = "surf.prefs"
        const val ALERT = "surf.alert"

        fun key(p: Place) = "${SeaPoint.round(p.lat)},${SeaPoint.round(p.lon)}"
    }
}

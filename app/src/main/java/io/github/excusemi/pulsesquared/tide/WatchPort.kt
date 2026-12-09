package io.github.excusemi.pulsesquared.tide

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.security.MessageDigest
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStation
import org.avmedia.gshockapi.io.TideStationParser

/** The nearest spot as the page names it: a station, else the sea point, else nothing within [withinKm]. */
sealed interface Nearest {
    data class Station(val name: String, val km: Int) : Nearest
    data class SeaPoint(val lat: Double, val lon: Double, val withinKm: Int) : Nearest
    data class None(val withinKm: Int) : Nearest
}

/** A tide station and how far it is from a place. */
data class NearPort(val station: TideStation, val km: Double)

/** The nearest tide station (built in or the user's own constants) to a place. Android-free. */
object TidePorts {
    /** A station further than this is not called the nearest spot: the page names the sea point instead. */
    const val USABLE_KM = 50.0

    fun nearest(lat: Double, lon: Double, stations: List<TideStation>): NearPort? =
        stations.map { NearPort(it, SeaPoint.distanceKm(lat, lon, it.latitude, it.longitude)) }.minByOrNull { it.km }

    /** Stations in the port list: this many nearest. */
    const val PICK = 25

    /**
     * The port list: the [PICK] stations nearest to [here] (thousands are bundled), the person's own always in it;
     * without a position the eight stations of the library and the person's own.
     */
    fun pickList(here: Place?, stations: List<TideStation>, own: List<TideStation>): List<TideStation> {
        if (here == null) return org.avmedia.gshockapi.io.TideStations.ALL + own
        val nearest = stations.sortedBy { SeaPoint.distanceKm(here.lat, here.lon, it.latitude, it.longitude) }.take(PICK)
        return nearest + own.filter { o -> nearest.none { it.name == o.name } }
    }

    /** The nearest station within [USABLE_KM], else null. */
    fun usable(lat: Double, lon: Double, stations: List<TideStation>): NearPort? = nearest(lat, lon, stations)?.takeIf { it.km <= USABLE_KM }

    /** "Nearest: Oostende, 4 km"; with no station within 50 km the sea point by its position. The page words it. */
    fun nearestLine(near: NearPort?, seaLat: Double?, seaLon: Double?): Nearest = when {
        near != null && near.km <= USABLE_KM -> Nearest.Station(near.station.name, near.km.toInt())
        seaLat != null && seaLon != null -> Nearest.SeaPoint(seaLat, seaLon, USABLE_KM.toInt())
        else -> Nearest.None(USABLE_KM.toInt())
    }

    /** A short fingerprint of everything the record is built from: a regenerated or edited station is a different port. */
    fun hash(s: TideStation): String {
        val text = buildString {
            append(s.name).append('|').append(s.latitude).append('|').append(s.longitude).append('|').append(s.zoneQuarterHours).append('|').append(s.z0Cm)
            s.constants.toSortedMap().forEach { (k, c) -> append('|').append(k).append(':').append(c.amplitudeCm).append(':').append(c.phaseDeg) }
        }
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(6).joinToString("") { "%02x".format(it) }
    }
}

/** What this app last sent to a watch as its port: [auto] when it was the automatic (nearest) choice. */
data class SentPort(val name: String, val hash: String, val id: Int, val atMs: Long, val auto: Boolean)

/** [SentPort] per watch. */
class SentPortStore(private val watches: WatchStore) {
    fun get(watch: String): SentPort? {
        val raw = watches.get(watch, NAME)?.value ?: return null
        val o = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return null
        return runCatching {
            SentPort(o.get("name").asString, o.get("hash").asString, o.get("id").asInt, o.get("at").asLong, o.get("auto")?.asBoolean ?: false)
        }.getOrNull()
    }

    fun set(watch: String, p: SentPort) = watches.put(watch, NAME, JsonObject().apply {
        addProperty("name", p.name)
        addProperty("hash", p.hash)
        addProperty("id", p.id)
        addProperty("at", p.atMs)
        addProperty("auto", p.auto)
    }.toString())

    companion object {
        const val NAME = "tide.sent_port"
    }
}

/** The user's own stations (constants typed in), kept as their text after a send; a later one with the same name replaces it. */
class CustomStations(private val kv: KeyValueStore) {
    fun texts(): List<String> = runCatching { JsonParser.parseString(kv.get(KEY) ?: "[]").asJsonArray.map { it.asString } }.getOrDefault(emptyList())

    fun all(): List<TideStation> = texts().mapNotNull { (TideStationParser.parse(it) as? TideStationParser.Result.Ok)?.station }

    fun add(text: String) {
        val station = (TideStationParser.parse(text) as? TideStationParser.Result.Ok)?.station ?: return
        val kept = texts().filter { (TideStationParser.parse(it) as? TideStationParser.Result.Ok)?.station?.name != station.name }
        kv.put(KEY, JsonArray().apply { (kept + text).takeLast(KEEP).forEach { add(it) } }.toString())
    }

    companion object {
        const val KEY = "tide.custom_stations"
        const val KEEP = 10
    }
}

/** How the watch picks its one active port (the watch's own methods: APP split into automatic and chosen). */
enum class PortMethod { AUTOMATIC, CHOSEN, PRESET, OWN }

/** What the watch shows: [shown] for the row's value, [from] (where it came from) and since when, for the line below. The page words them. */
data class OnWatch(val shown: Shown, val from: From?, val sinceMs: Long?, val fromApp: Boolean) {
    sealed interface Shown {
        data class Named(val name: String) : Shown
        data object NotRead : Shown
        data object Unknown : Shown
        data class PresetPort(val port: Int) : Shown
        data class OwnPoint(val n: Int) : Shown
    }

    sealed interface From {
        data object SentNotRead : From
        data object ThisApp : From
        data object OtherApp : From
        data object Stored : From
        data class OwnPoint(val n: Int) : From
        data class Value(val v: Int) : From
    }
}

/** The rules between the watch's tide setting, what the app sent and the nearest station. Android-free. */
object WatchPortRules {
    const val DAY_MS = 24 * 60 * 60 * 1000L

    /** True when the watch's setting points at the port this app sent (or, not read yet, the app sent one). */
    private fun showsSent(setting: TideSettingCodec.Setting?, sent: SentPort?): Boolean =
        sent != null && (setting == null || (setting.source == TideSettingCodec.SOURCE_APP_PORT && setting.appPort == sent.id))

    /** The method the watch uses now; null while the setting was not read. */
    fun method(setting: TideSettingCodec.Setting?, sent: SentPort?): PortMethod? = when (setting?.source) {
        null -> null
        TideSettingCodec.SOURCE_PRESET -> PortMethod.PRESET
        1, 2, 3 -> PortMethod.OWN
        TideSettingCodec.SOURCE_APP_PORT -> if (showsSent(setting, sent) && sent!!.auto) PortMethod.AUTOMATIC else PortMethod.CHOSEN
        else -> null
    }

    /** "Oostende (from this app)" since it was sent; "Unknown (sent by another app)" for a port this app did not send. */
    fun onWatch(setting: TideSettingCodec.Setting?, sent: SentPort?, pointNames: List<String>): OnWatch = when (val s = setting?.source) {
        null -> if (sent != null) OnWatch(OnWatch.Shown.Named(sent.name), OnWatch.From.SentNotRead, sent.atMs, true) else OnWatch(OnWatch.Shown.NotRead, null, null, false)
        TideSettingCodec.SOURCE_APP_PORT -> if (showsSent(setting, sent)) OnWatch(OnWatch.Shown.Named(sent!!.name), OnWatch.From.ThisApp, sent.atMs, true)
            else OnWatch(OnWatch.Shown.Unknown, OnWatch.From.OtherApp, null, false)
        TideSettingCodec.SOURCE_PRESET -> OnWatch(OnWatch.Shown.PresetPort(setting.presetPort), OnWatch.From.Stored, null, false)
        1, 2, 3 -> pointNames.getOrNull(s - 1)?.takeIf { it.isNotBlank() }?.let { OnWatch(OnWatch.Shown.Named(it), OnWatch.From.OwnPoint(s), null, false) }
            ?: OnWatch(OnWatch.Shown.OwnPoint(s), null, null, false)
        else -> OnWatch(OnWatch.Shown.Unknown, OnWatch.From.Value(s), null, false)
    }

    /** The page offers "Set watch to <nearest>" when the watch does not show that station from this app. */
    fun offerSet(setting: TideSettingCodec.Setting?, sent: SentPort?, near: NearPort?): Boolean =
        near != null && near.km <= TidePorts.USABLE_KM && !(showsSent(setting, sent) && sent!!.hash == TidePorts.hash(near.station))

    /**
     * Automatic: the app sends the nearest station again when the phone is near another one, at most once a day and
     * only while the watch shows the port sent automatically by this app (another method chosen on the watch wins).
     */
    fun autoSendDue(setting: TideSettingCodec.Setting?, sent: SentPort?, near: NearPort?, nowMs: Long): Boolean =
        setting != null && method(setting, sent) == PortMethod.AUTOMATIC && near != null && near.km <= TidePorts.USABLE_KM &&
            sent!!.hash != TidePorts.hash(near.station) && nowMs - sent.atMs >= DAY_MS
}

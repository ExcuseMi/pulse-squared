package io.github.excusemi.pulsesquared.waypoints

import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PlaceCheck
import io.github.excusemi.pulsesquared.services.PhoneFix
import java.time.Instant
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** A position saved from the watch button: when, where, how precise (metres, null: not known) and its name (may be empty). */
data class Waypoint(val id: String, val time: Long, val lat: Double, val lon: Double, val accuracyM: Float? = null, val name: String = "")

/** Where the waypoints are kept, as one text ([WaypointStore]); null: none yet. */
interface WaypointMemory {
    fun load(): String?
    fun save(text: String)
}

/** The waypoints in [memory], newest first. Location data: on the phone and in its backup and export only. */
class WaypointStore(private val memory: WaypointMemory) {
    private val gson = com.google.gson.Gson()

    @Synchronized
    fun all(): List<Waypoint> = runCatching {
        gson.fromJson(memory.load() ?: return emptyList(), Array<Waypoint>::class.java)?.toList()
    }.getOrNull().orEmpty().filter { it.lat.isFinite() && it.lon.isFinite() }.map { it.copy(name = it.name.orEmpty()) }.sortedByDescending { it.time }

    fun count(): Int = all().size

    @Synchronized
    fun add(w: Waypoint) = write(listOf(w) + all().filter { it.id != w.id })

    @Synchronized
    fun remove(id: String) = write(all().filter { it.id != id })

    private fun write(list: List<Waypoint>) = memory.save(gson.toJson(list.sortedByDescending { it.time }.take(MAX)))

    companion object {
        /** Kept at most: the oldest goes when more are saved. */
        const val MAX = 500
    }
}

/** A waypoint's name: the person's place it is in (the smallest), else the street or area the phone's geocoder gives, else empty. */
object WaypointName {
    const val MAX = 40

    suspend fun of(lat: Double, lon: Double, places: List<Place>, street: suspend (Double, Double) -> String?): String {
        PlaceCheck.inside(places, lat, lon).minByOrNull { it.radiusM }?.let { return it.name.take(MAX) }
        val s = try { street(lat, lon) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        return s?.trim()?.take(MAX).orEmpty()
    }
}

/** How a press of "Save waypoint" ended: the waypoint saved, or why not (in English, for the log and Recent). */
sealed interface WaypointResult {
    data class Saved(val waypoint: Waypoint) : WaypointResult
    data class NotSaved(val why: String) : WaypointResult
}

/**
 * "Save waypoint" on the watch button: the phone's position ([locate]: a fresh fix within its own short wait, else one
 * up to about two minutes old), its name ([WaypointName]), kept in [store]; the watch buzzes once ([buzz] true: the
 * sent pattern, false: the failure pattern), and one App log line without coordinates or names. Android-free.
 */
class WaypointSaver(
    private val store: WaypointStore,
    private val granted: () -> Boolean,
    private val locate: suspend () -> PhoneFix?,
    private val places: () -> List<Place>,
    private val street: suspend (Double, Double) -> String?,
    private val buzz: suspend (Boolean) -> Unit,
    private val log: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    suspend fun save(): WaypointResult {
        val result = when {
            !granted() -> WaypointResult.NotSaved(io.github.excusemi.pulsesquared.log.StepReasons.NO_LOCATION)
            else -> {
                val fix = withTimeoutOrNull(LOCATE_MS) { runCatching { locate() }.getOrNull() }
                if (fix == null || !fix.lat.isFinite() || !fix.lon.isFinite()) WaypointResult.NotSaved(io.github.excusemi.pulsesquared.log.StepReasons.NO_POSITION)
                else {
                    val name = withTimeoutOrNull(NAME_MS) { WaypointName.of(fix.lat, fix.lon, runCatching(places).getOrDefault(emptyList()), street) }.orEmpty()
                    val w = Waypoint(newId(), now(), fix.lat, fix.lon, fix.accuracyM, name)
                    runCatching { store.add(w) }.fold({ WaypointResult.Saved(w) }, { WaypointResult.NotSaved("not stored (${it.javaClass.simpleName})") })
                }
            }
        }
        log(when (result) {
            is WaypointResult.Saved -> "Waypoint saved" + (result.waypoint.accuracyM?.let { " (accuracy ${Math.round(it)} m)" } ?: "")
            is WaypointResult.NotSaved -> "Waypoint not saved: ${result.why}"
        })
        runCatching { buzz(result is WaypointResult.Saved) }
        return result
    }

    companion object {
        /** The whole wait for a position: the lookup's own wait plus a margin. */
        const val LOCATE_MS = 15_000L
        const val NAME_MS = 12_000L
    }
}

/** The texts and links of a waypoint: a map app's geo: link, a web map link to share, GPX. Pure. */
object WaypointText {
    private fun n(d: Double) = String.format(Locale.ROOT, "%.6f", d)

    /** "52.07000, 4.30000": the coordinates shown small. */
    fun coordinates(w: Waypoint): String = String.format(Locale.ROOT, "%.5f, %.5f", w.lat, w.lon)

    /** Opens in a map app, with its name (or [fallback]) as the label. */
    fun geoUri(w: Waypoint, fallback: String): String {
        val label = java.net.URLEncoder.encode(w.name.ifBlank { fallback }, "UTF-8").replace("+", "%20")
        return "geo:${n(w.lat)},${n(w.lon)}?q=${n(w.lat)},${n(w.lon)}($label)"
    }

    /** What is shared: the name (or [fallback]) and a map link. */
    fun share(w: Waypoint, fallback: String): String =
        w.name.ifBlank { fallback } + "\n" + io.github.excusemi.pulsesquared.messages.MapLink.of(w.lat, w.lon)

    /** All [list] as GPX 1.1 waypoints, oldest first: position, time (UTC), name ([fallback] where none). */
    fun gpx(list: List<Waypoint>, fallback: String, creator: String = "Pulse Squared"): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"").append(esc(creator)).append("\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        list.sortedBy { it.time }.forEach { w ->
            append("  <wpt lat=\"").append(n(w.lat)).append("\" lon=\"").append(n(w.lon)).append("\">\n")
            append("    <time>").append(Instant.ofEpochMilli(w.time).toString()).append("</time>\n")
            append("    <name>").append(esc(w.name.ifBlank { fallback })).append("</name>\n")
            w.accuracyM?.let { append("    <desc>").append(String.format(Locale.ROOT, "accuracy %d m", Math.round(it))).append("</desc>\n") }
            append("  </wpt>\n")
        }
        append("</gpx>\n")
    }

    private fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
}

/** Where waypoints show: only for someone who uses them (some are saved, or the watch button saves them). Pure. */
object WaypointsSection {
    fun visible(count: Int, onButton: Boolean): Boolean = count > 0 || onButton
}

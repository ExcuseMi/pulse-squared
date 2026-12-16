package io.github.excusemi.pulsesquared.watch

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Where and when the phone last had a watch: [atMs] always; [lat], [lon] and [accuracyM] only with the location
 * permission and a fix; [place] when the phone could name it. [dropped]: the link dropped (else it connected).
 */
data class LastSeenPoint(
    val atMs: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val accuracyM: Float? = null,
    val place: String? = null,
    val dropped: Boolean = true,
) {
    val hasPlace: Boolean get() = lat != null && lon != null

    /** "Brussels" or "50.8467, 4.3525"; null without a position. */
    fun where(): String? = place?.takeIf { it.isNotBlank() }
        ?: if (lat != null && lon != null) String.format(java.util.Locale.US, "%.4f, %.4f", lat, lon) else null

    /** The map link (no map SDK, no account): a geo: URI with a pin. */
    fun geoUri(): String? = if (lat != null && lon != null) String.format(java.util.Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f", lat, lon, lat, lon) else null
}

/** The last [KEEP] points of each watch, in the app's storage only. Android-free. */
class LastSeenStore(private val store: WatchStore) {
    private val gson = Gson()
    private val type = object : TypeToken<List<LastSeenPoint>>() {}.type

    fun points(watch: String): List<LastSeenPoint> =
        store.get(watch, KEY)?.value?.let { runCatching { gson.fromJson<List<LastSeenPoint>>(it, type) }.getOrNull() }.orEmpty()

    fun last(watch: String): LastSeenPoint? = points(watch).maxByOrNull { it.atMs }

    /** Adds [p], in place of a point of the same moment (its position came); the oldest beyond [KEEP] go. */
    fun add(watch: String, p: LastSeenPoint) {
        if (watch.isBlank()) return
        val kept = (points(watch).filter { it.atMs != p.atMs } + p).sortedBy { it.atMs }.takeLast(KEEP)
        store.put(watch, KEY, gson.toJson(kept))
    }

    companion object {
        const val KEY = "last_seen"
        const val KEEP = 5
    }
}

/** A position of the phone: where, how sure (metres), and when it was taken (epoch ms; null: not known). */
data class PhoneFix(val lat: Double, val lon: Double, val accuracyM: Float?, val timeMs: Long? = null)

/**
 * Stores a [LastSeenPoint] when a watch's link drops or it connects: the time always, the phone's position only when
 * the location permission is given ([granted]) and a fix comes ([locate]), the place name when [placeOf] finds one.
 * The time is stored at once, before the fix (which can take seconds): a screen that reads it as the link ends shows
 * the link's end, not the connect before it. A drop after a drop (a kept session whose link dropped, then closes) is
 * not stored again: the first drop's time stays. [onWritten] after each write; [onStored] tells the app (an event). Android-free.
 */
class LastSeenRecorder(
    private val store: LastSeenStore,
    private val granted: () -> Boolean,
    private val locate: suspend () -> PhoneFix?,
    private val placeOf: suspend (Double, Double) -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onStored: (String, LastSeenPoint) -> Unit = { _, _ -> },
    private val onWritten: () -> Unit = {},
) {
    suspend fun record(watch: String, dropped: Boolean): LastSeenPoint? {
        if (watch.isBlank()) return null
        val at = clock()
        synchronized(lock) {
            if (dropped && store.last(watch)?.dropped == true) return null
            store.add(watch, LastSeenPoint(at, dropped = dropped))
        }
        onWritten()
        val fix = if (runCatching { granted() }.getOrDefault(false)) runCatching { locate() }.getOrNull() else null
        val place = fix?.let { f -> runCatching { placeOf(f.lat, f.lon) }.getOrNull() }
        val p = LastSeenPoint(at, fix?.lat, fix?.lon, fix?.accuracyM, place, dropped)
        if (p.lat != null || p.place != null) { store.add(watch, p); onWritten() }
        onStored(watch, p)
        return p
    }

    private companion object {
        val lock = Any()
    }
}

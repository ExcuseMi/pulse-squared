package io.github.excusemi.pulsesquared.runlocation

import io.github.excusemi.pulsesquared.history.RoutePointRow

/**
 * Which counted phone positions go on the workout's route: the first of each stretch, then one at least [MIN_GAP_MS]
 * and [MIN_STEP_M] after the last one kept. Pure.
 */
class RouteThinner {
    private var last: Fix? = null
    private var stretchMs = 0L

    /** The row to keep for [fix], or null; [newStretch]: a start, a resume or a link back (no line to the one before). */
    fun take(fix: Fix, newStretch: Boolean): RoutePointRow? {
        val prev = last
        if (!newStretch && prev != null) {
            if (fix.timeMs - prev.timeMs < MIN_GAP_MS) return null
            if (PhoneDistanceFilter.metersBetween(prev.lat, prev.lon, fix.lat, fix.lon) < MIN_STEP_M) return null
        } else {
            stretchMs = fix.timeMs
        }
        last = fix
        return RoutePointRow(fix.timeMs, stretchMs, fix.lat, fix.lon, fix.accuracyM)
    }

    fun reset() { last = null }

    companion object {
        const val MIN_GAP_MS = 3_000L
        const val MIN_STEP_M = 3.0
    }
}

/**
 * Keeps the route of a workout that uses the phone's GPS ([PhoneDistance]): the counted positions, thinned
 * ([RouteThinner]), written in batches to the watch's history ([sink]). The positions stay on the phone; the log gets
 * counts only.
 */
object RouteRecorder {
    /** Writes rows to the history of the watch; set when the app starts. */
    @Volatile var sink: ((watch: String, rows: List<RoutePointRow>) -> Unit)? = null
    /** After a session's last write: drops old positions no workout covers. */
    @Volatile var onSessionEnd: ((watch: String) -> Unit)? = null

    /** Written once this many wait. */
    const val BATCH = 20

    private val thinner = RouteThinner()
    private val pending = mutableListOf<RoutePointRow>()
    private var watch: String? = null
    private var kept = 0

    /** One counted position of [forWatch]'s workout. */
    @Synchronized
    fun onPosition(forWatch: String, fix: Fix, newStretch: Boolean) {
        if (watch != forWatch) { write(); watch = forWatch; kept = 0; thinner.reset() }
        val row = thinner.take(fix, newStretch) ?: return
        pending += row
        kept++
        if (pending.size >= BATCH) write()
    }

    /** A pause or the end: what waits is written. Returns how many positions this session kept so far. */
    @Synchronized
    fun flush(): Int { write(); return kept }

    /** The session ended: the rest is written, the next position starts a new count. Returns the session's count. */
    @Synchronized
    fun end(): Int {
        write()
        val n = kept
        watch?.let { w -> runCatching { onSessionEnd?.invoke(w) } }
        watch = null; kept = 0; thinner.reset()
        return n
    }

    private fun write() {
        val w = watch ?: return
        if (pending.isEmpty()) return
        val rows = pending.toList()
        pending.clear()
        runCatching { sink?.invoke(w, rows) }
    }

    /** Only for tests. */
    internal fun resetForTest() { pending.clear(); watch = null; kept = 0; thinner.reset(); sink = null; onSessionEnd = null }
}

package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.plugin.api.RoutePosition
import java.time.Instant

/** One position of the live route ([io.github.excusemi.pulsesquared.runlocation.LiveWorkout]); [timeMs] when it was there. */
data class RoutePoint(val lat: Double, val lon: Double, val timeMs: Long? = null) {
    fun position(): RoutePosition = RoutePosition(Instant.ofEpochMilli(timeMs ?: 0L), lat, lon)
}

/**
 * Which stored positions belong to a workout, and as which stretches: a pause or a gap in between is never joined by
 * a line. The map that draws them is the Workout routes plugin's ([io.github.excusemi.pulsesquared.plugin.api.WorkoutView]). Pure.
 */
object WorkoutRoute {
    /** The phone's and the watch's clocks differ a little: positions this close outside the workout still count. */
    const val SLACK_MS = 60_000L

    /** The time of [w] in which its phone positions lie (with [SLACK_MS]); null when its end is not known. */
    fun window(w: WorkoutRow): LongRange? {
        val end = w.endMs ?: w.totalSec?.takeIf { it > 0 }?.let { w.startMs + it * 1000L } ?: return null
        if (w.startMs <= 0 || end < w.startMs) return null
        return (w.startMs - SLACK_MS)..(end + SLACK_MS)
    }

    /** The phone's positions as stretches by [RoutePointRow.stretchMs], each in time order, the stretches too. */
    fun phoneStretches(rows: List<RoutePointRow>): List<List<RoutePosition>> =
        rows.sortedBy { it.timeMs }.groupBy { it.stretchMs }.toSortedMap().values
            .map { s -> s.map { RoutePosition(Instant.ofEpochMilli(it.timeMs), it.lat, it.lon, it.accuracyM?.toDouble()) } }

    /**
     * The watch's own positions (a watch with GPS) as stretches: a paused sample or one without a position ends one.
     * A sample's time is the workout's start and its elapsed time (the start when that is not known).
     */
    fun watchStretches(samples: List<WorkoutSampleRow>): List<List<RoutePosition>> {
        val out = mutableListOf<List<RoutePosition>>()
        var cur = mutableListOf<RoutePosition>()
        fun close() { if (cur.isNotEmpty()) out += cur; cur = mutableListOf() }
        for (s in samples.sortedBy { it.idx }) {
            val lat = s.latitude; val lon = s.longitude
            if (s.paused || lat == null || lon == null || !valid(lat, lon)) { close(); continue }
            cur += RoutePosition(Instant.ofEpochMilli(s.startMs + (s.elapsedSec ?: 0) * 1000L), lat, lon)
        }
        close()
        return out
    }

    /** 0,0 is what a watch without a fix writes. */
    private fun valid(lat: Double, lon: Double) = lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
}

package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.phoneevents.PlaceCheck
import io.github.excusemi.pulsesquared.plugin.api.RoutePosition

/**
 * One point of an exported workout: when, in which part of the route ([segment]: a pause or a gap starts a new one),
 * where (null without a route) and the watch's values at that time. Null is unknown, never 0. Cadence in steps per minute.
 */
data class TrackPoint(
    val timeMs: Long,
    val segment: Int = 0,
    val lat: Double? = null,
    val lon: Double? = null,
    val hr: Int? = null,
    val distanceM: Double? = null,
    val cadence: Int? = null,
)

/** One lap on the clock: [fromMs] until [toMs]; [lap] null for the single lap of a workout the watch kept no lap times for. */
data class TrackLap(val fromMs: Long, val toMs: Long, val lap: WorkoutLapRow?)

/** A lap's totals as the files write them; null is unknown. [timerSec] leaves pauses out, [elapsedSec] does not. */
data class LapTotals(val timerSec: Int, val elapsedSec: Int, val distanceM: Double?, val kcal: Long?, val hrAvg: Int?, val hrMax: Int?, val cadence: Int?)

/** A workout as a time line for the export files ([WorkoutFiles], [WorkoutFit]): its points and laps. */
class WorkoutTrack(val workout: WorkoutRow, val endMs: Long, val points: List<TrackPoint>, val laps: List<TrackLap>, val hasRoute: Boolean) {
    /** The workout's sport as the files name it. */
    val sport: TrackSport get() = TrackSport.of(workout.sport)

    /** Each lap's totals; the workout's energy is shared out by lap time (the watch keeps none per lap). */
    fun lapTotals(): List<LapTotals> {
        val timers = laps.map { l -> l.lap?.lapSec ?: workout.totalSec ?: ((l.toMs - l.fromMs) / 1000).toInt() }
        val sum = timers.sum()
        var given = 0L
        return laps.mapIndexed { i, l ->
            val kcal = workout.kcal?.let { k ->
                if (i == laps.lastIndex || sum <= 0) k - given else (k * timers[i] / sum).also { given += it }
            }
            val lap = l.lap
            LapTotals(
                timerSec = timers[i], elapsedSec = ((l.toMs - l.fromMs) / 1000).toInt(),
                distanceM = (if (lap != null) lap.distance else workout.distance)?.takeIf { it > 0 }?.times(1000),
                kcal = kcal?.coerceAtLeast(0),
                hrAvg = if (lap != null) lap.hrAvg else workout.hrAvg,
                hrMax = if (lap != null) lap.hrMax else workout.hrMax,
                cadence = (if (lap != null) lap.cadence else workout.cadenceAvg)?.takeIf { it > 0 },
            )
        }
    }

    companion object {
        /**
         * The time line of [w]. With a [route] (the phone's positions, else the watch's own) its positions are the
         * points, and heart rate and cadence come from the sample nearest in time, the distance from the samples'
         * distance in between (else the route's own length). Without one the samples are the points.
         */
        fun of(w: WorkoutRow, laps: List<WorkoutLapRow>, samples: List<WorkoutSampleRow>, route: List<List<RoutePosition>>): WorkoutTrack {
            val timed = samples.filter { it.elapsedSec != null && it.elapsedSec >= 0 }.sortedBy { it.elapsedSec }
            val lastSec = timed.lastOrNull()?.elapsedSec ?: 0
            val endMs = w.endMs?.takeIf { it > w.startMs } ?: (w.startMs + 1000L * maxOf(w.totalSec ?: 0, lastSec))
            fun at(s: WorkoutSampleRow) = w.startMs + s.elapsedSec!! * 1000L
            val steps = timed.zipWithNext { a, b -> b.elapsedSec!! - a.elapsedSec!! }.filter { it > 0 }.sorted()
            val usual = steps.getOrNull(steps.size / 2) ?: 10
            val near = maxOf(15, usual * 3 / 2) * 1000L
            val running = timed.filter { !it.paused }
            val hr = Series.of(running.mapNotNull { s -> s.hr?.takeIf { it in 1..254 }?.let { at(s) to it.toDouble() } })
            val cadence = Series.of(running.mapNotNull { s -> s.cadence?.takeIf { it > 0 }?.let { at(s) to it.toDouble() } })
            val distance = Series.of(timed.mapNotNull { s -> s.totalDistance?.takeIf { it >= 0 }?.let { at(s) to it * 1000 } })

            val parts = route.map { p -> p.filter { it.time.toEpochMilli() in w.startMs..endMs } }.filter { it.isNotEmpty() }
            val points = if (parts.isNotEmpty()) {
                var walked = 0.0
                var prev: RoutePosition? = null
                parts.flatMapIndexed { seg, part ->
                    part.map { p ->
                        prev?.let { walked += PlaceCheck.distanceM(it.latitude, it.longitude, p.latitude, p.longitude) }
                        prev = p
                        val t = p.time.toEpochMilli()
                        TrackPoint(t, seg, p.latitude, p.longitude, hr.nearest(t, near)?.toInt(),
                            if (distance.isEmpty()) walked else distance.along(t), cadence.nearest(t, near)?.toInt())
                    }
                }
            } else {
                timed.map { s ->
                    val ok = s.latitude != null && s.longitude != null && !(s.latitude == 0.0 && s.longitude == 0.0) &&
                        s.latitude in -90.0..90.0 && s.longitude in -180.0..180.0
                    TrackPoint(at(s), 0, s.latitude.takeIf { ok }, s.longitude.takeIf { ok }, s.hr?.takeIf { it in 1..254 },
                        s.totalDistance?.takeIf { it >= 0 }?.times(1000), s.cadence?.takeIf { it > 0 })
                }
            }
            return WorkoutTrack(w, endMs, monotonic(points), lapsOf(w, laps, samples, endMs), parts.isNotEmpty())
        }

        /** A distance never goes back (a watch's rounding, two samples of the same second). */
        private fun monotonic(points: List<TrackPoint>): List<TrackPoint> {
            var top = 0.0
            return points.map { p -> p.distanceM?.let { d -> top = maxOf(top, d); p.copy(distanceM = top) } ?: p }
        }

        /** The laps on the samples' clock: lap times added up, pauses put in where they fall; the last lap ends with the workout. */
        private fun lapsOf(w: WorkoutRow, laps: List<WorkoutLapRow>, samples: List<WorkoutSampleRow>, endMs: Long): List<TrackLap> {
            val timedLaps = laps.sortedBy { it.idx }.takeWhile { it.lapSec != null && it.lapSec > 0 }
            if (timedLaps.isEmpty()) return listOf(TrackLap(w.startMs, endMs, null))
            val totalSec = ((endMs - w.startMs) / 1000).toInt()
            val pauses = WorkoutChartModel.pauses(samples, w.totalSec)
            var active = 0
            var from = w.startMs
            return timedLaps.mapIndexed { i, l ->
                active += l.lapSec!!
                val to = if (i == timedLaps.lastIndex) endMs else minOf(endMs, w.startMs + 1000L * WorkoutChartModel.clock(active, totalSec, pauses))
                TrackLap(from, maxOf(from, to), l).also { from = it.toMs }
            }
        }
    }

    /** Values by time, sorted. */
    private class Series(val times: LongArray, val values: DoubleArray) {
        fun isEmpty() = times.isEmpty()

        /** The value nearest to [t], when one lies within [within] ms. */
        fun nearest(t: Long, within: Long): Double? {
            if (times.isEmpty()) return null
            val i = java.util.Arrays.binarySearch(times, t).let { if (it >= 0) it else -it - 1 }
            val best = listOf(i - 1, i).filter { it in times.indices }.minByOrNull { kotlin.math.abs(times[it] - t) } ?: return null
            return values[best].takeIf { kotlin.math.abs(times[best] - t) <= within }
        }

        /** The value at [t] on the line between the values around it; the first or last one outside them. */
        fun along(t: Long): Double {
            val i = java.util.Arrays.binarySearch(times, t)
            if (i >= 0) return values[i]
            val after = -i - 1
            if (after == 0) return values.first()
            if (after >= times.size) return values.last()
            val a = after - 1
            val share = (t - times[a]).toDouble() / (times[after] - times[a])
            return values[a] + (values[after] - values[a]) * share
        }

        companion object {
            fun of(pairs: List<Pair<Long, Double>>): Series {
                val sorted = pairs.sortedBy { it.first }.distinctBy { it.first }
                return Series(LongArray(sorted.size) { sorted[it].first }, DoubleArray(sorted.size) { sorted[it].second })
            }
        }
    }
}

/** The sport as the export files know it; [fitSport] and [fitSub] are the FIT profile's numbers. */
enum class TrackSport(val tcx: String, val gpx: String, val fitSport: Int, val fitSub: Int = 0) {
    RUNNING("Running", "running", 1), TREADMILL("Running", "running", 1, 1), TRAIL("Running", "running", 1, 3),
    WALKING("Other", "walking", 11), BIKING("Biking", "cycling", 2), POOL("Other", "swimming", 5, 17),
    OPEN_WATER("Other", "swimming", 5, 18), GYM("Other", "training", 10), HIKING("Other", "hiking", 17), OTHER("Other", "other", 0);

    /** Cadence in the files: a bike's as it is, the others' in strides (half the steps) as FIT and Garmin's TCX count it. */
    fun cadence(spm: Int): Int = if (this == BIKING) spm else (spm + 1) / 2

    companion object {
        /** By the stored workout's sport number ([io.github.excusemi.pulsesquared.i18n.LibraryNames]). */
        fun of(sport: Int): TrackSport = when (sport) {
            1, 3 -> RUNNING
            2 -> TREADMILL
            4 -> TRAIL
            5, 6, 7 -> WALKING
            8 -> BIKING
            9 -> POOL
            10 -> OPEN_WATER
            11 -> GYM
            12 -> HIKING
            else -> OTHER
        }
    }
}

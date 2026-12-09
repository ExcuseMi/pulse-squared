package io.github.excusemi.pulsesquared.history

import kotlin.math.abs

/** One run's average stride for the trend; [walking] for a walk (its stride is shorter than a run's). */
data class StridePoint(val startMs: Long, val cm: Int, val walking: Boolean)

/** One run with both the watch's distance and a good phone GPS route: how far apart they are ([diff], +0.07 = the watch 7 % more). */
data class DistanceCheck(val startMs: Long, val sport: Int, val watchKm: Double, val gpsKm: Double) {
    val diff: Double get() = (watchKm - gpsKm) / gpsKm
}

/** The watch measured [percent] % more ([over]) or less than GPS on its last [runs] runs; [latestStartMs] and [latestSport] the newest of them. */
data class StrideHint(val runs: Int, val percent: Int, val over: Boolean, val latestStartMs: Long, val latestSport: Int) {
    /** Stays the same while no newer run joins: the hint's App line is written once per value. */
    val key: String get() = "$latestStartMs:$latestSport:$runs:${if (over) "+" else "-"}"
}

/** What the stride parts show: the trend's runs, oldest first, and the hint to reset (null: none). */
data class StrideUi(val trend: List<StridePoint> = emptyList(), val hint: StrideHint? = null)

/**
 * The stride the watch learned, seen from the stored workouts: the trend of the average stride per run, and whether the
 * watch's distance keeps differing from the phone's GPS the same way (then resetting the stride lets it learn again). Pure
 * apart from [load].
 */
object StrideReview {
    const val TREND_DAYS = 90
    const val TREND_MAX = 20
    /** The trend shows from this many runs with a stride; the hint needs this many runs in a row. */
    const val MIN_RUNS = 3

    val RUNNING = setOf(1, 2, 3, 4)
    val WALKING = setOf(5, 6, 7)
    /** Running and walking outside: a treadmill has no route to compare with. */
    val OUTDOOR = setOf(1, 3, 4, 5, 7)

    /** A route shorter than this says too little about a few percent. */
    const val MIN_GPS_KM = 1.0
    /** The middle accuracy of the route's positions must be this good. */
    const val MAX_MEDIAN_ACCURACY_M = 15f
    /** Two positions of one stretch this far apart in time and distance: the GPS was lost while moving. */
    const val LOST_MS = 30_000L
    const val LOST_M = 100.0
    /** The route must cover this share of the workout's time. */
    const val MIN_COVER = 0.8
    /** The watch and GPS differ by more than this share. */
    const val LIMIT = 0.05

    private const val DAY_MS = 86_400_000L

    /** The runs with an average stride in the last [TREND_DAYS] days, at most [TREND_MAX], oldest first. */
    fun trend(workouts: List<WorkoutRow>, nowMs: Long): List<StridePoint> =
        workouts.asSequence()
            .filter { (it.sport in RUNNING || it.sport in WALKING) && (it.strideAvg ?: 0) > 0 && it.startMs >= nowMs - TREND_DAYS * DAY_MS && it.startMs <= nowMs }
            .sortedBy { it.startMs }.toList().takeLast(TREND_MAX)
            .map { StridePoint(it.startMs, it.strideAvg!!, it.sport in WALKING) }

    /**
     * The km of the phone's route ([points] of one workout, any order), only when the GPS was good: the positions' middle
     * accuracy at most [MAX_MEDIAN_ACCURACY_M] (unknown accuracy is not good), no stretch with a jump of [LOST_M] after
     * [LOST_MS] without a position, the route covering [MIN_COVER] of [totalSec], and at least [MIN_GPS_KM]. Else null.
     */
    fun gpsKm(points: List<RoutePointRow>, totalSec: Int?): Double? {
        if (points.size < 2) return null
        val acc = points.mapNotNull { it.accuracyM }.sorted()
        if (acc.size < points.size / 2 || acc.isEmpty() || acc[acc.size / 2] > MAX_MEDIAN_ACCURACY_M) return null
        var m = 0.0
        for (s in points.sortedBy { it.timeMs }.groupBy { it.stretchMs }.values) {
            for (i in 1 until s.size) {
                val step = metres(s[i - 1], s[i])
                if (s[i].timeMs - s[i - 1].timeMs > LOST_MS && step > LOST_M) return null
                m += step
            }
        }
        val span = points.maxOf { it.timeMs } - points.minOf { it.timeMs }
        if (totalSec == null || totalSec <= 0 || span < MIN_COVER * totalSec * 1000) return null
        return (m / 1000).takeIf { it >= MIN_GPS_KM }
    }

    /** The comparison of one outdoor run with its phone route; null without a watch distance or good GPS. */
    fun check(w: WorkoutRow, points: List<RoutePointRow>): DistanceCheck? {
        if (w.sport !in OUTDOOR) return null
        val km = w.distance?.takeIf { it > 0 } ?: return null
        val gps = gpsKm(points, w.totalSec) ?: return null
        return DistanceCheck(w.startMs, w.sport, km, gps)
    }

    /**
     * The hint from the compared runs: the newest ones in a row that all differ by more than [LIMIT] the same way (the
     * watch over, or under), at least [MIN_RUNS] of them. A newer run within the limit or the other way ends the row, so
     * differences both ways give no hint. Percent: the average of the row, rounded.
     */
    fun hint(checks: List<DistanceCheck>): StrideHint? {
        val newest = checks.sortedByDescending { it.startMs }
        val first = newest.firstOrNull() ?: return null
        if (abs(first.diff) <= LIMIT) return null
        val over = first.diff > 0
        val row = newest.takeWhile { abs(it.diff) > LIMIT && (it.diff > 0) == over }
        if (row.size < MIN_RUNS) return null
        val pct = Math.round(row.map { abs(it.diff) }.average() * 100).toInt()
        return StrideHint(row.size, pct, over, first.startMs, first.sport)
    }

    /** The trend and the hint from the stored workouts; runs before [resetAtMs] (the last stride reset) are not compared. Blocking. */
    fun load(dao: HistoryDao, nowMs: Long, resetAtMs: Long): StrideUi {
        val all = dao.allWorkouts()
        val from = maxOf(resetAtMs, nowMs - TREND_DAYS * DAY_MS)
        val checks = all.filter { it.sport in OUTDOOR && it.startMs >= from && (it.distance ?: 0.0) > 0 }
            .sortedByDescending { it.startMs }.take(TREND_MAX)
            .mapNotNull { w -> check(w, runCatching { dao.routePointsOf(w) }.getOrDefault(emptyList())) }
        return StrideUi(trend(all, nowMs), hint(checks))
    }

    private fun metres(a: RoutePointRow, b: RoutePointRow): Double {
        val k = 111_320.0
        val dx = (b.lon - a.lon) * k * kotlin.math.cos(Math.toRadians((a.lat + b.lat) / 2))
        val dy = (b.lat - a.lat) * k
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}

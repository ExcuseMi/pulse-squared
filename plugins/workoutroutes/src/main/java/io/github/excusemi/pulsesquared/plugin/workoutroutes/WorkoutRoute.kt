package io.github.excusemi.pulsesquared.plugin.workoutroutes

import io.github.excusemi.pulsesquared.plugin.api.RoutePosition
import io.github.excusemi.pulsesquared.plugin.api.WorkoutView

/**
 * One position on a route map; [timeMs] when it was there (null: not known), [untilMs] the end of a stay
 * ([WorkoutRoute.settle]: standing still in one place).
 */
data class RoutePoint(val lat: Double, val lon: Double, val timeMs: Long? = null, val untilMs: Long? = null)

/** Metres between two positions (flat earth: fine for the steps of a route). */
fun metres(a: RoutePoint, b: RoutePoint): Double {
    val k = 111_320.0
    val dx = (b.lon - a.lon) * k * kotlin.math.cos(Math.toRadians((a.lat + b.lat) / 2))
    val dy = (b.lat - a.lat) * k
    return kotlin.math.sqrt(dx * dx + dy * dy)
}

/**
 * The route of one workout, as stretches: a pause or a gap in between is not drawn as a line. Pure. From the phone's
 * positions ([WorkoutView.phoneRoute]), else from the watch's own ([fromPhone] false).
 */
data class WorkoutRoute(val stretches: List<List<RoutePoint>>, val fromPhone: Boolean = true) {
    val start: RoutePoint get() = stretches.first().first()
    val end: RoutePoint get() = stretches.last().last()
    val points: List<RoutePoint> get() = stretches.flatten()

    companion object {
        /** Positions that all stay within this many metres of their middle ... */
        const val STILL_M = 20.0
        /** ... for this long (or, without times, this many positions) are a stay: one position, not a scribble. */
        const val STILL_MS = 60_000L
        const val STILL_POINTS = 25
        /** ... and that got no further than this (the middles of its first and last quarter): a slow walk does. */
        const val STILL_NET_M = 10.0

        /** The route of a past workout as the app gave it: the phone's stretches, else the watch's; null without a line. */
        fun of(view: WorkoutView): WorkoutRoute? =
            of(view.phoneRoute.map(::points), fromPhone = true) ?: of(view.watchRoute.map(::points), fromPhone = false)

        /** Each stretch with its stays [settle]d; a stretch of one position is left out; null when none is left. */
        fun of(stretches: List<List<RoutePoint>>, fromPhone: Boolean = true): WorkoutRoute? =
            stretches.map(::settle).filter { it.size >= 2 }.takeIf { it.isNotEmpty() }?.let { WorkoutRoute(it, fromPhone) }

        fun points(s: List<RoutePosition>): List<RoutePoint> = s.map(::point)

        fun point(p: RoutePosition): RoutePoint = RoutePoint(p.latitude, p.longitude, p.time.toEpochMilli())

        /**
         * A stretch with each stay in one place (GPS drift inside a shop: positions a few metres apart in every
         * direction, a blob of thick line on the map) made one position, their middle, with the stay's start and end
         * time. A stay: [STILL_MS] or more of positions each within [STILL_M] of the middle of those before it, with
         * little net movement: the middle of its first quarter and of its last quarter within [STILL_NET_M] of each other
         * (a slow walk stays near the running middle for a minute, yet gets somewhere). A walk, even a slow one, or a
         * wait at a traffic light, is kept as it is. Pure.
         */
        fun settle(points: List<RoutePoint>): List<RoutePoint> {
            val out = ArrayList<RoutePoint>(points.size)
            var weight = 0
            var i = 0
            while (i < points.size) {
                val a = points[i]
                var lat = a.lat; var lon = a.lon
                var j = i
                while (j + 1 < points.size) {
                    val n = j - i + 1
                    if (metres(RoutePoint(lat / n, lon / n), points[j + 1]) > STILL_M) break
                    j++; lat += points[j].lat; lon += points[j].lon
                }
                val b = points[j]
                val n = j - i + 1
                val still = n >= 3 && (if (a.timeMs != null && b.timeMs != null) b.timeMs - a.timeMs >= STILL_MS else n >= STILL_POINTS) &&
                    netMetres(points.subList(i, j + 1)) <= STILL_NET_M
                if (still) {
                    val here = RoutePoint(lat / n, lon / n, a.timeMs, b.timeMs)
                    // Drift that left the middle a moment and came back: one stay with the one before, the few
                    // positions between them (each within twice the reach) dropped.
                    var k = out.lastIndex
                    while (k >= 0 && out[k].untilMs == null && metres(out[k], here) <= 2 * STILL_M) k--
                    val prev = out.getOrNull(k)
                    if (prev?.untilMs != null && metres(prev, here) <= STILL_M) {
                        while (out.lastIndex > k) out.removeAt(out.lastIndex)
                        val m = weight; val t = m + n
                        out[k] = RoutePoint((prev.lat * m + lat) / t, (prev.lon * m + lon) / t, prev.timeMs, b.timeMs)
                        weight = t
                    } else {
                        out += here; weight = n
                    }
                    i = j + 1
                } else {
                    val prev = out.lastOrNull()
                    // Still around the stay just before (drift at its edge, the first steps away): part of it.
                    if (prev?.untilMs != null && metres(prev, a) <= STILL_M) out[out.lastIndex] = prev.copy(untilMs = a.timeMs ?: prev.untilMs)
                    else out += a
                    i++
                }
            }
            return out
        }

        /** How far [run] got: between the middle of its first quarter and of its last quarter. */
        internal fun netMetres(run: List<RoutePoint>): Double {
            val q = maxOf(1, run.size / 4)
            fun mid(s: List<RoutePoint>) = RoutePoint(s.sumOf { it.lat } / s.size, s.sumOf { it.lon } / s.size)
            return metres(mid(run.take(q)), mid(run.takeLast(q)))
        }
    }
}

/** The route so far of the workout that runs now, and where the phone is ([current], null before the first fix). */
data class LiveRoute(val stretches: List<List<RoutePoint>>, val current: RoutePoint?) {
    /** The route to draw: the last stretch runs on to the dot. Null with nothing to draw yet. */
    fun drawn(): WorkoutRoute? {
        val here = current ?: return null
        val lines = stretches.filter { it.isNotEmpty() }
        val joined = if (lines.isEmpty()) listOf(listOf(here)) else lines.dropLast(1) + listOf(lines.last().let { if (it.last() == here) it else it + here })
        return WorkoutRoute(joined)
    }

    companion object {
        fun of(view: WorkoutView): LiveRoute = LiveRoute(view.phoneRoute.map(WorkoutRoute::points), view.current?.let(WorkoutRoute::point))
    }
}

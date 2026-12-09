package io.github.excusemi.pulsesquared.tide

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Distances and the search rings for the nearest sea point. Android-free. */
object SeaPoint {
    private const val EARTH_KM = 6371.0

    /** The rings searched around an inland place, nearest first (km). */
    val RINGS_KM = listOf(25.0, 50.0, 100.0, 200.0, 400.0)

    /** Points per ring: every 30 degrees. */
    const val BEARINGS = 12

    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * EARTH_KM * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** The point [km] from ([lat], [lon]) towards [bearingDeg]. */
    fun offset(lat: Double, lon: Double, km: Double, bearingDeg: Double): Pair<Double, Double> {
        val d = km / EARTH_KM
        val b = Math.toRadians(bearingDeg)
        val p1 = Math.toRadians(lat)
        val l1 = Math.toRadians(lon)
        val p2 = asin(sin(p1) * cos(d) + cos(p1) * sin(d) * cos(b))
        val l2 = l1 + atan2(sin(b) * sin(d) * cos(p1), cos(d) - sin(p1) * sin(p2))
        return Math.toDegrees(p2) to ((Math.toDegrees(l2) + 540) % 360 - 180)
    }

    fun ring(lat: Double, lon: Double, km: Double): List<Pair<Double, Double>> =
        (0 until BEARINGS).map { offset(lat, lon, km, it * 360.0 / BEARINGS) }

    /** A position rounded to two decimals (about 1 km): what is sent to the source and keys the cache. */
    fun round(v: Double): Double = (v * 100).roundToInt() / 100.0

    /** The 16-point compass index (0 = N, 4 = E) of "from" degrees, for the compass word the page shows (N, NNE, ...). */
    fun compassIndex(deg: Double): Int = (((deg % 360) + 360) % 360 / 22.5).roundToInt() % 16
}

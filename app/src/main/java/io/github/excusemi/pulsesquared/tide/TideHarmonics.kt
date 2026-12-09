package io.github.excusemi.pulsesquared.tide

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import org.avmedia.gshockapi.io.TideStation

/**
 * The sea level from a station's harmonic constants (amplitude in cm, Greenwich phase lag g in degrees, as TICON and
 * NOAA give them): h = sum f A cos(V + u - g), with V the astronomical argument (Doodson numbers on tau, s, h, p, N, p'
 * and a phase of 0, 90, 180 or 270 degrees) and f, u the nodal corrections. Shallow water and compound constituents are
 * sums of the main ones. The level is against the station's mean level (MSL for TICON). Android-free.
 */
object TideHarmonics {
    private enum class Nodal { NONE, M2, M3, O1, K1, K2, J1, OO1, MM, MF, L2 }

    private class Main(val d: IntArray, val phase: Double, val nodal: Nodal)

    private val MAIN: Map<String, Main> = mapOf(
        "Sa" to Main(intArrayOf(0, 0, 1, 0, 0, -1), 0.0, Nodal.NONE),
        "Ssa" to Main(intArrayOf(0, 0, 2, 0, 0, 0), 0.0, Nodal.NONE),
        "Mm" to Main(intArrayOf(0, 1, 0, -1, 0, 0), 0.0, Nodal.MM),
        "Mf" to Main(intArrayOf(0, 2, 0, 0, 0, 0), 0.0, Nodal.MF),
        "2Q1" to Main(intArrayOf(1, -3, 0, 2, 0, 0), -90.0, Nodal.O1),
        "sigma1" to Main(intArrayOf(1, -3, 2, 0, 0, 0), -90.0, Nodal.O1),
        "Q1" to Main(intArrayOf(1, -2, 0, 1, 0, 0), -90.0, Nodal.O1),
        "rho1" to Main(intArrayOf(1, -2, 2, -1, 0, 0), -90.0, Nodal.O1),
        "O1" to Main(intArrayOf(1, -1, 0, 0, 0, 0), -90.0, Nodal.O1),
        "M1" to Main(intArrayOf(1, 0, 0, 1, 0, 0), 90.0, Nodal.NONE),
        "chi1" to Main(intArrayOf(1, 0, 2, -1, 0, 0), 90.0, Nodal.J1),
        "pi1" to Main(intArrayOf(1, 1, -3, 0, 0, 1), -90.0, Nodal.NONE),
        "P1" to Main(intArrayOf(1, 1, -2, 0, 0, 0), -90.0, Nodal.NONE),
        "S1" to Main(intArrayOf(1, 1, -1, 0, 0, 0), 180.0, Nodal.NONE),
        "K1" to Main(intArrayOf(1, 1, 0, 0, 0, 0), 90.0, Nodal.K1),
        "psi1" to Main(intArrayOf(1, 1, 1, 0, 0, -1), 90.0, Nodal.NONE),
        "phi1" to Main(intArrayOf(1, 1, 2, 0, 0, 0), 90.0, Nodal.NONE),
        "theta1" to Main(intArrayOf(1, 2, -2, 1, 0, 0), 90.0, Nodal.J1),
        "J1" to Main(intArrayOf(1, 2, 0, -1, 0, 0), 90.0, Nodal.J1),
        "OO1" to Main(intArrayOf(1, 3, 0, 0, 0, 0), 90.0, Nodal.OO1),
        "2N2" to Main(intArrayOf(2, -2, 0, 2, 0, 0), 0.0, Nodal.M2),
        "mu2" to Main(intArrayOf(2, -2, 2, 0, 0, 0), 0.0, Nodal.M2),
        "N2" to Main(intArrayOf(2, -1, 0, 1, 0, 0), 0.0, Nodal.M2),
        "nu2" to Main(intArrayOf(2, -1, 2, -1, 0, 0), 0.0, Nodal.M2),
        "M2" to Main(intArrayOf(2, 0, 0, 0, 0, 0), 0.0, Nodal.M2),
        "lambda2" to Main(intArrayOf(2, 1, -2, 1, 0, 0), 180.0, Nodal.M2),
        "L2" to Main(intArrayOf(2, 1, 0, -1, 0, 0), 180.0, Nodal.L2),
        "T2" to Main(intArrayOf(2, 2, -3, 0, 0, 1), 0.0, Nodal.NONE),
        "S2" to Main(intArrayOf(2, 2, -2, 0, 0, 0), 0.0, Nodal.NONE),
        "R2" to Main(intArrayOf(2, 2, -1, 0, 0, -1), 180.0, Nodal.NONE),
        "K2" to Main(intArrayOf(2, 2, 0, 0, 0, 0), 0.0, Nodal.K2),
        "M3" to Main(intArrayOf(3, 0, 0, 0, 0, 0), 180.0, Nodal.M3),
    )

    /** Compound constituents as sums of main ones (V and u add, f multiplies). */
    private val COMPOUND: Map<String, List<Pair<String, Int>>> = mapOf(
        "MSf" to listOf("S2" to 1, "M2" to -1),
        "MP1" to listOf("M2" to 1, "P1" to -1),
        "SO1" to listOf("S2" to 1, "O1" to -1),
        "OQ2" to listOf("O1" to 1, "Q1" to 1),
        "OP2" to listOf("O1" to 1, "P1" to 1),
        "MNS2" to listOf("M2" to 1, "N2" to 1, "S2" to -1),
        "MKS2" to listOf("M2" to 1, "K2" to 1, "S2" to -1),
        "MSN2" to listOf("M2" to 1, "S2" to 1, "N2" to -1),
        "KJ2" to listOf("K1" to 1, "J1" to 1),
        "2SM2" to listOf("S2" to 2, "M2" to -1),
        "MO3" to listOf("M2" to 1, "O1" to 1),
        "SO3" to listOf("S2" to 1, "O1" to 1),
        "MK3" to listOf("M2" to 1, "K1" to 1),
        "SK3" to listOf("S2" to 1, "K1" to 1),
        "MN4" to listOf("M2" to 1, "N2" to 1),
        "M4" to listOf("M2" to 2),
        "SN4" to listOf("S2" to 1, "N2" to 1),
        "MS4" to listOf("M2" to 1, "S2" to 1),
        "MK4" to listOf("M2" to 1, "K2" to 1),
        "S4" to listOf("S2" to 2),
        "SK4" to listOf("S2" to 1, "K2" to 1),
        "2MN6" to listOf("M2" to 2, "N2" to 1),
        "M6" to listOf("M2" to 3),
        "MSN6" to listOf("M2" to 1, "S2" to 1, "N2" to 1),
        "2MS6" to listOf("M2" to 2, "S2" to 1),
        "2MK6" to listOf("M2" to 2, "K2" to 1),
        "2SM6" to listOf("S2" to 2, "M2" to 1),
        "MSK6" to listOf("M2" to 1, "S2" to 1, "K2" to 1),
    )

    /** True for a constituent name this predictor knows (the canonical names of the watch record). */
    fun knows(name: String): Boolean = name in MAIN || name in COMPOUND

    /** True when the station carries enough to predict: M2 at least. */
    fun canPredict(s: TideStation): Boolean = (s.constants["M2"]?.amplitudeCm ?: 0.0) > 0.0

    /** The mean longitudes (degrees) at [atSec]: tau (mean lunar time from midnight), s, h, p, N, p'. */
    internal fun astro(atSec: Long): DoubleArray {
        val days = (atSec - J2000_SEC) / 86400.0
        val t = days / 36525.0
        val s = 218.3164477 + 481267.88123421 * t
        val h = 280.46646 + 36000.76983 * t
        val p = 83.3532465 + 4069.0137287 * t
        val n = 125.04452 - 1934.136261 * t
        val pp = 282.93735 + 1.71946 * t
        val ut = Math.floorMod(atSec, 86400L) / 3600.0
        return doubleArrayOf(15.0 * ut + h - s, s, h, p, n, pp)
    }

    private fun nodal(k: Nodal, nDeg: Double, pDeg: Double): Pair<Double, Double> {
        val n = Math.toRadians(nDeg)
        val c1 = cos(n); val s1 = sin(n); val c2 = cos(2 * n); val s2 = sin(2 * n); val s3 = sin(3 * n)
        return when (k) {
            Nodal.NONE -> 1.0 to 0.0
            Nodal.M2 -> (1 - 0.037 * c1) to (-2.1 * s1)
            Nodal.M3 -> nodal(Nodal.M2, nDeg, pDeg).let { (f, u) -> f.pow(1.5) to 1.5 * u }
            Nodal.O1 -> (1.009 + 0.187 * c1 - 0.015 * c2) to (10.8 * s1 - 1.3 * s2 + 0.2 * s3)
            Nodal.K1 -> (1.006 + 0.115 * c1 - 0.009 * c2) to (-8.9 * s1 + 0.7 * s2)
            Nodal.K2 -> (1.024 + 0.286 * c1 + 0.008 * c2) to (-17.7 * s1 + 0.7 * s2)
            Nodal.J1 -> (1.013 + 0.168 * c1 - 0.017 * c2) to (-12.9 * s1 + 1.3 * s2 - 0.2 * s3)
            Nodal.OO1 -> (1.104 + 0.661 * c1 + 0.034 * c2) to (-36.7 * s1 + 4.0 * s2 - 0.6 * s3)
            Nodal.MM -> (1 - 0.130 * c1) to 0.0
            Nodal.MF -> (1.043 + 0.414 * c1) to (-23.7 * s1 + 2.7 * s2 - 0.4 * s3)
            Nodal.L2 -> {
                val p2 = Math.toRadians(2 * pDeg)
                val x = 1 - 0.2505 * cos(p2) - 0.1102 * cos(p2 - n) - 0.0156 * cos(p2 - 2 * n) - 0.037 * c1
                val y = -0.2505 * sin(p2) - 0.1102 * sin(p2 - n) - 0.0156 * sin(p2 - 2 * n) - 0.037 * s1
                hypot(x, y) to Math.toDegrees(atan2(y, x))
            }
        }
    }

    /** V + u (degrees) and f of one constituent at the arguments [a]; null for a name not known. */
    private fun argument(name: String, a: DoubleArray): Pair<Double, Double>? {
        MAIN[name]?.let { m ->
            var v = m.phase
            for (i in 0 until 6) v += m.d[i] * a[i]
            val (f, u) = nodal(m.nodal, a[4], a[3])
            return (v + u) to f
        }
        val parts = COMPOUND[name] ?: return null
        var vu = 0.0
        var f = 1.0
        for ((part, k) in parts) {
            val (pv, pf) = argument(part, a) ?: return null
            vu += k * pv
            f *= pf.pow(abs(k))
        }
        return vu to f
    }

    /** The level (m against the station's mean level) at [atSec]. */
    fun levelM(s: TideStation, atSec: Long): Double {
        val a = astro(atSec)
        var cm = 0.0
        for ((name, c) in s.constants) {
            val (vu, f) = argument(name, a) ?: continue
            cm += f * c.amplitudeCm * cos(Math.toRadians(vu - c.phaseDeg))
        }
        return cm / 100.0
    }

    /** The levels from [fromSec] to [toSec] every [stepSec], for [TideCurve] and the chart. */
    fun levels(s: TideStation, fromSec: Long, toSec: Long, stepSec: Long = STEP_SEC): List<Level> {
        val start = fromSec - Math.floorMod(fromSec, stepSec)
        return generateSequence(start) { it + stepSec }.takeWhile { it <= toSec }.map { Level(it, levelM(s, it)) }.toList()
    }

    /** 10 minutes: high and low water within a minute or two after the parabola of [TideCurve.extremes]. */
    const val STEP_SEC = 600L

    private const val J2000_SEC = 946_728_000L // 2000-01-01 12:00 UTC
}

/** Where the page's sea level comes from: a station's constants, or the open-sea estimate of the marine source. */
sealed interface LevelFrom {
    data class Station(val name: String, val km: Int) : LevelFrom
    data object OpenSea : LevelFrom
}

/** The sea level the page shows: a usable station within [TidePorts.USABLE_KM] predicts it, else the marine source's curve. */
object TideSeaLevel {
    /** Hours of predicted curve before and after now (the marine source gives a day back and two ahead). */
    const val BEFORE_H = 24L
    const val AFTER_H = 48L

    fun pick(lat: Double, lon: Double, stations: List<TideStation>): NearPort? =
        TidePorts.usable(lat, lon, stations.filter(TideHarmonics::canPredict))

    /** [d] with its sea level from the nearest usable station (around [nowSec]); unchanged when none is near. */
    fun apply(d: TideData, stations: List<TideStation>, nowSec: Long): Pair<TideData, LevelFrom> {
        val near = pick(d.place.lat, d.place.lon, stations) ?: return d to LevelFrom.OpenSea
        val levels = TideHarmonics.levels(near.station, nowSec - BEFORE_H * 3600, nowSec + AFTER_H * 3600)
        val report = d.report.copy(levels = levels, currentM = TideHarmonics.levelM(near.station, nowSec))
        return d.copy(report = report) to LevelFrom.Station(near.station.name, near.km.toInt())
    }
}

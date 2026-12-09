package io.github.excusemi.pulsesquared.tide

/** A high or low water: its time, its level, which one. */
data class Extreme(val atSec: Long, val m: Double, val high: Boolean)

/** The tide now: the level, rising or falling, and the next high and low water after now. */
data class TideNow(val m: Double, val rising: Boolean, val nextHigh: Extreme?, val nextLow: Extreme?)

/** The tide read from an hourly sea level curve. Android-free. */
object TideCurve {
    /** The level at [atSec], straight between the two hours around it; null outside the curve. */
    fun levelAt(levels: List<Level>, atSec: Long): Double? {
        if (levels.isEmpty() || atSec < levels.first().atSec || atSec > levels.last().atSec) return null
        val i = levels.indexOfLast { it.atSec <= atSec }
        if (i == levels.lastIndex) return levels[i].m
        val a = levels[i]
        val b = levels[i + 1]
        val f = (atSec - a.atSec).toDouble() / (b.atSec - a.atSec)
        return a.m + (b.m - a.m) * f
    }

    /**
     * Every high and low water inside the curve: an hour higher (lower) than both neighbours, moved to the top of
     * the parabola through the three hours, so a high between two hours gets its own time and level.
     */
    fun extremes(levels: List<Level>): List<Extreme> {
        val out = mutableListOf<Extreme>()
        for (i in 1 until levels.lastIndex) {
            val a = levels[i - 1].m
            val b = levels[i].m
            val c = levels[i + 1].m
            val high = b > a && b >= c
            val low = b < a && b <= c
            if (!high && !low) continue
            val denom = a - 2 * b + c
            val shift = if (denom == 0.0) 0.0 else (0.5 * (a - c) / denom).coerceIn(-0.5, 0.5)
            val step = (levels[i + 1].atSec - levels[i - 1].atSec) / 2.0
            val at = levels[i].atSec + (shift * step).toLong()
            val m = b - 0.25 * (a - c) * shift
            out += Extreme(at, m, high)
        }
        return out
    }

    /** The tide at [atSec]; null when [atSec] is outside the curve. */
    fun now(levels: List<Level>, atSec: Long): TideNow? {
        val m = levelAt(levels, atSec) ?: return null
        val ahead = extremes(levels).filter { it.atSec > atSec }
        val next = ahead.firstOrNull()
        // Rising until the next high water; with no turn ahead in the curve, the slope of this hour says it.
        val rising = next?.high ?: ((levelAt(levels, atSec + 600) ?: m) >= m)
        return TideNow(m, rising, ahead.firstOrNull { it.high }, ahead.firstOrNull { !it.high })
    }
}

package io.github.excusemi.pulsesquared.surf

import io.github.excusemi.pulsesquared.tide.Extreme
import io.github.excusemi.pulsesquared.tide.Level
import io.github.excusemi.pulsesquared.tide.TideCurve

/** The third of the tide's range the sea level is in: the lowest third is low tide, the highest high tide. */
enum class TidePhase { LOW, MID, HIGH }

/** The tide at one moment: level (m against mean sea level), rising or falling, and its phase. */
data class TideState(val m: Double, val rising: Boolean, val phase: TidePhase)

/** The tide phase read from an hourly sea level curve. Android-free. */
object TidePhases {
    /**
     * The tide at [atSec]: rising when the next turn is a high water. The phase is where the level sits between the low
     * and high water around it (a third each); null outside the curve or without two turns to measure against.
     */
    fun at(levels: List<Level>, atSec: Long, extremes: List<Extreme> = TideCurve.extremes(levels)): TideState? {
        val m = TideCurve.levelAt(levels, atSec) ?: return null
        val i = extremes.indexOfFirst { it.atSec > atSec }
        val prev = if (i == -1) extremes.lastOrNull() else extremes.getOrNull(i - 1)
        val next = if (i == -1) null else extremes[i]
        val rising = next?.high ?: prev?.let { !it.high } ?: return null
        // The pair around now; at either end of the curve the nearest two turns.
        val pair = when {
            prev != null && next != null -> prev to next
            next != null -> extremes.getOrNull(i + 1)?.let { next to it }
            else -> extremes.getOrNull(extremes.lastIndex - 1)?.let { it to prev!! }
        } ?: return null
        val low = minOf(pair.first.m, pair.second.m)
        val high = maxOf(pair.first.m, pair.second.m)
        if (high - low < 0.05) return null
        val f = ((m - low) / (high - low)).coerceIn(0.0, 1.0)
        val phase = when {
            f < 1.0 / 3 -> TidePhase.LOW
            f > 2.0 / 3 -> TidePhase.HIGH
            else -> TidePhase.MID
        }
        return TideState(m, rising, phase)
    }
}

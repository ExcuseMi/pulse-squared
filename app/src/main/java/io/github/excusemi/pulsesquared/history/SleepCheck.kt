package io.github.excusemi.pulsesquared.history

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Checks one night's stage timeline (section 0x53, times read as seconds from the record's start) against the night's
 * stage totals (section 0x5A, hours and minutes from the watch, proven). Only the part of the timeline between falling
 * asleep and waking up counts ([SleepTimeline.night]): the timeline can start earlier, with the time in bed.
 *
 * Deep, light and REM must each be within [tolerance] of their total. Awake is only a lower bound: a wake of
 * [AWAKENING_SEC] or more is an awakening, a shorter one an interruption, and the watch's awake total does not equal
 * the sum of either on every night, so the timeline may hold more awake minutes, not fewer. A match proves the
 * timeline for that night. Pure.
 */
object SleepCheck {
    const val TOLERANCE_MIN = 5

    /** A wake this long or longer is an awakening; a shorter one is an interruption. */
    const val AWAKENING_SEC = 120L
    const val TOLERANCE_SHARE = 0.10

    /** A timeline whose sleep (deep, light, REM) is further off the night's sleep than this share is not that night's. */
    const val PLAUSIBLE_SHARE = 0.30

    sealed interface Result {
        /** Every stage with a total agrees: the timeline can be shown and written. */
        data object Match : Result

        /** No timeline or no totals to compare with. */
        data object Unknown : Result

        /** [differences]: stage to timeline minutes minus total minutes, only the stages outside the tolerance. */
        data class Mismatch(val differences: Map<String, Int>) : Result
    }

    /** Minutes a stage may be off its total: [TOLERANCE_MIN], or [TOLERANCE_SHARE] of a long stage. */
    fun tolerance(total: Int): Int = maxOf(TOLERANCE_MIN, (total * TOLERANCE_SHARE).roundToInt())

    fun of(n: NightRow): Result {
        val minutes = minutes(n) ?: return Result.Unknown
        val totals = totals(n)
        if (totals.isEmpty()) return Result.Unknown
        val off = totals.mapValues { (stage, total) -> (minutes[stage] ?: 0) - total }
            .filter { (stage, d) -> if (stage == "awake") d < -tolerance(totals.getValue(stage)) else abs(d) > tolerance(totals.getValue(stage)) }
        return if (off.isEmpty()) Result.Match else Result.Mismatch(off)
    }

    fun matches(n: NightRow): Boolean = of(n) == Result.Match

    /**
     * Whether the timeline can be drawn for [n]: it has stretches, lies in the night's window (a day off allowed), and its
     * sleep minutes are within [PLAUSIBLE_SHARE] of the night's (deep + light + REM, else the total sleep). Without totals
     * or a window, any timeline is plausible.
     */
    fun plausible(n: NightRow): Boolean {
        val minutes = minutes(n) ?: return false
        if (SleepTimeline.outsideWindow(n)) return false
        val parts = listOf(n.deepMin, n.lightMin, n.remMin)
        val stored = if (parts.any { it != null }) parts.sumOf { it ?: 0 } else n.totalMin ?: return true
        if (stored <= 0) return true
        val drawn = listOf("deep", "light", "rem").sumOf { minutes[it] ?: 0 }
        return abs(drawn - stored) <= maxOf(30, (stored * PLAUSIBLE_SHARE).roundToInt())
    }

    /** Why a night shows no hypnogram or one with a note; null when it shows one that fits, or has no totals at all. */
    fun logLine(row: NightRow): String? {
        val n = SleepTimeline.anchored(row)
        if (totals(n).isEmpty() && n.score == null) return null
        if (minutes(n) == null) return "Night ${n.date}: no stage timeline stored for this night (only its totals); no stage chart"
        if (!plausible(n)) {
            val why = if (SleepTimeline.outsideWindow(n)) "lies outside ${clock(n.fellAsleep)} to ${clock(n.wokeUp)}" else "does not fit the night's sleep minutes"
            return "Night ${n.date}: stage timeline ${SleepTimeline.start(n.stages)} $why; no stage chart"
        }
        val r = of(n) as? Result.Mismatch ?: return null
        val diffs = r.differences.entries.joinToString(", ") { (s, d) -> "$s ${if (d > 0) "+" else ""}$d min" }
        return "Night ${n.date}: stage timeline differs from the night's totals ($diffs); chart shown with a note"
    }

    private fun clock(iso: String?) = iso?.substringAfter('T')?.take(5) ?: "?"

    private fun totals(n: NightRow): Map<String, Int> =
        mapOf("deep" to n.deepMin, "light" to n.lightMin, "rem" to n.remMin, "awake" to n.awakeMin)
            .filterValues { it != null }.mapValues { it.value!! }

    /** The timeline's minutes per stage inside the night; null without a readable timeline. */
    private fun minutes(n: NightRow): Map<String, Int>? {
        val stretches = SleepTimeline.night(n)
        if (stretches.isEmpty()) return null
        return stretches.groupBy { it.stage.trim().lowercase() }.mapValues { (_, l) -> (l.sumOf { it.seconds } / 60.0).roundToInt() }
    }
}

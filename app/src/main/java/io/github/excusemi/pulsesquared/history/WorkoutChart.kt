package io.github.excusemi.pulsesquared.history

import kotlin.math.ceil

/**
 * A workout over its own time, for the charts of its page: [bins] equal slots from 0 to [totalSec]. A slot without a
 * value is null (a pause, a hole in the recording, standing still for the pace): the line stops there, never a 0.
 * [pace] is seconds per km, [speed] km/h. [lapMarks] are the ends of the laps as shares (0 to 1) of the time axis.
 */
data class WorkoutChartData(
    val totalSec: Int,
    val bins: Int,
    val hr: List<Float?>,
    val pace: List<Float?>,
    val speed: List<Float?>,
    val lapMarks: List<Float>,
    /** The spans the workout was paused, as shares (0 to 1) of the time axis, from the workout's own pause data ([WorkoutChartModel.pauses]). */
    val pauses: List<ClosedFloatingPointRange<Float>> = emptyList(),
    /** The cadence of the samples, steps per minute; empty or all null when the watch recorded none. */
    val cadence: List<Float?> = emptyList(),
) {
    /** The elapsed seconds each slot stands for (its start; the last one the workout's end), for the labels of the time axis. */
    val elapsed: List<Int> get() = List(bins) { i -> if (i == bins - 1) totalSec else Math.round(i.toFloat() * totalSec / bins) }
}

/** Builds [WorkoutChartData] from the stored samples and laps. Pure. */
object WorkoutChartModel {
    /** A chart has no use for more points than this. */
    const val MAX_BINS = 120

    /** Running (road, trail, treadmill) shows pace in min/km; every other sport with a distance shows speed in km/h. */
    fun showsPace(sport: Int): Boolean = TrackSport.of(sport) in setOf(TrackSport.RUNNING, TrackSport.TREADMILL, TrackSport.TRAIL)

    /** A pace slower than this (seconds per km, 30 minutes) is standing still: a gap, not a peak that flattens the rest. */
    const val SLOWEST_PACE = 1800

    /**
     * Null without two samples that carry a time. A slot is at least one and a half usual steps wide, so every slot of
     * an unbroken recording holds a sample and an empty slot is a real hole. Paused samples count for nothing.
     * Pace and speed come from the distance between two samples next to each other when the samples carry a distance,
     * else from the watch's own pace and speed values.
     */
    fun of(samples: List<WorkoutSampleRow>, laps: List<WorkoutLapRow> = emptyList(), activeSec: Int? = null): WorkoutChartData? {
        val timed = samples.filter { it.elapsedSec != null && it.elapsedSec >= 0 }.sortedBy { it.elapsedSec }
        val total = timed.lastOrNull()?.elapsedSec ?: return null
        if (timed.size < 2 || total <= 0) return null
        val steps = timed.zipWithNext { a, b -> b.elapsedSec!! - a.elapsedSec!! }.filter { it > 0 }.sorted()
        val usual = steps.getOrNull(steps.size / 2) ?: return null
        val maxStep = maxOf(WorkoutStats.MAX_STEP_SEC, 3 * usual)
        val bins = ceil(total / maxOf(total.toFloat() / MAX_BINS, usual * 1.5f)).toInt().coerceIn(1, MAX_BINS)
        fun bin(sec: Int) = (sec.toLong() * bins / total).toInt().coerceIn(0, bins - 1)
        fun mean(pick: (WorkoutSampleRow) -> Number?): List<Float?> {
            val sum = DoubleArray(bins)
            val count = IntArray(bins)
            timed.forEach { s ->
                val v = pick(s)?.toDouble()?.takeIf { it > 0.0 } ?: return@forEach
                if (s.paused) return@forEach
                bin(s.elapsedSec!!).let { sum[it] += v; count[it]++ }
            }
            return List(bins) { i -> if (count[i] == 0) null else (sum[i] / count[i]).toFloat() }
        }
        val hr = mean { it.hr }
        var pace = mean { it.pace }
        var speed = mean { it.speed }
        if (timed.any { (it.totalDistance ?: 0.0) > 0.0 }) {
            val sec = IntArray(bins)
            val km = DoubleArray(bins)
            timed.zipWithNext { a, b ->
                val dt = b.elapsedSec!! - a.elapsedSec!!
                val d = if (a.totalDistance != null && b.totalDistance != null) b.totalDistance - a.totalDistance else null
                if (d != null && d >= 0.0 && dt in 1..maxStep && !a.paused && !b.paused) bin(b.elapsedSec).let { sec[it] += dt; km[it] += d }
            }
            speed = List(bins) { i -> if (sec[i] == 0) null else (km[i] / sec[i] * 3600.0).toFloat() }
            pace = List(bins) { i -> if (km[i] <= 0.0) null else (sec[i] / km[i]).toFloat().takeIf { it <= SLOWEST_PACE } }
        }
        val paused = pauses(timed, activeSec)
        return WorkoutChartData(total, bins, hr, pace, speed, lapMarks(laps, total, paused),
            paused.map { (it.first.toFloat() / total).coerceIn(0f, 1f)..(it.last.toFloat() / total).coerceIn(0f, 1f) }, mean { it.cadence })
    }

    /** Pauses closer together than this are one (a few samples between two pauses are the watch waking up, not a walk). */
    const val PAUSE_JOIN_SEC = 30
    /** Paused time the holes may differ from the watch's own by: the steps at their edges. */
    const val PAUSE_SLACK_SEC = 30

    /**
     * When the workout was paused, in seconds of its own time (the samples' clock, which runs on through a pause):
     * the runs of samples the watch marks paused, and the holes in the recording that the watch's paused time
     * accounts for. That paused time is the time to the last sample less [activeSec] (the watch's own duration, pauses
     * left out); the holes are taken longest first while they fit in it, so a hole without paused time to explain it
     * stays a hole (no data), not a pause. Spans less than [PAUSE_JOIN_SEC] apart are one. Without [activeSec] only
     * the marked samples count. Pure.
     */
    fun pauses(samples: List<WorkoutSampleRow>, activeSec: Int?): List<IntRange> {
        val timed = samples.filter { it.elapsedSec != null && it.elapsedSec >= 0 }.sortedBy { it.elapsedSec }
        if (timed.size < 2) return emptyList()
        val total = timed.last().elapsedSec!!
        val steps = timed.zipWithNext { a, b -> b.elapsedSec!! - a.elapsedSec!! }.filter { it > 0 }.sorted()
        val usual = steps.getOrNull(steps.size / 2) ?: return emptyList()
        val spans = mutableListOf<IntRange>()
        // The marked runs: from the last sample before it that ran to the first one after it that runs again.
        var i = 0
        while (i < timed.size) {
            if (!timed[i].paused) { i++; continue }
            var j = i
            while (j + 1 < timed.size && timed[j + 1].paused) j++
            val from = timed[(i - 1).coerceAtLeast(0)].elapsedSec!!
            val to = timed[(j + 1).coerceAtMost(timed.lastIndex)].elapsedSec!!
            if (to > from) spans += from..to
            i = j + 1
        }
        val marked = spans.sumOf { it.last - it.first }
        val budget = activeSec?.takeIf { it > 0 }?.let { total - it - marked } ?: 0
        if (budget >= PAUSE_JOIN_SEC) {
            val hole = maxOf(3 * usual, 10)
            val holes = timed.zipWithNext().filter { (a, b) -> !a.paused && !b.paused && b.elapsedSec!! - a.elapsedSec!! > hole }
                .map { (a, b) -> a.elapsedSec!!..b.elapsedSec!! }.sortedByDescending { it.last - it.first }
            var used = 0
            holes.forEach { h -> val len = h.last - h.first; if (used + len <= budget + PAUSE_SLACK_SEC) { spans += h; used += len } }
        }
        val out = mutableListOf<IntRange>()
        spans.sortedBy { it.first }.forEach { s ->
            val last = out.lastOrNull()
            if (last != null && s.first - last.last < PAUSE_JOIN_SEC) out[out.lastIndex] = last.first..maxOf(last.last, s.last) else out += s
        }
        return out
    }

    /**
     * The end of each lap as a share of [totalSec], from the lap times added up. A lap's time leaves its pauses out:
     * the [pauses] (seconds of the samples' clock) are added where they fall. A lap without a time ends the row (the
     * ones after it cannot be placed); a mark at or past the end of the workout is left out: the last lap ends there.
     */
    fun lapMarks(laps: List<WorkoutLapRow>, totalSec: Int, pauses: List<IntRange> = emptyList()): List<Float> {
        if (totalSec <= 0) return emptyList()
        var at = 0
        return laps.sortedBy { it.idx }.takeWhile { it.lapSec != null && it.lapSec > 0 }.map { at += it.lapSec!!; clock(at, totalSec, pauses) }
            .filter { it < totalSec - PAUSE_SLACK_SEC.coerceAtMost(totalSec / 50) }.map { it.toFloat() / totalSec }
    }

    /**
     * [active] seconds (pauses left out) on the samples' clock: each pause that starts before goes on top. One that
     * starts just after (the edges' steps) came after the lap's end: the time stays before it, unless that pause runs
     * to the end of the workout (then the lap ends with it).
     */
    fun clock(active: Int, totalSec: Int, pauses: List<IntRange>): Int {
        var t = active
        pauses.sortedBy { it.first }.forEach { p ->
            when {
                p.first <= t -> t += p.last - p.first
                p.first <= t + PAUSE_SLACK_SEC && p.last >= totalSec - PAUSE_SLACK_SEC -> t = totalSec
            }
        }
        return t
    }
}

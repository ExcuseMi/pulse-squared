package io.github.excusemi.pulsesquared.history

import java.time.LocalDateTime
import kotlin.math.roundToInt

/**
 * One level of the hypnogram: the stretches of the night in [stage], the minutes its label shows (the stored total,
 * else the timeline's own sum) and their share of the night in whole percent.
 */
data class HypnoRow(val stage: String, val segments: List<StageSegment>, val minutes: Int, val percent: Int) {
    /** The minutes the drawn stretches cover. */
    val segmentMinutes: Int get() = segments.sumOf { it.endMin - it.startMin }
}

/** An hour mark on the time axis: [minute] from the start of the timeline, [label] the hour ("02"). */
data class HourTick(val minute: Int, val label: String)

/**
 * A night as a hypnogram: one row per stage (awake, light, deep, rem) over minutes 0 to [endMin]. [fits] is false when
 * the drawn stretches do not quite add up to the watch's totals ([SleepCheck]): the card then says so under the chart.
 */
data class Hypnogram(
    val rows: List<HypnoRow>,
    val endMin: Int,
    val start: LocalDateTime,
    val ticks: List<HourTick>,
    val fits: Boolean = true,
    /** [start] as an instant: minutes on the axis are time passed from it ([timeAt]). */
    val startAt: java.time.Instant = start.atZone(SleepTimeline.zone()).toInstant(),
) {
    /** The wall time of the phone's zone [minute] minutes after the start: right on a clock-change night. */
    fun timeAt(minute: Int): LocalDateTime = ZoneTimes.local(startAt.plusSeconds(minute * 60L), SleepTimeline.zone())
}

/** Builds the hypnogram of a stored night. Pure. */
object HypnogramModel {
    /** Top to bottom: the order of the rows on screen. */
    val ORDER = listOf("awake", "light", "deep", "rem")

    /**
     * The night from falling asleep to waking up ([SleepTimeline.night]). Null without a readable timeline or with one
     * that is not this night's ([SleepCheck.plausible]): the card then lists the stage totals. A proven timeline whose
     * start time is off is drawn from falling asleep ([SleepTimeline.anchored]).
     */
    fun of(row: NightRow): Hypnogram? {
        val n = SleepTimeline.anchored(row)
        if (!SleepCheck.plausible(n)) return null
        val segs = SleepTimeline.nightSegments(n)
        val first = SleepTimeline.night(n).firstOrNull()
        val start = first?.start
        if (segs.isEmpty() || start == null) return null
        val stored = mapOf("awake" to n.awakeAllMin(), "rem" to n.remMin, "light" to n.lightMin, "deep" to n.deepMin)
        val minutes = ORDER.associateWith { s -> stored[s] ?: segs.filter { it.stage == s }.sumOf { it.endMin - it.startMin } }
        val all = minutes.values.sum().coerceAtLeast(1)
        val drawn = smooth(segs)
        val rows = ORDER.map { s -> HypnoRow(s, drawn.filter { it.stage == s },minutes.getValue(s), (minutes.getValue(s) * 100f / all).roundToInt()) }
        val end = segs.maxOf { it.endMin }
        return Hypnogram(rows, end, start, ticks(first.startAt, end), fits = SleepCheck.of(n) !is SleepCheck.Result.Mismatch, startAt = first.startAt)
    }

    /** Stretches shorter than this many minutes are drawn as part of a neighbour ([smooth]). */
    const val MIN_DRAWN = 3

    /**
     * [segs] (in time order, end to start) for drawing: each stretch shorter than [min] minutes, the shortest first, goes
     * to its longer neighbour, and neighbours in the same stage join, so a restless night reads as blocks, not a barcode.
     * Only the drawing: the minutes on the labels stay the watch's totals.
     */
    fun smooth(segs: List<StageSegment>, min: Int = MIN_DRAWN): List<StageSegment> {
        val l = join(segs.sortedBy { it.startMin }).toMutableList()
        while (l.size > 1) {
            val i = l.indices.filter { l[it].endMin - l[it].startMin < min }.minByOrNull { l[it].endMin - l[it].startMin } ?: break
            val prev = l.getOrNull(i - 1)
            val next = l.getOrNull(i + 1)
            val toPrev = next == null || (prev != null && prev.endMin - prev.startMin >= next.endMin - next.startMin)
            if (toPrev) l[i - 1] = prev!!.copy(endMin = l[i].endMin) else l[i + 1] = next!!.copy(startMin = l[i].startMin)
            l.removeAt(i)
            val joined = join(l)
            l.clear(); l.addAll(joined)
        }
        return l
    }

    private fun join(segs: List<StageSegment>): List<StageSegment> = segs.fold(mutableListOf()) { acc, s ->
        val last = acc.lastOrNull()
        if (last != null && last.stage == s.stage && last.endMin == s.startMin) acc[acc.lastIndex] = last.copy(endMin = s.endMin) else acc += s
        acc
    }

    /**
     * Where a stretch from [a] to [b] (minutes) is drawn on a row [width] px wide that spans [total] minutes: x and
     * width, at least [minWidth] so a one-minute wake-up stays a visible block, kept inside the row.
     */
    fun span(a: Int, b: Int, total: Int, width: Float, minWidth: Float): Pair<Float, Float> {
        val t = total.coerceAtLeast(1).toFloat()
        val w = ((b - a) / t * width).coerceAtLeast(minWidth).coerceAtMost(width)
        val x = (a / t * width).coerceAtMost(width - w).coerceAtLeast(0f)
        return x to w
    }

    /**
     * Each full hour of the wall clock after [startAt] and before minute [endMin], minutes counted as time passed and
     * labelled with the hour of [zone] at that instant: the autumn night shows 02 twice, the spring night has no 02.
     */
    fun ticks(startAt: java.time.Instant, endMin: Int, zone: java.time.ZoneId = SleepTimeline.zone()): List<HourTick> {
        val local = ZoneTimes.local(startAt, zone)
        val first = ZoneTimes.at(local.withMinute(0).withSecond(0).withNano(0).plusHours(1), zone, startAt)
        return generateSequence(first) { it.plusSeconds(3600) }
            .map { java.time.Duration.between(startAt, it).toMinutes().toInt() to ZoneTimes.local(it, zone).hour }
            .takeWhile { it.first < endMin }
            .map { (m, h) -> HourTick(m, "%02d".format(java.util.Locale.ROOT, h)) }
            .toList()
    }
}

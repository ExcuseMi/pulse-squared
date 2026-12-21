package io.github.excusemi.pulsesquared.history

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime

/** One stretch of a night in one stage; [minutes] counted from the first stage change. */
data class StageSegment(val stage: String, val startMin: Int, val endMin: Int)

/**
 * One stretch of a night in one stage, by its wall times and its instants ([startAt], [endAt]; worked out from the
 * stored order where a clock change repeats an hour, see [ZoneTimes]).
 */
data class StageStretch(
    val stage: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val startAt: Instant = start.atZone(SleepTimeline.zone()).toInstant(),
    val endAt: Instant = end.atZone(SleepTimeline.zone()).toInstant(),
) {
    /** Its length as time passed: on the spring night 01:30 to 03:30 is one hour, on the autumn night 02:15 to 02:10 is 55 minutes. */
    val seconds: Long get() = Duration.between(startAt, endAt).seconds
}

object SleepTimeline {
    /** The zone the stage times are wall clock times of (the phone's; a test seam). */
    @Volatile var zone: () -> java.time.ZoneId = { java.time.ZoneId.systemDefault() }

    /**
     * The segments of a stored timeline ("ISO time,stage" lines). Each stage lasts until the next line; the last one
     * until [wokeUp], or is left out when the end is not known. Lines that cannot be read are skipped.
     */
    fun segments(stages: String?, wokeUp: String?): List<StageSegment> {
        val st = stretches(stages, wokeUp)
        val start = timed(stages).firstOrNull()?.at ?: return emptyList()
        fun min(t: Instant) = Duration.between(start, t).toMinutes().toInt()
        return st.map { StageSegment(it.stage, min(it.startAt), min(it.endAt)) }.filter { it.endMin > it.startMin }
    }

    /** The same stretches as [segments] by their times, to the second. */
    fun stretches(stages: String?, wokeUp: String?): List<StageStretch> {
        val points = timed(stages)
        val endLocal = wokeUp?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        val end = endLocal?.let { ZoneTimes.at(it, zone(), points.lastOrNull()?.at) }
        return points.mapIndexedNotNull { i, p ->
            val next = points.getOrNull(i + 1)
            val nextAt = next?.at ?: end?.takeIf { it > p.at }
            val nextLocal = next?.local ?: endLocal
            if (nextAt == null || nextLocal == null || !nextAt.isAfter(p.at)) null else StageStretch(p.stage, p.local, nextLocal, p.at, nextAt)
        }
    }

    /**
     * The stretches of [n] inside its night, from falling asleep to waking up ([NightRow.fellAsleep], [NightRow.wokeUp]),
     * as the watch counts its totals: the timeline may start earlier (time in bed before sleep). When the window does
     * not overlap the timeline by half, it is tried a day earlier: a night that began before midnight but is dated by its
     * morning would have both times a day late (the date of a night is not proven). With no window that fits, the whole
     * timeline.
     */
    fun night(n: NightRow): List<StageStretch> {
        val w = window(n) ?: return stretches(n.stages, n.wokeUp)
        val z = zone()
        return stretches(n.stages, ZoneTimes.local(w.second, z).toString()).mapNotNull { s ->
            val a = maxOf(s.startAt, w.first)
            val b = minOf(s.endAt, w.second)
            if (b.isAfter(a)) StageStretch(s.stage, if (a == s.startAt) s.start else ZoneTimes.local(a, z), if (b == s.endAt) s.end else ZoneTimes.local(b, z), a, b) else null
        }
    }

    /** [night] as segments, minute 0 at its first stretch. */
    fun nightSegments(n: NightRow): List<StageSegment> {
        val st = night(n)
        val start = st.firstOrNull()?.startAt ?: return emptyList()
        fun min(t: Instant) = Duration.between(start, t).toMinutes().toInt()
        return st.map { StageSegment(it.stage, min(it.startAt), min(it.endAt)) }.filter { it.endMin > it.startMin }
    }

    /** True when the night has a fell-asleep and wake-up time but the timeline lies outside them, even a day earlier. */
    fun outsideWindow(n: NightRow): Boolean = timed(n.stages).isNotEmpty() && n.bedInstants(zone()) != null && window(n) == null

    /** The night's window, from falling asleep to waking up, as instants (shifted a day when that is where the timeline lies), or null without one that fits. */
    private fun window(n: NightRow): Pair<Instant, Instant>? {
        val (a, b) = n.bedInstants(zone()) ?: return null
        val pts = timed(n.stages)
        if (pts.isEmpty()) return null
        val from = pts.first().at
        val to = pts.last().at
        val length = Duration.between(a, b).seconds
        val day = Duration.ofDays(1)
        return listOf(Duration.ZERO, day.negated()).map { a.plus(it) to b.plus(it) }.firstOrNull { (x, y) ->
            // The last change runs on to waking up, so the timeline reaches at least to the window's end when it starts inside it.
            val end = if (to.isBefore(y) && !to.isBefore(x)) y else to
            Duration.between(maxOf(x, from), minOf(y, end)).seconds * 2 >= length
        }
    }

    /**
     * [n] with its timeline starting at falling asleep ([NightRow.fellAsleep]): the stage times count from the night's
     * start (verified against field logs). A timeline stored before the library placed it there was timed from the stage
     * record's own time, which can lie hours off the night; it is moved, whatever its length. A night without a
     * fell-asleep time, or a timeline already in place, is [n] as it is.
     */
    fun anchored(n: NightRow): NightRow {
        val a = n.fellAsleep?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return n
        val pts = timed(n.stages)
        if (pts.isEmpty()) return n
        if (pts.first().local == a) return n
        val z = zone()
        val shift = Duration.between(pts.first().at, ZoneTimes.at(a, z))
        return n.copy(stages = pts.joinToString("\n") { p -> "${ZoneTimes.local(p.at.plus(shift), z).format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME)},${p.stage}" })
    }

    /** The time of the first readable stage line: minute 0 of [segments]. */
    fun start(stages: String?): LocalDateTime? = timed(stages).firstOrNull()?.local

    /** One stage line: its wall time, its instant and the stage. */
    private class Point(val local: LocalDateTime, val at: Instant, val stage: String)

    /**
     * The readable stage lines in their stored order (the watch's order: on an autumn night the wall times can go back
     * an hour), each with its instant in the phone's zone ([ZoneTimes.inOrder]).
     */
    private fun timed(stages: String?): List<Point> {
        val lines = stages.orEmpty().lines().mapNotNull { line ->
            val t = line.substringBefore(',', "").let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
            val s = line.substringAfter(',', "").trim()
            if (t == null || s.isEmpty()) null else t to s
        }
        val instants = ZoneTimes.inOrder(lines.map { it.first }, zone())
        return lines.mapIndexed { i, (t, s) -> Point(t, instants[i], s) }.sortedBy { it.at }
    }
}

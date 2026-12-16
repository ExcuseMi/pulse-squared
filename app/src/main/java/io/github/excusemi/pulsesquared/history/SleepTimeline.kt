package io.github.excusemi.pulsesquared.history

import java.time.Duration
import java.time.LocalDateTime

/** One stretch of a night in one stage; [minutes] counted from the first stage change. */
data class StageSegment(val stage: String, val startMin: Int, val endMin: Int)

/** One stretch of a night in one stage, by its times. */
data class StageStretch(val stage: String, val start: LocalDateTime, val end: LocalDateTime) {
    /** Its length as time passed in the phone's zone: on the spring night 01:30 to 03:30 is one hour, not two. */
    val seconds: Long get() = Duration.between(start.atZone(SleepTimeline.zone()), end.atZone(SleepTimeline.zone())).seconds
}

object SleepTimeline {
    /** The zone the stage times are wall clock times of (the phone's; a test seam). */
    @Volatile var zone: () -> java.time.ZoneId = { java.time.ZoneId.systemDefault() }

    /**
     * The segments of a stored timeline ("ISO time,stage" lines). Each stage lasts until the next line; the last one
     * until [wokeUp], or is left out when the end is not known. Lines that cannot be read are skipped.
     */
    fun segments(stages: String?, wokeUp: String?): List<StageSegment> {
        val start = start(stages) ?: return emptyList()
        fun min(t: LocalDateTime) = Duration.between(start, t).toMinutes().toInt()
        return stretches(stages, wokeUp).map { StageSegment(it.stage, min(it.start), min(it.end)) }.filter { it.endMin > it.startMin }
    }

    /** The same stretches as [segments] by their times, to the second. */
    fun stretches(stages: String?, wokeUp: String?): List<StageStretch> {
        val points = points(stages)
        val end = wokeUp?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        return points.mapIndexedNotNull { i, (t, stage) ->
            val next = points.getOrNull(i + 1)?.first ?: end?.takeIf { it > t }
            if (next == null || !next.isAfter(t)) null else StageStretch(stage, t, next)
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
        return stretches(n.stages, w.second.toString()).mapNotNull { s ->
            val a = maxOf(s.start, w.first)
            val b = minOf(s.end, w.second)
            if (b.isAfter(a)) StageStretch(s.stage, a, b) else null
        }
    }

    /** [night] as segments, minute 0 at its first stretch. */
    fun nightSegments(n: NightRow): List<StageSegment> {
        val st = night(n)
        val start = st.firstOrNull()?.start ?: return emptyList()
        fun min(t: LocalDateTime) = Duration.between(start, t).toMinutes().toInt()
        return st.map { StageSegment(it.stage, min(it.start), min(it.end)) }.filter { it.endMin > it.startMin }
    }

    /** True when the night has a fell-asleep and wake-up time but the timeline lies outside them, even a day earlier. */
    fun outsideWindow(n: NightRow): Boolean = points(n.stages).isNotEmpty() && bounds(n) != null && window(n) == null

    private fun bounds(n: NightRow): Pair<LocalDateTime, LocalDateTime>? {
        val a = n.fellAsleep?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return null
        val b = n.wokeUp?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return null
        return if (b.isAfter(a)) a to b else null
    }

    /** The night's window (shifted a day when that is where the timeline lies), or null without one that fits. */
    private fun window(n: NightRow): Pair<LocalDateTime, LocalDateTime>? {
        val (a, b) = bounds(n) ?: return null
        val pts = points(n.stages)
        if (pts.isEmpty()) return null
        val from = pts.first().first
        val to = pts.last().first
        val length = Duration.between(a, b).seconds
        return listOf(0L, -1L).map { a.plusDays(it) to b.plusDays(it) }.firstOrNull { (x, y) ->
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
        val pts = points(n.stages)
        if (pts.isEmpty()) return n
        val first = pts.first().first
        if (first == a) return n
        val shift = Duration.between(first, a)
        return n.copy(stages = pts.joinToString("\n") { (t, s) -> "${t.plus(shift).format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME)},$s" })
    }

    /** The time of the first readable stage line: minute 0 of [segments]. */
    fun start(stages: String?): LocalDateTime? = points(stages).firstOrNull()?.first

    private fun points(stages: String?): List<Pair<LocalDateTime, String>> = stages.orEmpty().lines().mapNotNull { line ->
        val t = line.substringBefore(',', "").let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        val s = line.substringAfter(',', "").trim()
        if (t == null || s.isEmpty()) null else t to s
    }.sortedBy { it.first }
}

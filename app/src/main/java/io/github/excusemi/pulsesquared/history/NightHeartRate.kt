package io.github.excusemi.pulsesquared.history

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs

/** One heart rate value of a night: the start of its 2-minute slot as [minute] from the start of the hypnogram. */
data class NightHrPoint(val minute: Int, val bpm: Int) {
    /** The middle of the slot: where the value is drawn on the time axis. */
    val at: Float get() = minute + NightHeartRateModel.SLOT_MIN / 2f
}

/**
 * The heart rate of a night on the hypnogram's time axis: the stored 2-minute values from falling asleep to waking up,
 * oldest first, with the lowest and the highest one (the earliest when several share the value).
 */
data class NightHeartRate(val points: List<NightHrPoint>, val low: NightHrPoint, val high: NightHrPoint) {
    /** The stretches the line is drawn in: a new one after every hole, so a gap stays a gap. */
    val runs: List<List<NightHrPoint>> get() = NightHeartRateModel.runs(points)
}

/** A moment of the night picked on the chart: its time, the stage then and the heart rate then (null in a gap). */
data class SleepMoment(val minute: Int, val time: LocalDateTime, val stage: String?, val bpm: Int?, val point: NightHrPoint? = null)

/** Builds the night's heart rate line from the stored slots ([HrSlotRow]). Pure. */
object NightHeartRateModel {
    /** The watch stores one value per 2 minutes. */
    const val SLOT_MIN = 2

    /** Two values further apart than this (more than one slot missing) are not joined by a line. */
    const val MAX_STEP_MIN = 4

    /** A picked moment shows the value of the nearest slot when its middle is at most this far away; else none. */
    const val NEAR_MIN = 3

    /**
     * The values of [slots] that start inside the night: from [start] (falling asleep) to [endMin] minutes later
     * (waking up). A value of 0 or less is no value. Null when the night has none.
     */
    /** [startAt]: [start] as an instant, so a slot's minute is time passed from it (right on a clock-change night). */
    fun of(start: LocalDateTime, endMin: Int, slots: List<HrSlotRow>, startAt: java.time.Instant? = null): NightHeartRate? {
        val zone = SleepTimeline.zone()
        val from = startAt ?: ZoneTimes.at(start, zone)
        val points = slots.mapNotNull { s ->
            val day = runCatching { LocalDate.parse(s.date) }.getOrNull() ?: return@mapNotNull null
            // A value the watch itself does not trust (just put on) is no point of the night's line.
            if (s.bpm <= 0 || s.minute !in 0 until 24 * 60 || !s.trusted) return@mapNotNull null
            val m = Duration.between(from, ZoneTimes.at(day.atStartOfDay().plusMinutes(s.minute.toLong()), zone)).toMinutes().toInt()
            if (m in 0 until endMin) NightHrPoint(m, s.bpm) else null
        }.distinctBy { it.minute }.sortedBy { it.minute }
        if (points.isEmpty()) return null
        return NightHeartRate(points, points.minWith(compareBy<NightHrPoint> { it.bpm }.thenBy { it.minute }),
            points.minWith(compareByDescending<NightHrPoint> { it.bpm }.thenBy { it.minute }))
    }

    /** [points] split wherever the step to the next value is over [MAX_STEP_MIN]. */
    fun runs(points: List<NightHrPoint>): List<List<NightHrPoint>> {
        val out = mutableListOf<MutableList<NightHrPoint>>()
        points.forEach { p ->
            val last = out.lastOrNull()?.last()
            if (last != null && p.minute - last.minute <= MAX_STEP_MIN) out.last().add(p) else out.add(mutableListOf(p))
        }
        return out
    }

    /** The value nearest to [minute] (the earlier one of two as near), or null when none is within [NEAR_MIN]. */
    fun nearest(points: List<NightHrPoint>, minute: Int): NightHrPoint? =
        points.minWithOrNull(compareBy<NightHrPoint> { abs(it.at - minute) }.thenBy { it.minute })?.takeIf { abs(it.at - minute) <= NEAR_MIN }

    /** The first and last date (ISO) whose slots a night from [start] over [endMin] minutes can hold. */
    fun dates(start: LocalDateTime, endMin: Int): Pair<String, String> =
        start.toLocalDate().toString() to start.plusMinutes(endMin.toLong()).toLocalDate().toString()

    /** The minute of the night under [x] on a chart [width] px wide that spans [total] minutes, kept inside the night. */
    fun minuteAt(x: Float, width: Float, total: Int): Int =
        if (width <= 0f) 0 else Math.round(x / width * total).coerceIn(0, total.coerceAtLeast(0))

    /** What the chart shows for [minute]: the time, the stage of the stretch it falls in and the heart rate near it. */
    fun moment(h: Hypnogram, hr: NightHeartRate?, minute: Int): SleepMoment {
        val m = minute.coerceIn(0, h.endMin)
        val all = h.rows.flatMap { r -> r.segments.map { r.stage to it } }.sortedBy { it.second.startMin }
        val stage = (all.firstOrNull { m >= it.second.startMin && m < it.second.endMin } ?: all.lastOrNull { m >= it.second.endMin && m == h.endMin })?.first
        val point = hr?.let { nearest(it.points, m) }
        return SleepMoment(m, h.start.plusMinutes(m.toLong()), stage, point?.bpm, point)
    }
}

package io.github.excusemi.pulsesquared.autolight

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** The sun's height over the horizon (the usual NOAA approximation, within a few minutes of the real sunrise and sunset). */
object Sun {
    /** Under this the sun is down, as most weather apps count it (refraction and the sun's own size). */
    const val HORIZON = -0.833

    /** In degrees, at epoch [ms], at [lat] / [lon]. */
    fun height(ms: Long, lat: Double, lon: Double): Double {
        val rad = Math.PI / 180
        val d = ms / 86_400_000.0 - 10957.5 // days since 2000-01-01 12:00 UTC
        val g = (357.529 + 0.98560028 * d) * rad
        val q = 280.459 + 0.98564736 * d
        val l = (q + 1.915 * sin(g) + 0.020 * sin(2 * g)) * rad
        val e = (23.439 - 0.00000036 * d) * rad
        val dec = asin(sin(e) * sin(l))
        val ra = atan2(cos(e) * sin(l), cos(l)) / rad
        val gmst = (18.697374558 + 24.06570982441908 * d) % 24
        val hourAngle = ((gmst * 15 + lon - ra) % 360) * rad
        return asin(sin(lat * rad) * sin(dec) + cos(lat * rad) * cos(dec) * cos(hourAngle)) / rad
    }

    fun down(ms: Long, lat: Double, lon: Double): Boolean = height(ms, lat, lon) < HORIZON
}

/**
 * Auto light after dark, as the person set it. Off for a new person. The durations are positions in the watch's own
 * list of light durations (0 the shortest), so they fit any watch; a watch with a shorter list takes its last one.
 */
data class AutoLightSettings(
    val on: Boolean = false,
    val onDuration: Int = 1,
    val offDuration: Int = 0,
    val offAsleep: Boolean = true,
    /** The light turns on this long after sunset and off as long before sunrise; below zero before sunset and after sunrise. */
    val offsetMin: Int = 0,
    val onlyWorn: Boolean = true,
) {
    companion object {
        val OFFSET_RANGE = -30..60
        const val OFFSET_STEP = 5
    }
}

/** The light settings of the watch in the catalog: [autoLight] and [duration] are catalog ids, [durations] its values. */
data class LightControls(val autoLight: String, val duration: String? = null, val durations: List<Any> = emptyList())

/** Where the phone is, as far as the app knows. */
sealed interface Place {
    data object NoPermission : Place
    data object Unknown : Place
    data class At(val lat: Double, val lon: Double) : Place
}

/** The sun and worn checks auto light after dark used, kept for the routines' Dark and worn conditions. Pure. */
object AutoLightPlan {
    const val WORN_MS = 2 * 3_600_000L
    private const val LOOK_AHEAD_MS = 36 * 3_600_000L
    private const val STEP_MS = 5 * 60_000L

    /** Dark at [ms] with the offset: on [offsetMin] after sunset, off as long before sunrise (below zero: before and after). */
    fun dark(ms: Long, lat: Double, lon: Double, offsetMin: Int): Boolean {
        if (offsetMin == 0) return Sun.down(ms, lat, lon)
        val o = abs(offsetMin) * 60_000L
        val before = Sun.down(ms - o, lat, lon)
        val after = Sun.down(ms + o, lat, lon)
        return if (offsetMin > 0) before && after else before || after
    }

    /** The next minute (epoch ms) at which [dark] changes, within a day and a half; null when it does not (polar day or night). */
    fun nextChange(now: Long, lat: Double, lon: Double, offsetMin: Int): Long? {
        val start = dark(now, lat, lon, offsetMin)
        var t = now
        while (t < now + LOOK_AHEAD_MS) {
            val next = t + STEP_MS
            if (dark(next, lat, lon, offsetMin) != start) {
                // The exact minute inside the step.
                var m = t + 60_000L
                while (m < next && dark(m, lat, lon, offsetMin) == start) m += 60_000L
                return m - m % 60_000L
            }
            t = next
        }
        return null
    }

    /**
     * Worn: a heart rate or steps in the last [WORN_MS], and not [offWrist]. [hr] are (epoch ms, bpm) of trusted
     * values, [steps] (start of the hour in epoch ms, steps).
     */
    fun worn(now: Long, hr: List<Pair<Long, Int>>, steps: List<Pair<Long, Int>>, anyHr: List<Long> = emptyList(), measuring: HrMeasuring = HrMeasuring.ALWAYS): Boolean =
        !offWrist(now, hr, steps, anyHr, measuring) && (hr.any { (t, bpm) -> bpm > 0 && t in (now - WORN_MS)..now } ||
            steps.any { (t, n) -> n > 0 && t + 3_600_000L > now - WORN_MS && t <= now })

    /** The newest trusted heart rate (epoch ms) in the last [WORN_MS], when the watch is not [offWrist]; null: none. */
    fun lastHeartRate(now: Long, hr: List<Pair<Long, Int>>, steps: List<Pair<Long, Int>>, anyHr: List<Long> = emptyList(), measuring: HrMeasuring = HrMeasuring.ALWAYS): Long? =
        if (offWrist(now, hr, steps, anyHr, measuring)) null else hr.filter { (t, bpm) -> bpm > 0 && t in (now - WORN_MS)..now }.maxOfOrNull { it.first }

    /** A heart rate measured all along stops this long before now: the watch was taken off. */
    const val OFF_WRIST_MS = 30 * 60_000L
    /** A run of at least this many values in the [OFF_WRIST_MS] before the last one: measured all along. */
    const val OFF_WRIST_RUN = 5
    /** How far back the last heart rate is looked for: a watch put down stays off until worn again, not only for [WORN_MS]. */
    const val OFF_WRIST_LOOKBACK_MS = 12 * 3_600_000L
    /** Steps in an hour that make a walk: fewer are the watch picked up or turned over, not worn. */
    const val WALK_STEPS = 60

    /**
     * Taken off: the watch measured the heart rate all along (at least [OFF_WRIST_RUN] trusted values in the
     * [OFF_WRIST_MS] before its last one, within [OFF_WRIST_LOOKBACK_MS]), then gave none for [OFF_WRIST_MS], and no
     * walk ([WALK_STEPS] or more) in an hour that starts after that last value. A watch lying still keeps counting time,
     * not pulses, and a few steps from handling it don't put it back on. [anyHr] are the times of every heart rate
     * sample, low reliability ones too: a sample in the last [OFF_WRIST_MS] means the sensor still reads a wrist (a
     * watch off the wrist gives none), so the heart rate did not stop.
     * [measuring]: only while the watch was to measure all that time; with Activity & night time it stops by itself when
     * the night hours or a workout end, on the wrist too.
     */
    fun offWrist(now: Long, hr: List<Pair<Long, Int>>, steps: List<Pair<Long, Int>>, anyHr: List<Long> = emptyList(), measuring: HrMeasuring = HrMeasuring.ALWAYS): Boolean {
        val times = hr.filter { (t, bpm) -> bpm > 0 && t in (now - OFF_WRIST_LOOKBACK_MS)..now }.map { it.first }
        val last = times.maxOrNull() ?: return false
        if (now - last < OFF_WRIST_MS) return false
        if (anyHr.any { it in (now - OFF_WRIST_MS)..now }) return false
        if (times.count { it in (last - OFF_WRIST_MS)..last } < OFF_WRIST_RUN) return false
        if (!stopTells(last, measuring)) return false
        return steps.none { (t, n) -> n >= WALK_STEPS && t > last && t <= now }
    }

    /** Whether a heart rate that stopped at [last] can mean taken off: the watch was to measure in the run before it and the [OFF_WRIST_MS] after. */
    private fun stopTells(last: Long, measuring: HrMeasuring) = measuring.allAlong(last - OFF_WRIST_MS, last + OFF_WRIST_MS)

    /**
     * [stopTells] for the last trusted heart rate of [hr]: false, and a taken off seen before, at [offAt], does not hold.
     * One seen before the setting changed was judged by the setting of then: it holds.
     */
    fun stopTells(now: Long, hr: List<Pair<Long, Int>>, measuring: HrMeasuring, offAt: Long = 0): Boolean =
        offAt in 1 until measuring.sinceMs || hr.filter { (t, bpm) -> bpm > 0 && t in (now - OFF_WRIST_LOOKBACK_MS)..now }.maxOfOrNull { it.first }?.let { stopTells(it, measuring) } == true
}

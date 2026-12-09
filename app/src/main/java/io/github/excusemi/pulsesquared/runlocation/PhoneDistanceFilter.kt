package io.github.excusemi.pulsesquared.runlocation

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One phone position: [accuracyM] the phone's accuracy radius in metres (null: none given), [ageMs] how old it is,
 * [speedMs] the phone's own speed in m/s (null: none given).
 */
data class Fix(val timeMs: Long, val lat: Double, val lon: Double, val accuracyM: Float?, val ageMs: Long = 0, val speedMs: Float? = null)

/**
 * Which phone positions count during the watch's workout, and the metres each adds. Pure, one per workout stretch.
 * A position counts when its accuracy is under [MAX_ACCURACY_M] and it is younger than [MAX_AGE_MS]; the metres go from
 * the last counted position (the reference point). A position that would mean more than [MAX_SPEED_MS] is a jump: left
 * out, the reference point stays. Standing still is not drift: the phone moves when its own speed is at least
 * [STILL_SPEED_MS], when it got [STILL_RADIUS_M] away from where it was up to [STILL_WINDOW_MS] before (a slow walk
 * with a low or no speed, GPS settling), or when it is farther than its own accuracy from the reference point. Else the
 * position adds nothing and leaves the reference point. The first counted position after a start or a resume only
 * sets the reference point.
 *
 * On top of that, with hysteresis ([stopped]): the phone is taken as stopped only after [STOP_AFTER_MS] of standing-still
 * positions (a speed spike that covers no way does not hold it off), and moving again only after [RESUME_FIXES] moving
 * positions in a row that also got [STILL_RADIUS_M] and their accuracy from where it stopped and moved [STILL_RADIUS_M]
 * within [STILL_WINDOW_MS]. While stopped, a lone moving position (GPS drift indoors, a speed spike) adds nothing; the
 * metres walked from the stop until moving is confirmed count with the first one.
 */
class PhoneDistanceFilter {
    private var last: Fix? = null
    /** The usable positions of about the last [STILL_WINDOW_MS], oldest first (for the standstill judgement). */
    private val recent = ArrayDeque<Fix>()

    enum class Skip { INACCURATE, OLD, JUMP }

    /** Why a position counted as moving. */
    enum class Moved { SPEED, WINDOW, FAR }

    /** Stopped (true) after a sustained standstill, until a sustained movement; false after a start, resume or [reset]. */
    var stopped = false
        private set
    /** The first of the standing-still positions in a row (null: the last one moved). */
    private var stillFromMs: Long? = null
    /** Moving positions in a row while stopped, and the time of the usable position before the first of them. */
    private var resumeRun = 0
    private var resumeFromMs = 0L
    /** The time of the last usable position. */
    private var usableAtMs = 0L
    /** When the phone stopped. */
    private var stoppedAtMs = 0L
    /** The last change of [stopped] that was not taken yet ([takeChange]). */
    private var change: Change? = null

    /**
     * A change of [stopped] for the log: [windowM] metres moved within [STILL_WINDOW_MS], [fromStopM] from where it stopped
     * (resume only), [forMs] how long it stood still (resume) or had no moving position (stop).
     */
    data class Change(val stopped: Boolean, val forMs: Long, val windowM: Double, val fromStopM: Double, val speedMs: Float?, val accuracyM: Float)

    /** The change of [stopped] made by the last [take], once; null when none. */
    fun takeChange(): Change? = change.also { change = null }

    /** The metres for [fix], or why it is left out ([Skip]). */
    fun take(fix: Fix): Result {
        val acc = fix.accuracyM
        if (acc == null || acc < 0f || acc >= MAX_ACCURACY_M) return Result.Skipped(Skip.INACCURATE)
        if (fix.ageMs >= MAX_AGE_MS) return Result.Skipped(Skip.OLD)
        val prev = last ?: return Result.First.also {
            last = fix; recent.clear(); recent.addLast(fix); stillFromMs = null; usableAtMs = fix.timeMs
        }
        val d = metersBetween(prev.lat, prev.lon, fix.lat, fix.lon)
        val dt = (fix.timeMs - prev.timeMs).coerceAtLeast(1)
        if (d / (dt / 1000.0) > MAX_SPEED_MS) return Result.Skipped(Skip.JUMP)
        val before = usableAtMs
        usableAtMs = fix.timeMs
        val (moved, windowM) = moved(fix, d, acc)
        if (stopped) {
            if (moved == null) { resumeRun = 0; return Result.Still }
            if (resumeRun == 0) resumeFromMs = before
            resumeRun++
            if (resumeRun < RESUME_FIXES || d < maxOf(STILL_RADIUS_M, acc.toDouble()) || windowM < STILL_RADIUS_M) return Result.Still
            change = Change(false, fix.timeMs - stoppedAtMs, windowM, d, fix.speedMs, acc)
            stopped = false; resumeRun = 0; stillFromMs = null; last = fix
            return Result.Meters(d, (fix.timeMs - resumeFromMs).coerceIn(1, dt), moved)
        }
        // The stop is judged on the positions alone: a speed spike with no way covered (drift) does not hold it off.
        if (moved == null || moved == Moved.SPEED && windowM < STILL_RADIUS_M && d < acc) {
            val since = fix.timeMs - (stillFromMs ?: fix.timeMs.also { stillFromMs = it })
            if (since >= STOP_AFTER_MS) {
                stopped = true; stoppedAtMs = fix.timeMs; resumeRun = 0
                change = Change(true, since, windowM, 0.0, fix.speedMs, acc)
                return Result.Still
            }
            if (moved == null) return Result.Still
        } else stillFromMs = null
        last = fix
        return Result.Meters(d, dt, moved)
    }

    /** Whether [fix] ([d] metres from the reference point) moves, and why (null: standing still), and the metres within the window. */
    private fun moved(fix: Fix, d: Double, acc: Float): Pair<Moved?, Double> {
        while (recent.isNotEmpty() && fix.timeMs - recent.first().timeMs > STILL_WINDOW_MS) recent.removeFirst()
        val oldest = recent.firstOrNull()
        recent.addLast(fix)
        val windowM = oldest?.let { metersBetween(it.lat, it.lon, fix.lat, fix.lon) } ?: 0.0
        return when {
            fix.speedMs?.let { it >= STILL_SPEED_MS } == true -> Moved.SPEED
            windowM >= STILL_RADIUS_M -> Moved.WINDOW
            d >= acc -> Moved.FAR
            else -> null
        } to windowM
    }

    /** A start or a resume: the next position starts measuring again (no straight line across the gap), moving. */
    fun reset() { last = null; recent.clear(); stopped = false; stillFromMs = null; resumeRun = 0; change = null }

    sealed interface Result {
        data object First : Result
        data object Still : Result
        /** [meters] covered in [overMs] (since the last counted position); [by]: why it counted as moving. */
        data class Meters(val meters: Double, val overMs: Long, val by: Moved = Moved.SPEED) : Result
        data class Skipped(val why: Skip) : Result
    }

    companion object {
        const val MAX_ACCURACY_M = 30f
        const val MAX_AGE_MS = 10_000L
        /** The phone reports a position at least this many metres from the one before (0: every one). */
        const val STEP_M = 0f
        /** The phone reports a position about this often. */
        const val MIN_TIME_MS = 1_000L
        /** 12 m/s, 43 km/h: faster than anyone runs. */
        const val MAX_SPEED_MS = 12.0
        /** Under this the phone stands still (its speed has some noise). */
        const val STILL_SPEED_MS = 0.5f
        /** Standing still is judged over this much time: a walk at 1 m/s moves 12 m in it, a still phone's drift less. */
        const val STILL_WINDOW_MS = 12_000L
        /** Moved this far within [STILL_WINDOW_MS]: the phone moves, whatever its speed says. */
        const val STILL_RADIUS_M = 6.0
        /** Standing-still positions for this long (none moving): the phone has stopped (a door, a short slow-down is not). */
        const val STOP_AFTER_MS = 10_000L
        /** Moving positions in a row it takes to move again after a stop (a lone drift or speed spike does not). */
        const val RESUME_FIXES = 3
        private const val EARTH_M = 6_371_000.0

        fun metersBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
            val dp = p2 - p1; val dl = Math.toRadians(lon2 - lon1)
            val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
            return 2 * EARTH_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
        }
    }
}

/**
 * When the counted metres go to the watch. The watch takes its speed from the metres of about its last 10 s, so they go
 * in whole metres every [EVERY_MS] (the rest carried), never in one catch-up step: a frame holds at most [MAX_STEP_FACTOR]
 * times what the measured pace covers in [EVERY_MS], the rest follows in the next ones. Pure.
 */
class PhoneDistancePacer {
    private var owed = 0.0
    private var lastSentMs: Long? = null
    /** The measured pace in m/s, averaged over the last few positions. */
    private var pace = 0.0

    /** [meters] counted, covered in [overMs]. */
    fun add(meters: Double, overMs: Long) {
        owed += meters
        val now = meters / (overMs.coerceAtLeast(1) / 1000.0)
        pace = if (pace == 0.0) now else pace + (now - pace) / AVERAGE_OVER
    }

    /** The whole metres to send at [nowMs]; 0: nothing now. */
    fun due(nowMs: Long): Int {
        val last = lastSentMs ?: nowMs.also { lastSentMs = it }
        if (nowMs - last < EVERY_MS) return 0
        var whole = owed.toInt()
        if (whole < 1) return 0
        whole = whole.coerceAtMost(maxOf(1, (pace * EVERY_MS / 1000.0 * MAX_STEP_FACTOR).toInt()))
        owed -= whole
        lastSentMs = nowMs
        return whole
    }

    /** Metres counted and not sent yet. */
    val pending: Double get() = owed

    /** A start, a resume, a pause or a new link: what was not sent is dropped (the watch counts its own steps meanwhile). */
    fun reset() { owed = 0.0; lastSentMs = null }

    companion object {
        const val EVERY_MS = 3_000L
        const val MAX_STEP_FACTOR = 2.0
        /** The pace follows about this many positions. */
        const val AVERAGE_OVER = 5
    }
}

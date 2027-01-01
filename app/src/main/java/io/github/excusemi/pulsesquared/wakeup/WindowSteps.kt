package io.github.excusemi.pulsesquared.wakeup

/**
 * The phone's own steps in the early window: a sign of being up only from [NEEDED] steps in one stretch, as the watch's
 * ([WakeUpService.WATCH_STEPS]). Picking the phone up for the time can count a step or two: with the unlock that was a
 * second kind of sign, so the phone used once still cancelled the alarm. The two step sensors count the same steps, so
 * the larger count holds, not their sum. A pause over [gapMs] starts a new stretch.
 */
class WindowSteps(private val gapMs: Long = GAP_MS) {
    private var counted = 0L
    private var detected = 0L
    private var last: Long? = null

    /** The step counter's total grew by [n] at [ms]; true: enough steps to be a sign. */
    fun counter(ms: Long, n: Long): Boolean { stretch(ms); counted += n; return enough() }

    /** The step detector saw one step at [ms]; true: enough steps to be a sign. */
    fun detector(ms: Long): Boolean { stretch(ms); detected++; return enough() }

    /** The steps of this stretch: the larger of the two counts. */
    val count: Long get() = maxOf(counted, detected)

    private fun enough() = count >= NEEDED

    private fun stretch(ms: Long) {
        if (last?.let { ms - it > gapMs } == true) { counted = 0; detected = 0 }
        last = ms
    }

    companion object {
        const val NEEDED = WakeUpService.WATCH_STEPS
        const val GAP_MS = 60_000L
    }
}

/**
 * The phone's steps while the watch buzzes for the alarm, in the awake check and in the check after a stopped buzz, from
 * [startMs] (elapsed realtime) on: a sign only from [WindowSteps.NEEDED] in one stretch, so picking the phone up is none. A pause over [GAP_MS] starts a new stretch.
 * Steps from before the start do not count: an event stamped before it, and the counter's first rise when it is more than
 * one step (its total may hold steps it had not told yet). Each buzz and each check has its own.
 */
internal class RingSteps(private val startMs: Long) {
    private val steps = WindowSteps(GAP_MS)
    private var total: Long? = null
    private var rose = false

    val count: Long get() = steps.count

    /** The step counter says [now] in all at [ms], stamped [stampMs]; true: enough steps to be a sign. */
    fun counter(ms: Long, stampMs: Long, now: Long): Boolean {
        val n = now - (total ?: now)
        total = now
        if (n <= 0 || early(stampMs)) return false
        val first = !rose
        rose = true
        return if (first && n > 1) false else steps.counter(ms, n)
    }

    /** The step detector saw one step at [ms], stamped [stampMs]; true: enough steps to be a sign. */
    fun detector(ms: Long, stampMs: Long): Boolean = !early(stampMs) && steps.detector(ms)

    /** Stamped before the start. Longer before than [LATE_MS] is a phone whose sensors use another clock: its stamps say nothing. */
    private fun early(stampMs: Long) = startMs - stampMs in 1..LATE_MS

    companion object {
        /** Longer than a counter that tells its steps every 10 s. */
        const val GAP_MS = 15_000L
        const val LATE_MS = 10 * 60_000L
    }
}

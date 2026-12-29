package io.github.excusemi.pulsesquared.wakeup

/**
 * The phone's own steps in the early window: a sign of being up only from [NEEDED] steps in one stretch, as the watch's
 * ([WakeUpService.WATCH_STEPS]). Picking the phone up for the time can count a step or two: with the unlock that was a
 * second kind of sign, so the phone used once still cancelled the alarm. The two step sensors count the same steps, so
 * the larger count holds, not their sum. A pause over [GAP_MS] starts a new stretch.
 */
class WindowSteps {
    private var counted = 0L
    private var detected = 0L
    private var last: Long? = null

    /** The step counter's total grew by [n] at [ms]; true: enough steps to be a sign. */
    fun counter(ms: Long, n: Long): Boolean { stretch(ms); counted += n; return enough() }

    /** The step detector saw one step at [ms]; true: enough steps to be a sign. */
    fun detector(ms: Long): Boolean { stretch(ms); detected++; return enough() }

    private fun enough() = maxOf(counted, detected) >= NEEDED

    private fun stretch(ms: Long) {
        if (last?.let { ms - it > GAP_MS } == true) { counted = 0; detected = 0 }
        last = ms
    }

    companion object {
        const val NEEDED = WakeUpService.WATCH_STEPS
        const val GAP_MS = 60_000L
    }
}

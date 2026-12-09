package io.github.excusemi.pulsesquared.smartalarm

import java.time.Duration

/**
 * The wake-up alarms' write the watch did not take (a refusal such as GATT status 132 while it is busy) stays pending:
 * it is tried again while the link stays up after [delayAfter], and at each new connection ([SmartAlarmRunner.connected]),
 * until it is written or the plan changes (a changed plan starts the count again). Pure.
 */
object WakeWriteRetry {
    /** The waits after the 1st, 2nd and 3rd failed attempt; the last one repeats. */
    val BACKOFF: List<Duration> = listOf(Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofMinutes(10))

    /** The wait after [attempts] failed attempts (1 = the first write failed). */
    fun delayAfter(attempts: Int): Duration = BACKOFF[(attempts - 1).coerceIn(0, BACKOFF.lastIndex)]

    /** The failed attempts so far after one more failed: [before] of the same plan ([samePlan]), else a new count. */
    fun attempts(before: Int?, samePlan: Boolean): Int = if (before != null && samePlan) before + 1 else 1

    /** "30 s", "2 min": the wait for the App log. */
    fun text(d: Duration): String = if (d.seconds < 60) "${d.seconds} s" else "${d.toMinutes()} min"
}

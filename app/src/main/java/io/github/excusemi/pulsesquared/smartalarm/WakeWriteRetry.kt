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

    /** Why an attempt did not end with the watch holding the plan. */
    enum class Miss {
        /** The smart alarm was not read (no answer in time, the link went): nothing was tried, so nothing failed. */
        NOT_READ,

        /** A write went out and the watch did not take it, or there was no free alarm for the backup. */
        NOT_WRITTEN,
    }

    /**
     * When the next try comes, in the App log's words: after [wait] while the link stays up ([timed]: a link to try on),
     * else at the next connection; a check that already waits for its turn ([queued]) runs before that.
     */
    fun nextTry(wait: Duration, timed: Boolean, queued: Boolean): String {
        val later = if (timed) "next try in ${text(wait)} while the link stays up, else at the next connection" else "next try at the next connection"
        return if (queued) "a check that already waits runs right after this one, else $later" else later
    }

    /** The App log line of attempt [n] that did not end with the plan on the watch, after "Wake-up alarms of X: ". */
    fun missLine(miss: Miss, n: Int, wait: Duration, timed: Boolean, queued: Boolean): String = when (miss) {
        Miss.NOT_READ -> "the smart alarm was not read yet (attempt $n), nothing written, kept as pending: "
        Miss.NOT_WRITTEN -> "the watch's alarms were not written (attempt $n), kept as pending: "
    } + nextTry(wait, timed, queued)

    /** A warning only for a write the watch did not take, the first time. A read that is only late is not a failure. */
    fun warns(miss: Miss, n: Int): Boolean = miss == Miss.NOT_WRITTEN && n == 1

    /**
     * Whether the evening check is planned now (the person is told when the plan is still not on the watch 30 min before
     * the wake-up): after a write the watch did not take, and after a read that is still missing past its first retry or
     * that has no retry soon ([retrySoon]).
     */
    fun plansEveningCheck(miss: Miss, n: Int, retrySoon: Boolean): Boolean = miss == Miss.NOT_WRITTEN || n > 1 || !retrySoon

    /** The App log line once a pending attempt ends well, after "Wake-up alarms of X: "; [before]: what the last one missed. */
    fun doneLine(before: Miss?, attempt: Int?): String {
        val on = attempt?.let { " on attempt $it" } ?: ""
        return when (before) {
            Miss.NOT_READ -> "the smart alarm was read$on, the pending check is done"
            else -> "the pending write went through$on"
        }
    }
}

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

    /**
     * A write the watch did not take, waiting for its next try: the plan it was for, the link it failed on and when
     * the next try is due (monotonic ms).
     */
    data class Due(val plan: String, val link: Int, val at: Long)

    /**
     * How long a check of [plan] on link [link] at [now] waits for the pending write [due] (null: it goes now): only
     * the same plan on the same link before its time. A plan made again with the same content (a page opened, a
     * wake-up alarm saved unchanged for the watch) does not write again at once; a new content (the person's own
     * edit) and a new link do.
     */
    fun waitLeft(due: Due?, plan: String, link: Int, now: Long): Duration? {
        if (due == null || due.plan != plan || due.link != link || now >= due.at) return null
        return Duration.ofMillis(due.at - now)
    }

    /** The App log line of a check held by [waitLeft], after "Wake-up alarms of X: ". */
    fun waitLine(why: String, left: Duration, attempts: Int): String =
        "not read ($why): the same plan as the write the watch did not take (attempt $attempts), tried again in ${text(left.coerceAtLeast(Duration.ofSeconds(1)))}"

    /** "30 s", "2 min": the wait for the App log. */
    fun text(d: Duration): String = if (d.seconds < 60) "${d.seconds} s" else "${d.toMinutes()} min"

    /** Why an attempt did not end with the watch holding the plan. */
    enum class Miss {
        /** The smart alarm was not read (no answer in time, the link went): nothing was tried, so nothing failed. */
        NOT_READ,

        /** A write went out and the watch did not take it. */
        NOT_WRITTEN,

        /**
         * Every alarm of the watch is in use: no slot for the backup. A timed retry cannot change that; it is tried
         * again at the next connection, the hourly check or a new plan (the person frees an alarm).
         */
        NO_FREE_ALARM,
    }

    /**
     * The check's miss after the backup missed with [backup], [smart] the smart alarm's own miss (null: none). No free
     * alarm is the miss only when it is the only one: a smart alarm not read or not written keeps its timed retries.
     */
    fun withBackup(smart: Miss?, backup: Miss): Miss = if (backup == Miss.NO_FREE_ALARM && smart != null) smart else backup

    /** Whether [miss] is tried again on a timer while the link stays up: not when no alarm of the watch is free. */
    fun timed(miss: Miss): Boolean = miss != Miss.NO_FREE_ALARM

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
        Miss.NO_FREE_ALARM -> "no free alarm on the watch for the backup (attempt $n), kept as pending: "
    } + if (miss == Miss.NO_FREE_ALARM) "no timed retry, tried again at the next connection, the hourly check or a change of the plan"
        else nextTry(wait, timed, queued)

    /** A warning only for a write the watch did not take, the first time. A read that is only late is not a failure. */
    fun warns(miss: Miss, n: Int): Boolean = miss != Miss.NOT_READ && n == 1

    /**
     * Whether the evening check is planned now (the person is told when the plan is still not on the watch 30 min before
     * the wake-up): after a write the watch did not take, and after a read that is still missing past its first retry or
     * that has no retry soon ([retrySoon]).
     */
    fun plansEveningCheck(miss: Miss, n: Int, retrySoon: Boolean): Boolean = miss != Miss.NOT_READ || n > 1 || !retrySoon

    /** The App log line once a pending attempt ends well, after "Wake-up alarms of X: "; [before]: what the last one missed. */
    fun doneLine(before: Miss?, attempt: Int?): String {
        val on = attempt?.let { " on attempt $it" } ?: ""
        return when (before) {
            Miss.NOT_READ -> "the smart alarm was read$on, the pending check is done"
            else -> "the pending write went through$on"
        }
    }
}

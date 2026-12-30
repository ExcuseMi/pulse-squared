package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.utils.NightGuard
import kotlinx.coroutines.delay

/**
 * The LifeLog read before the awake check's "Are you awake?": no read starts in the last [WakeWindowReads.ASK_LEAD_MS]
 * before it ([WakeWindowReads.paused]), so the watch is read just before that pause, due or not. Its steps end the check
 * of a person who is up already, without the phone, before it asks. A watch that is away, busy or whose read failed is
 * tried again until the pause begins. The same once more while the question is open ([during]).
 */
internal class QuestionRead(
    /** The watches to read (addresses) in this order (there may be time for one only), also one whose link is down now: it is waited for. */
    private val watches: () -> Set<String>,
    private val connected: (watch: String) -> Boolean,
    /** Whether a read of the watch ended well at or after this time. */
    private val readSince: (watch: String, since: Long) -> Boolean,
    /** One read now; null: no link. */
    private val read: suspend (watch: String) -> HealthReadScheduler.Outcome?,
) {
    /** Waits for the question at [askAt], reads each watch, and says when the pause begins. Cancelled when the question moves. */
    suspend fun before(askAt: Long) {
        val fresh = readOnce(askAt - LEAD_MS, askAt - WakeWindowReads.ASK_LEAD_MS)
        if (left(askAt) == 0L) return
        val at = clockText(askAt)
        if (fresh) WakeWindowReads.log("Wake-up: LifeLog reads wait until \"Are you awake?\" at $at, so its text is not held up; the watch was read just before")
        else WakeWindowReads.log("Wake-up: LifeLog reads wait until \"Are you awake?\" at $at, so its text is not held up; the watch could not be read just before (away, busy or a failed read)")
    }

    /**
     * The question is open since [asked]: each watch is read once more ([WakeWindowReads.QUESTION_READ_MS]), so a person
     * who got up since the read before it, or for the question, is not buzzed. Cancelled when it is answered.
     */
    suspend fun during(asked: Long) {
        val from = asked + WakeWindowReads.QUESTION_READ_MS
        val buzz = asked + WakeWindowReads.ANSWER_MS
        WakeWindowReads.log("Wake-up: the question is open, LifeLog reads wait but for one at ${clockText(from)}")
        val fresh = readOnce(from, buzz - WakeWindowReads.ASK_LEAD_MS)
        if (left(buzz) == 0L) return
        val at = clockText(buzz)
        if (fresh) WakeWindowReads.log("Wake-up: LifeLog reads wait until an answer or the buzz at $at; the watch was read during the question")
        else WakeWindowReads.log("Wake-up: LifeLog reads wait until an answer or the buzz at $at; a watch could not be read during the question (away, busy, a failed read, or no time left after another watch)")
    }

    private fun clockText(at: Long) = NightGuard.local(at).toLocalTime().withNano(0)

    private fun left(until: Long) = (until - WakeWindowReads.clock()).coerceAtLeast(0)

    /** Reads each watch once from [since], tried again until [pause], and waits for [pause]. Whether each was read. */
    private suspend fun readOnce(since: Long, pause: Long): Boolean {
        delay(left(since))
        val done = mutableSetOf<String>()
        fun open() = (watches() - done).filterNot { readSince(it, since) }
        // Counted too, not only timed: a phone clock set back never makes this go on.
        for (i in 1..TRIES) {
            if (left(pause) == 0L) break
            for (watch in open()) {
                if (left(pause) == 0L || !connected(watch)) continue
                val out = read(watch)
                if (out == HealthReadScheduler.Outcome.OK || out == HealthReadScheduler.Outcome.SKIPPED_MODEL) done += watch
            }
            if (watches().isNotEmpty() && open().isEmpty()) break
            delay(minOf(RETRY_MS, left(pause)))
        }
        val fresh = watches().isNotEmpty() && open().isEmpty()
        delay(left(pause))
        return fresh
    }

    companion object {
        /**
         * The read starts this long before the question. It takes about 25 s (at most 38 s seen), and the watch ends its
         * link 54 to 72 s after a read and is back about 4 s later: from here that is over too when the question's text goes out.
         */
        const val LEAD_MS = 120_000L
        const val RETRY_MS = 5_000L

        /** A trusted heart rate this new says the watch is worn; the time after which a stopped one says taken off. */
        const val WORN_MS = io.github.excusemi.pulsesquared.autolight.AutoLightPlan.OFF_WRIST_MS

        /**
         * [watches] with the worn one first: the newest trusted heart rate ([heartRateAt], epoch ms) of the last
         * [WORN_MS] before [now]. A watch without one keeps its place after it; without any the order stays.
         */
        fun wornFirst(watches: Set<String>, now: Long, heartRateAt: (watch: String) -> Long?): Set<String> =
            if (watches.size < 2) watches
            else watches.sortedByDescending { w -> heartRateAt(w)?.takeIf { it in now - WORN_MS..now } ?: 0L }.toSet()
        private const val TRIES = 20
    }
}

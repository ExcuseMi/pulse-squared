package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.plugins.PluginHub
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/**
 * Makes the watch buzz (a call alert: the watch's buzz, no beep). [ring]: while the phone rings, at the strongest round
 * from the start (the watch is the signal that goes on while the phone is hushed). [rising]: the wake-up at its time, stronger each round ([round]): more buzzes, shorter pauses. Each buzz
 * waits for the one before to be delivered, so a slow link never gets a burst. Nothing is sent while no watch is
 * connected; it stops when cancelled.
 */
class WatchWakeUpBuzz(private val sendIfConnected: suspend () -> Unit, private val finish: suspend () -> Unit = {}) {
    suspend fun ring() = rising(from = STRONGEST)

    suspend fun rising(from: Int = 0) = finishing {
        var n = from
        while (coroutineContext.isActive) {
            val r = round(n++)
            repeat(r.buzzes) { i ->
                runCatching { sendIfConnected() }
                if (i < r.buzzes - 1) delay(GAP_MS)
            }
            delay(r.pauseMs)
        }
    }

    /** One buzz; the watch keeps the entry on screen until this is cancelled. */
    suspend fun once() = finishing {
        runCatching { sendIfConnected() }
        kotlinx.coroutines.awaitCancellation()
    }

    /** Runs [block], then always [finish] (also when cancelled: the alarm stopped), so the watch's entry goes. */
    private suspend fun finishing(block: suspend () -> Unit) {
        try { block() } finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { finish() } } }
    }

    /** [n] buzzes in a row, [GAP_MS] apart, then done: a short pattern (the heart rate zone alerts). */
    suspend fun times(n: Int) = finishing {
        repeat(n) { i ->
            runCatching { sendIfConnected() }
            if (i < n - 1) delay(GAP_MS)
        }
    }

    /** One round of [rising]: [buzzes] in a row, then a pause. */
    data class Round(val buzzes: Int, val pauseMs: Long)

    companion object {
        /** The first round at full strength: four buzzes, a 5 s pause. */
        const val STRONGEST = 6
        /** Between the buzzes of a round: closer ones get lost on the watch. */
        const val GAP_MS = 1_500L

        /** Round [n] (from 0): one buzz, then up to four; the pause from 20 s down to 5 s. Pure. */
        fun round(n: Int): Round = Round((1 + n / 2).coerceAtMost(4), (20_000L - n * 3_000L).coerceAtLeast(5_000L))

        /**
         * The one App line at the start of a wake-up buzz ([what]: the wake-up or "Still in bed?") from round [from]:
         * its first rounds and where it ends up, so the repeated sends of the same entry read as one pattern. Pure.
         */
        fun patternLine(what: String, from: Int = 0): String {
            fun r(x: Round) = "${x.buzzes} buzz${if (x.buzzes == 1) "" else "es"} then ${x.pauseMs / 1000} s"
            val first = (from until from + 3).map { round(it) }
            val last = round(STRONGEST)
            val rising = from < STRONGEST
            return "Buzz pattern $what: " + (if (rising) "rising, rounds " + first.joinToString(", ") { r(it) } + ", up to ${r(last)}" else "strongest, ${r(last)}") +
                " (buzzes of a round %.1f s apart), the same watch entry sent again for each buzz until stopped".format(java.util.Locale.ROOT, GAP_MS / 1000.0)
        }

        /**
         * The buzz on each connected always-connected watch with its wake-up buzz on. One wake-up is ONE entry on each
         * watch: every buzz sends the same notification id again (the watch buzzes on each update, checked on a
         * GBX-H5600 with Remote help's buzz test), and the entry is deleted when the buzzing ends. Before, every buzz was
         * a new notification, about a hundred per alarm, pushing the person's notifications out of the watch's list.
         * [onShown]: a buzz's text reached every one of those watches (at least one).
         */
        fun using(hub: PluginHub, title: String, text: String, reason: String = PluginHub.WAKE_UP_BUZZ, onShown: () -> Unit = {}): WatchWakeUpBuzz {
            val ids = java.util.concurrent.ConcurrentHashMap<String, Int>()
            return WatchWakeUpBuzz(
                sendIfConnected = {
                    var tried = 0
                    var sent = 0
                    io.github.excusemi.pulsesquared.watch.PerWatch.eachLive { live ->
                        val address = live ?: return@eachLive
                        if (io.github.excusemi.pulsesquared.watch.PerWatch.featureOn(hub.context, address, "wake_up_buzz")) {
                            val id = ids.getOrPut(address) { org.avmedia.gshockapi.NotificationIds.next() }
                            tried++
                            if (hub.buzzWatch(address, id, title, text, reason)) sent++
                        }
                    }
                    if (sent > 0 && sent == tried) onShown()
                },
                finish = {
                    ids.forEach { (address, id) ->
                        // Each watch on its own: one that fails never keeps the others' entries on screen.
                        val ok = runCatching { hub.deleteBuzz(address, id, reason) }.getOrDefault(false)
                        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                            "${reason.replaceFirstChar { it.uppercase() }} on ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} ended: its one entry (id $id) ${if (ok) "deleted" else "not deleted (the watch was away)"}")
                    }
                },
            )
        }
    }
}

/** What counts as a sign of being awake from the watch's readings. Pure. */
object WakeSigns {
    /** The recent heart rate rose this much over the morning's first reading. */
    const val HEART_RISE = 12

    fun heartRose(base: Int, now: Int): Boolean = base > 0 && now - base >= HEART_RISE

    /**
     * The phone in use: screen on and unlocked. A screen on over the lock screen (a message lighting it) is no sign, nor
     * a screen the wake-up page holds ([PageHold]: shown, or lit by its full-screen post and not touched since).
     */
    fun phoneInUse(interactive: Boolean, locked: Boolean, pageHolds: Boolean = false): Boolean = interactive && !locked && !pageHolds

    /**
     * The phone's asleep ended (a SLEEP_STOPPED, also the Sleep API's night segment) is a sign only in the early window;
     * the checks after the alarm wait for a direct sign (an answer, steps, a watch button).
     */
    fun sleepStoppedIsSign(s: WakeState): Boolean = s is WakeState.Early

    /**
     * The sign of a SLEEP_STOPPED in the early window, by its [basis]: what ended the phone's asleep ([AwakeSign], the
     * Sleep API's night segment or its readings).
     */
    fun awakeWhat(basis: String?): String = "awake: " + (
        io.github.excusemi.pulsesquared.phoneevents.AwakeSign.entries.firstOrNull { it.basis == basis }?.text
            ?: when (basis) {
                io.github.excusemi.pulsesquared.phoneevents.SleepDetector.BASIS_SEGMENT -> "the Sleep API's night segment"
                io.github.excusemi.pulsesquared.phoneevents.SleepDetector.BASIS_PHONE,
                io.github.excusemi.pulsesquared.phoneevents.SleepDetector.BASIS_HEART_RATE -> "the phone's sleep detection"
                else -> "the phone's sleep state"
            })

    /**
     * The kind of a SLEEP_STOPPED's sign in the early window: the phone used once is one kind of sign and waits for a
     * second (the alarm still rings), and so does a basis that is not known; any other is known awake, up on its own.
     */
    fun awakeKind(basis: String?): SignKind =
        if (basis != io.github.excusemi.pulsesquared.phoneevents.AwakeSigns.BASIS_PHONE_USED && basis in KNOWN_AWAKE) SignKind.AWAKE else SignKind.PHONE_USE

    private val KNOWN_AWAKE = io.github.excusemi.pulsesquared.phoneevents.AwakeSign.entries.map { it.basis } + listOf(
        io.github.excusemi.pulsesquared.phoneevents.SleepDetector.BASIS_SEGMENT, io.github.excusemi.pulsesquared.phoneevents.SleepDetector.BASIS_PHONE,
        io.github.excusemi.pulsesquared.phoneevents.SleepDetector.BASIS_HEART_RATE)

    /**
     * One LifeLog read in the early window: what it showed and what the app does. The app sees no sleep stages before
     * the night's record: light sleep is the watch's smart alarm's own decision. [base]: the window's first heart rate.
     * New steps enough for a sign have their own line.
     */
    fun windowRead(base: Int?, now: Int?, added: Long): String = "Wake-up window: " + when {
        now == null -> "no sleep data or heart rate from the watch yet, $added new steps, waiting"
        else -> "heart rate $now bpm" + (base?.takeIf { it != now }?.let { " (first read $it)" } ?: "") + ", $added new steps: " +
            (if (base != null && heartRose(base, now)) "heart rate up, no sign on its own" else "no sign of waking") +
            ", waiting (the watch's smart alarm picks light sleep itself)"
    }
}

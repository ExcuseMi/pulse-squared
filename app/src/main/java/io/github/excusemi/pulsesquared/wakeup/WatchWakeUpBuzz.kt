package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.plugins.PluginHub
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * Makes the watch buzz (a call alert: the watch's buzz, no beep). [ring]: while the phone rings, at the strongest round
 * from the start (the watch is the signal that goes on while the phone is hushed). [rising]: the wake-up at its time.
 * Short buzzes get stronger each round ([round]): more buzzes, shorter pauses; as rings ([WakeUpRings]) every round is
 * a full ring from the first on. Each buzz waits for the one before to be delivered, so a slow link never gets a
 * burst. Nothing is sent while no watch is connected; it stops when cancelled.
 */
class WatchWakeUpBuzz(
    private val sendIfConnected: suspend () -> Unit,
    private val finish: suspend () -> Unit = {},
    /** The rounds as rings ([WakeUpRings]) where the watch can; null: short buzzes only. Asked for with [rising]'s and [ring]'s `rings`. */
    private val rings: WakeUpRings.Way? = null,
) {
    /** [rings]: as rings where the watch can ([WakeUpRings]), else and without them the short buzzes. */
    suspend fun ring(rings: Boolean = false, onShort: (round: Int) -> Unit = {}) = rising(from = STRONGEST, rings = rings, onShort = onShort)

    /** [onShort]: once, before the first round of short buzzes, with that round ([patternLine]); never while it only rings. */
    suspend fun rising(from: Int = 0, rings: Boolean = false, onShort: (round: Int) -> Unit = {}) {
        val way = this.rings?.takeIf { rings } ?: return finishing { runCatching { onShort(from) }; short(from) }
        active.incrementAndGet()
        // [WakeUpRings.Way.after] once this one does not count as ringing any more, however long its end took.
        try { finishing({ way.end() }) { ringing(way, from, onShort) } } finally { active.decrementAndGet(); runCatching { way.after() } }
    }

    /** The short buzzes: round after round, each buzz a line in the watch's list. */
    private suspend fun short(from: Int) {
        var n = from
        while (coroutineContext.isActive) shortRound(n++)
    }

    private suspend fun shortRound(n: Int) {
        val r = round(n)
        repeat(r.buzzes) { i ->
            runCatching { sendIfConnected() }
            if (i < r.buzzes - 1) delay(GAP_MS)
        }
        delay(r.pauseMs)
    }

    /**
     * Round after round on the clock, whatever the watch did with the one before (a button there ends the running ring
     * only). A round rings when every watch can now ([WakeUpRings.Way.shortWhy]) and its call went out; else it is the
     * round of the short buzzes of this moment, at once: on a link just set up, with the watch away, after a failed
     * write, and when the link goes or a new one comes while a ring or its pause runs ([calm]).
     * [at]: where the short buzzes would be now, from the alarm's start (the writes' own time not counted, as for them).
     */
    private suspend fun ringing(way: WakeUpRings.Way, from: Int, onShort: (round: Int) -> Unit) {
        var at = WakeUpRings.shortStartMs(from)
        var said: String? = ""
        var shortSaid = false
        while (coroutineContext.isActive) {
            val why = why(way)
            if (why != said) { said = why; runCatching { way.log(WakeUpRings.wayLine("wake-up", why)) } }
            val rang = if (why != null) Rang(0, whole = false) else ringRound(way)
            at += rang.ms
            if (!rang.whole) {
                if (why == null) {
                    val now = why(way)
                    said = now
                    runCatching { way.log(if (now != null) WakeUpRings.wayLine("wake-up", now) else "Buzz pattern wake-up: the call was not written, this round is short buzzes") }
                    if (now == null) said = ""
                }
                val short = WakeUpRings.shortRoundAt(at)
                if (!shortSaid) { shortSaid = true; runCatching { onShort(short) } }
                shortRound(short)
                at += WakeUpRings.shortRoundMs(short)
            }
        }
    }

    private fun why(way: WakeUpRings.Way): String? = runCatching { way.shortWhy() }.getOrElse { "the watch's state could not be read" }

    /** What came of a ring's round: how long it took, and whether it ran [whole] (else the short round of the moment follows at once). */
    private class Rang(val ms: Long, val whole: Boolean)

    /** [block]'s outcome, false when it failed; a stop of the alarm goes through. */
    private suspend fun written(block: suspend () -> Boolean): Boolean = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /**
     * Waits [ms] in steps of [WakeUpRings.WATCH_MS], asking after each whether the watches can still ring: the link
     * went, or a new one came (its list and the ring are gone with the old one). How long it waited when they cannot; null: all of it.
     */
    private suspend fun calm(way: WakeUpRings.Way, ms: Long): Long? {
        var waited = 0L
        while (waited < ms) {
            val step = minOf(WakeUpRings.WATCH_MS, ms - waited)
            delay(step)
            waited += step
            if (waited < ms && why(way) != null) return waited
        }
        return null
    }

    /**
     * One ring: the call, the delete at its length, the pause. Not [Rang.whole]: the call was not written, it went out
     * on a link that is not calm (it waited for a new link: silent there once), or the link changed during the ring or
     * the pause; what went out is deleted then. A call that was written and that the watch does not ring for is not
     * seen here: the next ring follows on the clock.
     */
    private suspend fun ringRound(way: WakeUpRings.Way): Rang {
        // Asked again behind the write: it may have waited, for a new link too.
        if (!written { way.add() } || why(way) != null) {
            // What did go out (another watch, a write whose outcome is not known) does not ring on under the short buzzes.
            written { way.cut(); true }
            return Rang(0, whole = false)
        }
        val rangFor = calm(way, WakeUpRings.RING_MS)
        written { way.cut(); true }
        if (rangFor != null) return Rang(rangFor, whole = false)
        val pausedFor = calm(way, WakeUpRings.PAUSE_MS)
        if (pausedFor != null) {
            // A delete of the ring that did not go out is tried again.
            written { way.cut(); true }
            return Rang(WakeUpRings.RING_MS + pausedFor, whole = false)
        }
        return Rang(WakeUpRings.RING_MS + WakeUpRings.PAUSE_MS, whole = true)
    }

    /** One buzz; the watch keeps the entry on screen until this is cancelled. */
    suspend fun once() = finishing {
        runCatching { sendIfConnected() }
        kotlinx.coroutines.awaitCancellation()
    }

    /** Runs [block], then always [finish] (also when cancelled: the alarm stopped), so the watch's entry goes; [first] before it (the rings' deletes). */
    private suspend fun finishing(first: suspend () -> Unit = {}, block: suspend () -> Unit) {
        try { block() } finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { first() }; runCatching { finish() } } }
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
         * The one App line at the start of a wake-up's short buzzes ([what]: the wake-up or "Still in bed?") from round [from]:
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
         * The buzz on each connected always-connected watch with its wake-up buzz on. One wake-up is one id on each
         * watch: every buzz sends the same notification id again (the watch buzzes on each update, checked on a
         * GBX-H5600 with Remote help's buzz test), which is deleted when the buzzing ends: that marks it read. Each buzz is
         * still a line of its own in the watch's list, and no command of ours takes one out (measured 12-31).
         * [onShown]: a buzz's text reached every one of those watches (at least one).
         */
        fun using(hub: PluginHub, title: String, text: String, reason: String = PluginHub.WAKE_UP_BUZZ, rings: Pair<String, String>? = null, onShown: () -> Unit = {}): WatchWakeUpBuzz {
            val ids = java.util.concurrent.ConcurrentHashMap<String, Int>()
            // The wake-up's lines in the watch's list are counted where the build has the rings: the kept messages go back after them.
            val counted = rings != null && io.github.excusemi.pulsesquared.flavor.Flavor.WAKE_UP_RINGS
            return WatchWakeUpBuzz(
                sendIfConnected = {
                    var tried = 0
                    var sent = 0
                    io.github.excusemi.pulsesquared.watch.PerWatch.eachLive { live ->
                        val address = live ?: return@eachLive
                        if (io.github.excusemi.pulsesquared.watch.PerWatch.featureOn(hub.context, address, "wake_up_buzz")) {
                            val id = ids.getOrPut(address) { org.avmedia.gshockapi.NotificationIds.next() }
                            tried++
                            if (hub.buzzWatch(address, id, title, text, reason)) { sent++; if (counted) WakeUpLinks.line(address) }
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
                // A build without the rings is the short buzzes as they were: no state read and no line of the rings.
                rings = rings?.takeIf { io.github.excusemi.pulsesquared.flavor.Flavor.WAKE_UP_RINGS }?.let { (line1, line2) -> ringsOn(hub, line1, line2) },
            )
        }

        /**
         * The rings of one wake-up on the watches ([WakeUpRings.Way]): every call has an id of its own, so a late delete
         * never ends a later ring, with [line1] as its app and [line2] as its title and text (the watch's pop-up shows
         * the app, then the start of the title; one write). Never kept for sending again.
         */
        private fun ringsOn(hub: PluginHub, line1: String, line2: String): WakeUpRings.Way {
            fun log(line: String) = io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, line)
            fun label(address: String) = io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: address
            fun targets() = io.github.excusemi.pulsesquared.watch.PerWatch.live().filter { io.github.excusemi.pulsesquared.watch.PerWatch.featureOn(hub.context, it, "wake_up_buzz") }
            val calls = WakeUpRings.Calls(
                targets = ::targets,
                ring = { address, id -> hub.ringWatch(address, id, line1, line2) },
                delete = { address, id -> hub.deleteBuzz(address, id) },
                gone = { address, id -> io.github.excusemi.pulsesquared.catalog.OwnAlerts.shared.ended(address, id) },
            )
            return WakeUpRings.Way(
                shortWhy = {
                    val on = targets()
                    if (on.isEmpty()) "no watch to ring is connected" else on.firstNotNullOfOrNull { address ->
                        val watch = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
                        WakeUpRings.shortWhy(
                            on = io.github.excusemi.pulsesquared.flavor.Flavor.WAKE_UP_RINGS,
                            model = io.github.excusemi.pulsesquared.watch.WatchModels.familyName(io.github.excusemi.pulsesquared.data.repository.Watches.nameOf(address)),
                            callVibration = io.github.excusemi.pulsesquared.watchreset.WatchResets.callVibration(watch),
                            setupOver = io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.setupOver == true,
                            calmForMs = WakeUpLinks.calmForMs(address),
                        )?.let { if (on.size > 1) "$it (${label(address)})" else it }
                    }
                },
                add = calls::add,
                cut = calls::cut,
                end = { calls.endLine(calls.end())?.let(::log) },
                after = { putBackAfter(targets()) },
                log = ::log,
            )
        }

        /** The alarms that ring now ([rising] with rings): the kept messages go back after the last of them. */
        private val active = java.util.concurrent.atomic.AtomicInteger(0)

        /** An alarm rings now ([rising] with rings), in a ring or in the pause between two: a routine's Ring does not start over it. */
        fun ringing(): Boolean = active.get() > 0

        /** Whether the kept messages go back now, [WakeUpRings.PUT_BACK_AFTER_MS] after an alarm's end: not while another one rings ([ringing] of them). Pure. */
        internal fun putsBack(ringing: Int, lines: List<Long>): Boolean = ringing <= 0 && lines.isNotEmpty()

        private val putBackScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

        /**
         * [WakeUpRings.PUT_BACK_AFTER_MS] after an alarm's last delete the kept messages its lines pushed out of the
         * list of [watches] go back, silent and marked read; not while another alarm rings by then (the phone took
         * over, the next alarm): that one's end does it.
         */
        private fun putBackAfter(watches: List<String>) {
            watches.forEach { address ->
                putBackScope.launch {
                    delay(WakeUpRings.PUT_BACK_AFTER_MS)
                    val lines = WakeUpLinks.lines(address)
                    if (!putsBack(active.get(), lines)) return@launch
                    runCatching { io.github.excusemi.pulsesquared.notifications.WatchNotifications.forWatch(address)?.putBackPushedOut(lines) }
                }
            }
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

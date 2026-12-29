package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.selects.onTimeout

/**
 * The app's own reconnect of a kept watch whose link dropped. Usually the watch is back within seconds: a companion
 * presence event comes and the app connects it. When that event does not come (after the move to the new app id the
 * link stayed down from 02:59 to 09:36 while the app waited for it), the app connects the watch itself for
 * [WINDOW_MS], at growing gaps ([GAPS_MIN], then [LATER_MS] and after [LONG_AFTER_MS] [LONGEST_MS]), and while the watch
 * is reported away the gaps are at least [AWAY_MS] (its return brings a presence event), and a watch that stays away
 * (reported away, or not known and down for [LONG_AFTER_MS]) backs off: [AWAY_MS], then twice as long each time up to
 * [AWAY_MAX_MS]; a connection starts it over ([awayLong], the redial counts the streak). Each wait also has a phone
 * alarm, so a phone asleep at night still wakes for the try. While the companion service says the watch is present but
 * the link stays down, the presence observation is asked again ([rearmsPresence]). Pure; the coordinator runs it.
 *
 * A watch seen in the last [RECENT_MS] (its link dropped or its presence came back since) is tried at least every
 * [RECENT_CAP_MS], away or not, unless the phone saves battery: on 12-19 a watch on its charger was reported away, the
 * away back-off set the next try an hour later (try 4) and it was down 93 min.
 *
 * A try dials for [WINDOW_MS], time for two attempts of 20 s, at the first [FULL_TRIES] tries: there the second attempt
 * brought back about half of the watches that came back. Of the tries after them nearly none succeeds and none did by
 * its second attempt, so they make one ([ONE_ATTEMPT_MS]), unless something asks for the watch or
 * nothing else can bring it back ([Plan.Window]).
 */
object LinkRedial {
    val GAPS_MIN = listOf(1L, 2L, 5L, 5L, 10L)
    const val LATER_MS = 15 * 60_000L
    const val LONGEST_MS = 30 * 60_000L
    const val LONG_AFTER_MS = 2 * 60 * 60_000L
    const val AWAY_MS = 30 * 60_000L
    const val AWAY_MAX_MS = 4 * 60 * 60_000L
    const val WINDOW_MS = 30_000L
    /** The window of a later try: the time one attempt takes to give up, so no second one starts. */
    const val ONE_ATTEMPT_MS = 20_000L
    const val FULL_TRIES = 2
    const val RECENT_MS = 3 * 60 * 60_000L
    const val RECENT_CAP_MS = 10 * 60_000L

    enum class Step { TRY, WAIT, STOP }

    /** Whether a drop starts the redial: a kept watch, not let go by the person or the app, and none running yet. */
    fun startsOnDrop(kept: Boolean, intended: Boolean, running: Boolean = false): Boolean = kept && !intended && !running

    /**
     * The wait before try [n] (0 is the first) when the link has been down for [downMs]; [present] is what the
     * companion presence said last (false: the watch went away, null: not known); [saver]: the phone saves battery;
     * [unseenMs]: how long since the watch was last seen (its drop, or a presence event after it).
     */
    fun delayBefore(n: Int, downMs: Long, present: Boolean? = null, awayStreak: Int = 0, saver: Boolean = false, unseenMs: Long = downMs): Long {
        val gap = when {
            n < GAPS_MIN.size -> GAPS_MIN[n] * 60_000L
            downMs < LONG_AFTER_MS -> LATER_MS
            else -> LONGEST_MS
        }
        // Seen in the last 3 h: at most 10 min, away or not (the away report of a watch on its charger was wrong, 12-19).
        if (capped(unseenMs, saver)) return minOf(gap, RECENT_CAP_MS)
        // Away: the presence event of its return connects it; a try now and then in case that event does not come,
        // further apart the longer it stays away ([awayStreak] such waits before this one: 30 min, 1 h, 2 h, 4 h).
        return if (awayLong(n, downMs, present, saver, unseenMs)) maxOf(gap, minOf(AWAY_MS shl awayStreak.coerceIn(0, 8), AWAY_MAX_MS)) else gap
    }

    /** Whether the gaps are held to [RECENT_CAP_MS]: the watch was seen in the last [RECENT_MS], no battery saving. */
    fun capped(unseenMs: Long, saver: Boolean): Boolean = !saver && unseenMs < RECENT_MS

    /**
     * Whether the wait before try [n] is one of a watch that stays away: reported away, or not known and down long;
     * never while the gaps are [capped].
     */
    fun awayLong(n: Int, downMs: Long, present: Boolean?, saver: Boolean = false, unseenMs: Long = downMs): Boolean =
        !capped(unseenMs, saver) &&
            ((present == false && n >= 2) || (present == null && n >= GAPS_MIN.size && downMs >= LONG_AFTER_MS))

    /**
     * The schedule of one redial: the try count, the away streak and when the watch was last seen. The coordinator
     * asks [nextWait] before each wait and calls [tried] at each try; a presence event ([presenceAppeared]) counts as
     * seeing the watch and starts the back-off over (the event's own connect is the try at once).
     */
    class Plan(val droppedAt: Long, firstTry: Int = 0) {
        @Volatile var n = firstTry
            private set
        @Volatile private var awayStreak = 0
        /** [awayStreak] before the last [nextWait]: what [joined] goes back to. */
        @Volatile private var streakBefore = 0
        @Volatile private var seenAt = droppedAt

        /** The wait before the next try at [now]; [busyGapMs]: the measurement gate's floor. Counts the away streak. */
        fun nextWait(now: Long, present: Boolean?, saver: Boolean, busyGapMs: Long = 0): Long {
            val downMs = now - droppedAt
            val unseenMs = now - seenAt
            val wait = maxOf(delayBefore(n, downMs, present, awayStreak, saver, unseenMs), busyGapMs)
            streakBefore = awayStreak
            awayStreak = if (awayLong(n, downMs, present, saver, unseenMs)) awayStreak + 1 else 0
            return wait
        }

        /** The asks for the watch so far ([ask]), and how many of them an attempt started after. */
        private val asks = java.util.concurrent.atomic.AtomicInteger()
        @Volatile private var served = 0

        /** The tries that made no attempt ([notDialled]). */
        @Volatile private var idle = 0

        /**
         * The person or the app asked for the watch, the redial starts in a new process, or the watch was seen: the try
         * running now has the full window. An ask no attempt started after (it came between two tries, or in the last
         * attempt of one) counts for the next try, once.
         */
        fun ask() { asks.incrementAndGet() }

        /** The try that just started could not dial (Bluetooth off, the watch list, an update): it is none of the [FULL_TRIES]. */
        fun notDialled() { idle++ }

        /**
         * One try that dials, its index [tryIndex]; [alone]: nothing but a try brings the watch back (no companion
         * presence, no scan), so it always has the full window.
         */
        inner class Window(tryIndex: Int, alone: Boolean) {
            @Volatile private var full = alone || tryIndex - idle < FULL_TRIES

            /** How long it dials; read again before each attempt, an ask may come during it. */
            fun ms(): Long {
                if (asks.get() != served) full = true
                return if (full) WINDOW_MS else ONE_ATTEMPT_MS
            }

            /** An attempt starts now: it serves the asks until here. */
            fun attempt() { served = asks.get() }
        }

        /** A try starts: its index (0 is the first). */
        fun tried(): Int = n++

        /**
         * The try that just started ran no attempt of its own: it met one already running for the watch. It does not
         * count, nor does the wait before it: the next wait is the one this try had, no longer.
         */
        fun joined() {
            if (n > 0) n--
            awayStreak = streakBefore
        }

        /** When the wait running now ends (0: none running); a presence event may bring it closer ([presenceAppeared]). */
        @Volatile var dueAt = 0L

        /** When the app last asked companion presence again itself ([rearmed]); its echo is no sighting. */
        @Volatile private var rearmedAt = Long.MIN_VALUE / 2

        /** The app asks companion presence again at [now] ([rearmsPresence]): the event that follows is its echo. */
        fun rearmed(now: Long) { rearmedAt = now }

        /**
         * Companion presence reported the watch at [now]: seen, the back-off starts over, and a wait running now ends
         * at most [RECENT_CAP_MS] from now ([dueAt]; the event's own connect is the try at once). An event within
         * [REARM_ECHO_MS] after the app's own re-arm is its echo: nothing changes here (a watch that is really gone would
         * otherwise be tried every 10 min forever); its connect still joins the try that is running, which then has the
         * full window, that one try only. True: the wait running now was brought closer.
         */
        fun presenceAppeared(now: Long): Boolean {
            if (now - rearmedAt in 0..REARM_ECHO_MS) return false
            seenAt = maxOf(seenAt, now)
            awayStreak = 0
            streakBefore = 0
            ask()
            val cut = now + RECENT_CAP_MS
            if (dueAt <= cut) return false
            dueAt = cut
            return true
        }
    }

    /** How long after the app's own presence re-arm an event counts as its echo, not as a sighting. */
    const val REARM_ECHO_MS = 2 * 60_000L

    /**
     * Waits until [due] (read again each time [cut] wakes it: a presence event brought it closer), or less when [poke]
     * wakes it (the redial's alarm, the person's ask). Pokes and cuts left over from before the wait are dropped first;
     * at the [first] wait of a redial there are none left over: an early one is for this wait. True: poked.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun waitUntil(poke: kotlinx.coroutines.channels.Channel<Unit>, cut: kotlinx.coroutines.channels.Channel<Unit>, due: () -> Long, now: () -> Long, first: Boolean = false): Boolean {
        while (!first && poke.tryReceive().isSuccess) Unit
        while (cut.tryReceive().isSuccess) Unit
        while (true) {
            val left = due() - now()
            if (left <= 0) return false
            val woke = kotlinx.coroutines.selects.select<Boolean?> {
                poke.onReceive { true }
                cut.onReceive { null }
                onTimeout(left) { false }
            }
            if (woke == true) return true
            if (woke == false && due() - now() <= 0) return false
        }
    }

    /**
     * Whether try [n] asks for the companion presence again (stop and start observing): the third try and every fourth
     * after it, while presence says the watch is present (or does not know) and the link is still down. A presence
     * that went stale (present, no link, no new event) then reports the watch again.
     */
    fun rearmsPresence(n: Int, present: Boolean?): Boolean = present != false && n >= 2 && (n - 2) % 4 == 0

    /**
     * What to do at a try: stop once the watch is back, no longer kept or let go since the drop; wait while Bluetooth is
     * off or the watch list holds connections back (a pairing, another watch chosen); else connect it.
     */
    fun step(kept: Boolean, connected: Boolean, letGo: Boolean, bluetoothOn: Boolean?, admitted: Boolean): Step = when {
        !kept || connected || letGo -> Step.STOP
        bluetoothOn == false || !admitted -> Step.WAIT
        else -> Step.TRY
    }

    /** "1 min", "25 min", "2 h 5 min": how long the link has been down, for the log line. */
    fun downText(ms: Long): String {

        val m = ms / 60_000
        return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
    }

    /**
     * Waits the gap before the next try: [ms], or less when [poke] wakes it (the redial's alarm, the person's ask). A
     * poke left over from before the wait (the alarm of the gap that just ended went off while its try ran: the wait's
     * timeout and its alarm are due at the same moment) is dropped first, so it never skips the gap. True: poked.
     */
    suspend fun waitGap(poke: kotlinx.coroutines.channels.Channel<Unit>, ms: Long): Boolean {
        while (poke.tryReceive().isSuccess) Unit
        return kotlinx.coroutines.withTimeoutOrNull(ms) { poke.receive() } != null
    }
}

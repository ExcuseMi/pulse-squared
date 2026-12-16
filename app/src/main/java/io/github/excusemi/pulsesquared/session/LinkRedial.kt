package io.github.excusemi.pulsesquared.session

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
 */
object LinkRedial {
    val GAPS_MIN = listOf(1L, 2L, 5L, 5L, 10L)
    const val LATER_MS = 15 * 60_000L
    const val LONGEST_MS = 30 * 60_000L
    const val LONG_AFTER_MS = 2 * 60 * 60_000L
    const val AWAY_MS = 30 * 60_000L
    const val AWAY_MAX_MS = 4 * 60 * 60_000L
    const val WINDOW_MS = 30_000L

    enum class Step { TRY, WAIT, STOP }

    /** Whether a drop starts the redial: a kept watch, not let go by the person or the app, and none running yet. */
    fun startsOnDrop(kept: Boolean, intended: Boolean, running: Boolean = false): Boolean = kept && !intended && !running

    /**
     * The wait before try [n] (0 is the first) when the link has been down for [downMs]; [present] is what the
     * companion presence said last (false: the watch went away, null: not known).
     */
    fun delayBefore(n: Int, downMs: Long, present: Boolean? = null, awayStreak: Int = 0): Long {
        val gap = when {
            n < GAPS_MIN.size -> GAPS_MIN[n] * 60_000L
            downMs < LONG_AFTER_MS -> LATER_MS
            else -> LONGEST_MS
        }
        // Away: the presence event of its return connects it; a try now and then in case that event does not come,
        // further apart the longer it stays away ([awayStreak] such waits before this one: 30 min, 1 h, 2 h, 4 h).
        return if (awayLong(n, downMs, present)) maxOf(gap, minOf(AWAY_MS shl awayStreak.coerceIn(0, 8), AWAY_MAX_MS)) else gap
    }

    /** Whether the wait before try [n] is one of a watch that stays away: reported away, or not known and down long. */
    fun awayLong(n: Int, downMs: Long, present: Boolean?): Boolean =
        (present == false && n >= 2) || (present == null && n >= GAPS_MIN.size && downMs >= LONG_AFTER_MS)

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

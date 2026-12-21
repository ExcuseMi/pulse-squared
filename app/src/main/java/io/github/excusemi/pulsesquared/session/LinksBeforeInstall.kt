package io.github.excusemi.pulsesquared.session

/**
 * Before the app's own update is handed to the installer (which ends the process): every watch link is ended the way
 * an app stop ends it, so the update never kills the app in the middle of a link. A running transfer (LifeLog,
 * workouts) is let finish first, at most [TRANSFER_WAIT_MS]; after that the link is ended anyway. The drop is not
 * marked as asked for: when the install does not happen (a confirm not given), the kept watch is connected again as
 * after any drop. From the moment the links end the app connects no watch ([holds]) until the process ends, at most
 * [HOLD_MS]: the system's install step can take minutes and the watch came back in between. Android-free.
 */
object LinksBeforeInstall {
    const val TRANSFER_WAIT_MS = 45_000L

    /** How long connects are held for the install: when it does not happen (cancelled), the app connects again after it. */
    const val HOLD_MS = 3 * 60_000L

    @Volatile var clock: () -> Long = System::currentTimeMillis

    @Volatile private var holdUntil = 0L

    /** Whether the app's connects are held now: the install of its update runs. */
    fun holds(now: Long = clock()): Boolean = now < holdUntil

    /** Holds the app's connects for [HOLD_MS] from now. */
    fun hold(now: Long = clock()) { holdUntil = now + HOLD_MS }

    /** Ends the hold: the install did not start (nothing waits any more); tests too. */
    fun release() { holdUntil = 0L }

    /** The hold whose held line was logged, and for which watches. */
    private var noticedHold = 0L
    private val noticed = mutableSetOf<String>()

    /**
     * Whether the held line of [address] is due: once per hold and watch, whoever asked to connect (the redial, a
     * presence event, a tap). Without it every trigger logged it again (12 times in 90 s).
     */
    @Synchronized
    fun firstNotice(address: String): Boolean {
        if (noticedHold != holdUntil) {
            noticedHold = holdUntil
            noticed.clear()
        }
        return noticed.add(address)
    }

    /** The held line: [name] is not connected until the install ends the process or the hold runs out. */
    fun heldLine(name: String): String =
        "Link: $name waits for the app's update to install (held at most ${HOLD_MS / 60_000} min), then connects"
    const val POLL_MS = 500L

    /** Time for the disconnect to reach the watch before the installer starts. */
    const val SETTLE_MS = 1_000L

    /**
     * The install's order: when Android allows the session install ([allowed]: the app may install apps), the links
     * [end] first, then the [session]; when it does not, the links are left alone and only the [fallback] (the system
     * installer, which asks for the permission itself) runs, as it does after a session that did not start.
     */
    suspend fun install(allowed: Boolean, end: suspend () -> Unit, session: () -> Boolean, fallback: () -> Unit) {
        if (allowed) {
            end()
            if (session()) return
        }
        fallback()
    }

    suspend fun end(
        addresses: Collection<String>,
        transferRuns: () -> Boolean,
        disconnect: (String) -> Unit,
        log: (String) -> Unit,
        waitMs: Long = TRANSFER_WAIT_MS,
        settleMs: Long = SETTLE_MS,
    ) {
        hold()
        if (addresses.isEmpty()) return
        var waited = 0L
        while (transferRuns() && waited < waitMs) {
            kotlinx.coroutines.delay(POLL_MS)
            waited += POLL_MS
        }
        val still = transferRuns()
        log("Update: watch links ended before the install (${addresses.size})" +
            when {
                still -> ", a transfer still ran after ${waitMs / 1000} s"
                waited > 0 -> ", after the running transfer (${waited / 1000} s)"
                else -> ""
            })
        addresses.forEach { a -> runCatching { disconnect(a) } }
        kotlinx.coroutines.delay(settleMs)
    }
}

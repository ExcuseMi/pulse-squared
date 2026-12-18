package io.github.excusemi.pulsesquared.wakeup

/**
 * Whether the lit screen is the wake-up page's own, so it is no sign of the phone in use. On a phone with no lock
 * screen the page that a full-screen post opens turns the screen on unlocked (and Android sends "user present"): that
 * looked like the person using the phone and ended the awake check while nobody touched it (review 12-18).
 *
 * The page holds the screen:
 * - while it is shown;
 * - for [GRACE_MS] after a full-screen post made with the screen off, until the page starts (Android may light the
 *   screen and say "user present" just before it); a page that never shows holds nothing after that;
 * - after a page that started from such a post closes by itself (a proof on the watch or by steps) with the screen on
 *   and no lock screen: until a touch on the page (or leaving it by hand), the screen going off, or the phone's screen
 *   timeout after the close (the screen still on past it means someone is using the phone: the only sign of a touch
 *   outside the app). With a lock screen it holds nothing after the close: an unlock is the person's.
 *
 * Only a real interaction counts: an answer on the page, or using the phone outside it. Memory only: the stored wake
 * state keeps no hold (no stored-format change); a process that dies loses it, and the screen it lit is then counted
 * as before this hold, until it goes off (the page shown again in the new process holds while shown). Pure;
 * [current] is the process's one.
 */
internal class PageHold(private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    private var shown = 0
    /** The time of a full-screen post with the screen off whose page has not started yet. */
    private var postedAt: Long? = null
    /** The page lit the screen and nobody touched it since; held until [litUntil]. */
    private var lit = false
    private var litUntil = Long.MAX_VALUE

    /** A full-screen post of a phase that needs the person; [screenOff]: the screen was off, so its lighting up is ours. */
    @Synchronized fun posted(fullScreen: Boolean, screenOff: Boolean) { if (fullScreen && screenOff) postedAt = now() }

    @Synchronized fun started() {
        shown++
        // The page of the post with the screen off: the lit screen is the page's.
        if (postedAt?.let { now() - it <= GRACE_MS } == true) { lit = true; litUntil = Long.MAX_VALUE }
        postedAt = null
    }

    /**
     * The page is no longer visible. [screenOff]: because the screen went off. [locked]: the lock screen is up, so the
     * person must unlock to use the phone. [timeoutMs]: the phone's screen timeout; past it a screen still on is used.
     */
    @Synchronized fun stopped(screenOff: Boolean, locked: Boolean, timeoutMs: Long) {
        shown = (shown - 1).coerceAtLeast(0)
        if (screenOff || locked) lit = false
        else if (lit) litUntil = now() + timeoutMs.coerceIn(0, MAX_TIMEOUT_MS) + MARGIN_MS
    }

    /** A touch or key on the page, also leaving it by hand (Home, Recents). */
    @Synchronized fun touched() { lit = false; postedAt = null }

    /** The screen went off, or the alarm is done (a new morning starts clean). */
    @Synchronized fun screenOff() { lit = false; postedAt = null }

    /** The lit screen is the page's: no sign of the phone in use. */
    val holds: Boolean @Synchronized get() {
        val t = now()
        return shown > 0 || (lit && t < litUntil) || postedAt?.let { t - it <= GRACE_MS } == true
    }

    companion object {
        @Volatile internal var current = PageHold()
        /** From a full-screen post to its page shown. */
        const val GRACE_MS = 10_000L
        /** Past the screen timeout: the dim stretch and a late screen-off. */
        const val MARGIN_MS = 15_000L
        private const val MAX_TIMEOUT_MS = 30 * 60_000L
    }
}

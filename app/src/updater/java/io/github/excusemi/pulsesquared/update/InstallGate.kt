package io.github.excusemi.pulsesquared.update

/**
 * One install at a time: Install update starts the install (links end, then one session) only when none runs. A second
 * tap while the links end or the session waits for Android's answer started a second session, which Android refused
 * as a duplicate while the first replaced the app. Held from the tap until Android's answer ([release]), at most
 * [MAX_MS] (an answer that never came). Pure.
 */
object InstallGate {
    /** Ending the links (at most 45 s of transfer) plus Android's install step, with room to spare. */
    const val MAX_MS = 5 * 60_000L

    @Volatile var clock: () -> Long = System::currentTimeMillis

    private var since = 0L

    /** Whether the install may start now; true holds the gate until [release] or [MAX_MS]. */
    @Synchronized
    fun tryStart(now: Long = clock()): Boolean {
        if (runs(now)) return false
        since = now
        return true
    }

    /** Whether an install holds the gate now (started, no answer yet, within [MAX_MS]). */
    @Synchronized
    fun runs(now: Long = clock()): Boolean = since != 0L && now - since in 0 until MAX_MS

    /** The install ended (installed, failed, fell back to the system installer): the next tap may start one. */
    @Synchronized
    fun release() { since = 0L }

    /** The App log line for a tap ignored while [version]'s install runs. */
    fun ignoredLine(version: String): String =
        "Update $version: Install update tapped again while its install runs; ignored, the running install goes on"
}

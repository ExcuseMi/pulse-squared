package io.github.excusemi.pulsesquared.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What an install that was tapped does now, for its row: it waits for the watch's running transfer, or it installs. */
enum class InstallStep { WATCH, INSTALLING }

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

    /** The version whose install holds the gate, when it was named. */
    @Volatile var running: String? = null
        private set

    private val _step = MutableStateFlow<InstallStep?>(null)

    /** What the update rows say from the tap on; null: no install runs, or it waits for the person's confirm. */
    val step: StateFlow<InstallStep?> = _step

    /** The running install does [step] now (null: it waits for the person). Nothing when none runs. */
    @Synchronized
    fun say(step: InstallStep?) { _step.value = step.takeIf { runs() } }

    /** Whether the install (of [version]) may start now; true holds the gate until [release] or [MAX_MS]. */
    @Synchronized
    fun tryStart(now: Long = clock(), version: String? = null): Boolean {
        if (runs(now)) return false
        since = now
        running = version
        _step.value = InstallStep.INSTALLING
        return true
    }

    /** Whether an install holds the gate now (started, no answer yet, within [MAX_MS]). */
    @Synchronized
    fun runs(now: Long = clock()): Boolean = since != 0L && now - since in 0 until MAX_MS

    /** The install ended (installed, failed, fell back to the system installer): the next tap may start one. */
    @Synchronized
    fun release() { since = 0L; running = null; _step.value = null }

    /** The App log line for a tap ignored while [version]'s install runs, or the one of [running]. */
    fun ignoredLine(version: String, running: String? = null): String =
        if (running != null && running != version) "Update $version: Install update tapped while the install of $running runs; ignored, that one goes on"
        else "Update $version: Install update tapped again while its install runs; ignored, the running install goes on"
}

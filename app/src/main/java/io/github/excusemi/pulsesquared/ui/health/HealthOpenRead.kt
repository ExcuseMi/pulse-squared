package io.github.excusemi.pulsesquared.ui.health

/**
 * Opening the Health screen starts one read of a step-counter watch by itself: not when one is running, and not
 * again within [MIN_GAP_MS] of the last one started on open. Never a LifeLog transfer (the H5600 family): opening or
 * going back to a page reads nothing, the background read keeps it fresh and the refresh button reads on request
 * (a transfer started by a page took the link from the person's own settings reads). Process-wide ([shared]), so a screen recreated by
 * the navigation counts as the same open. Pure, the clock and the running flag are passed in.
 */
class HealthOpenRead(
    private val clock: () -> Long = System::currentTimeMillis,
    private val running: () -> Boolean = { H5600Session.busy(H5600Session.watch()) },
) {
    @Volatile private var lastStartMs: Long? = null

    /** True when this open should start a read; records the start. */
    @Synchronized
    fun tryStart(lifeLog: Boolean = false): Boolean {
        if (lifeLog || running()) return false
        val now = clock()
        val last = lastStartMs
        if (last != null && now - last < MIN_GAP_MS) return false
        lastStartMs = now
        return true
    }

    companion object {
        const val MIN_GAP_MS = 60_000L
        val shared = HealthOpenRead()
    }
}

package io.github.excusemi.pulsesquared.widget

import java.util.concurrent.ConcurrentHashMap

/**
 * Which watches the home screen widget calls connected: one with a link at once, one without from [GRACE_MS] after its
 * link went, so a short drop does not show. Followed from the app's own links ([follow]); nothing is known of the time
 * before the process, so at its start none is connected. [clock]: ms, the phone's sleep counted.
 */
internal class WidgetLink(private val clock: () -> Long) {
    @Volatile private var up: Set<String> = emptySet()
    private val left = ConcurrentHashMap<String, Long>()

    /** [now] have a link (addresses, upper case). [held]: something keeps the app running, so it can still say later that a link is gone. True: draw. */
    fun follow(now: Set<String>, held: Boolean): Boolean {
        val gone = up - now
        val came = now - up
        if (held) gone.forEach { left[it] = clock() }
        up = now
        came.forEach(left::remove)
        return came.isNotEmpty() || (gone.isNotEmpty() && !held)
    }

    fun connected(address: String): Boolean = address.uppercase().let { a -> a in up || left[a]?.let { clock() - it < GRACE_MS } == true }

    /** Until the next one that went counts as gone, ms; null: none waits. Those whose time is over are forgotten. */
    fun wait(): Long? = until()?.let { it - clock() }

    /** [wait] as a time of the clock. */
    fun until(): Long? {
        val now = clock()
        left.entries.removeIf { now - it.value >= GRACE_MS }
        return left.values.minOrNull()?.let { it + GRACE_MS }
    }

    /** As at the start of the process. */
    @androidx.annotation.VisibleForTesting
    fun forget() { up = emptySet(); left.clear() }

    companion object {
        const val GRACE_MS = 60_000L
    }
}

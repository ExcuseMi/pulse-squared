package io.github.excusemi.pulsesquared.routine.live

import java.util.concurrent.ConcurrentHashMap

/**
 * Which watches a phone notification went to lately, by its status bar key and the watch, with the strongest pattern:
 * two routines that forward one notification within [WINDOW_MS] buzz a watch once, and a routine for another watch
 * still reaches its own. Thread safe.
 */
class ForwardGuard {
    private val sent = ConcurrentHashMap<String, Pair<Long, Int>>()

    /**
     * The [targets] (addresses, or [later]) that still take [key] with a pattern of [strength] at [now], marked as
     * sent; an [update] goes to all of them.
     */
    @Synchronized
    fun take(key: String, targets: List<String>, strength: Int, now: Long, update: Boolean): List<String> {
        val fresh = targets.filter { t ->
            val before = sent["$key|${t.uppercase()}"]
            update || before == null || now - before.first >= WINDOW_MS || before.second < strength
        }
        fresh.forEach { sent["$key|${it.uppercase()}"] = now to strength }
        sent.entries.removeIf { now - it.value.first > FORGET_MS }
        return fresh
    }

    /** The phone call [key] ended, or the notification [key] has news: the next post under the same key is a new one, however soon it comes. */
    @Synchronized
    fun forget(key: String) { sent.keys.removeIf { it.substringBeforeLast('|') == key } }

    companion object {
        const val WINDOW_MS = 10_000L
        const val FORGET_MS = 60_000L

        /** The guard's target when no watch is connected: the routine's watch, for its next link. */
        fun later(watch: String): String = "later:$watch"
    }
}

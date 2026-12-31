package io.github.excusemi.pulsesquared.session

import java.util.concurrent.ConcurrentHashMap

/**
 * A LifeLog read the watch answered busy (reason 4, after its `3D 11` pause): the watch stays busy until that link
 * ends, which it does itself only minutes later, and every read until then is busy too. A new link clears it. So the
 * app marks the read for the next link ([markNextLink]) and ends the link itself ([endLink]: disconnect and connect
 * again), at most once per watch in [MIN_GAP_MS] so a watch that stays busy on new links is not cycled. Any caller's
 * read counts (background, a tap, a routine). Android-free; the app sets the hooks.
 */
object BusyRelink {
    const val MIN_GAP_MS = 10 * 60_000L

    /** How long after the app ended the link it connects the watch again, when it did not come back by itself. */
    const val RELINK_AFTER_MS = 3_000L

    /** The read of [key] runs at its next link. */
    @Volatile var markNextLink: (key: String) -> Unit = {}

    /** Ends the link of [address] and connects it again. */
    @Volatile var endLink: (address: String) -> Unit = {}

    @Volatile var log: (String) -> Unit = {}

    @Volatile var clock: () -> Long = System::currentTimeMillis

    /** How long after the app ended a link the watch's next link counts as the app's own relink ([ownRelink]). */
    const val OWN_RELINK_MS = 60_000L

    private val ended = ConcurrentHashMap<String, Long>()

    /**
     * Whether a link of [key] that comes up now is the app's own relink: the app ended its link less than
     * [OWN_RELINK_MS] ago. Such a link is the phone's (the watch reports kind 0), not the person's connect press.
     */
    fun ownRelink(key: String, now: Long = clock()): Boolean = ended[key]?.let { now - it in 0 until OWN_RELINK_MS } == true

    /**
     * The LifeLog read of the watch [address] (key [key], shown as [label]) was left for the next link;
     * [busy]: the watch stays without an answer until this link ends, [why] says how it knows. True when the link is ended now.
     */
    fun onLeft(address: String, key: String, label: String, busy: Boolean, why: String = "the watch is busy"): Boolean {
        if (key.isBlank()) return false
        runCatching { markNextLink(key) }
        if (!busy || address.isBlank()) return false
        val now = clock()
        var end = false
        ended.compute(key) { _, at -> if (at == null || now - at !in 0 until MIN_GAP_MS) { end = true; now } else at }
        if (!end) {
            log("LifeLog: $label: $why, again within ${MIN_GAP_MS / 60_000} min of the last relink; read at the next link")
            return false
        }
        log("LifeLog: $label: $why; the app ends the link now and connects again, the next link reads")
        runCatching { endLink(address) }
        return true
    }

    /** Forgets every relink (tests). */
    fun reset() = ended.clear()
}

package io.github.excusemi.pulsesquared.catalog

import java.util.concurrent.ConcurrentHashMap

/**
 * The app's own buzz entries on each watch ([io.github.excusemi.pulsesquared.plugins.PluginHub.buzzWatch]: the wake-up
 * buzz and "Are you awake?", reason [io.github.excusemi.pulsesquared.plugins.PluginHub.WAKE_UP_BUZZ] only: other buzzes
 * are not recorded). The watch shows such an entry as an alert screen and sets
 * `0x28` b8 bit 04 while it does, the bit [WatchBusyGate] reads as a measurement (morning 12-19: set from the alarm's
 * buzz at 11:30, clear at 11:42 after the stop, set again with each buzz, still set 40 s after a delete; reads, the
 * alarm check and the reconnects waited for up to 30 min). While an entry is live, and [AFTER_MS] after the last one
 * is deleted (the screen stays a little), the bit is that alert ([showing]).
 *
 * Memory only. Per address (upper case). Pure; [clock] is monotonic.
 */
class OwnAlerts(private val clock: () -> Long) {
    /** [live]: id to when it was first sent. */
    private data class Shown(val live: Map<Int, Long>, val endedAt: Long, val reason: String)

    private val shown = ConcurrentHashMap<String, Shown>()

    /** The entry [id] was sent to [address] for [reason] (each buzz sends it again: one entry). */
    fun sent(address: String, id: Int, reason: String) {
        if (address.isBlank()) return
        val now = clock()
        shown.compute(address.uppercase()) { _, s ->
            val o = s ?: Shown(emptyMap(), Long.MIN_VALUE / 2, reason)
            o.copy(live = o.live + (id to (o.live[id] ?: now)), reason = reason)
        }
    }

    /** The entry [id] on [address] was deleted (or the buzz ended with the watch away: it may stay a little, as after a delete). */
    fun ended(address: String, id: Int) {
        if (address.isBlank()) return
        val now = clock()
        shown.computeIfPresent(address.uppercase()) { _, s -> if (id in s.live) s.copy(live = s.live - id, endedAt = now) else s }
    }

    /** The reason of the alert [address] shows now (live, or ended within [AFTER_MS]); null: none of ours. */
    fun showing(address: String): String? {
        val s = shown[address.uppercase()] ?: return null
        val now = clock()
        // A live entry counts at most [LIVE_MAX_MS]: one whose delete was lost never hides a real measurement for long.
        if (s.live.values.any { now - it in 0..LIVE_MAX_MS }) return s.reason
        return s.reason.takeIf { now - s.endedAt in 0..AFTER_MS }
    }

    companion object {
        /** After the last delete the watch's alert screen may stay this long (40 s seen on 12-19). */
        const val AFTER_MS = 60_000L
        /** The longest a wake-up buzz entry stays: the awake hour after a heavy sleeper's ringing. */
        const val LIVE_MAX_MS = 3 * 60 * 60_000L

        val shared = OwnAlerts { android.os.SystemClock.elapsedRealtime() }

        /** The words for the log: "our wake-up alert", or "our alert (a routine's buzz)". Pure. */
        fun words(reason: String): String =
            if (reason == io.github.excusemi.pulsesquared.plugins.PluginHub.WAKE_UP_BUZZ) "our wake-up alert" else "our alert ($reason)"
    }
}

package io.github.excusemi.pulsesquared.catalog

import java.util.concurrent.ConcurrentHashMap

/**
 * Holds the app's settings writes to one watch while it asks not to be changed: its `0x28` has bit 0x04 of byte 8 set
 * ("0x28 b8=04", code byte first, [org.avmedia.gshockapi.io.WatchCondition.NO_CHANGE]). A held write waits as a
 * waiting change ([SettingQueue]) and goes out when a `0x28` with the bit clear comes ([onRelease]). The app's
 * automatic time adjustment is left out meanwhile. Reads and the wake-up buzz are no writes and go on. Per watch:
 * another watch is never held. A bit that stays set is let go after [maxHoldMs], as a safety net; it holds again only
 * after a clear `0x28`. Android-free.
 */
class WatchBusyGate(
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxHoldMs: Long = MAX_HOLD_MS,
    private val log: (String) -> Unit = {},
) {
    /** One watch held since [since] (its address [address]), the bit last seen at [lastSeenAt], the writes that wait. */
    data class Hold(
        val address: String, val since: Long, val lastSeenAt: Long, val b8: Int, val waits: Set<String> = emptySet(),
        /** Held until the watch's next link ([busyUntilLink]): a clear `0x28` does not end it. */
        val untilLink: Boolean = false,
    ) {
        val why: String get() = if (untilLink) "watch busy, reason 4" else "0x28 b8 bit 04"
    }

    private val holds = ConcurrentHashMap<String, Hold>()

    /** Watches let go by the safety bound: not held again until a clear `0x28`. */
    private val expired = ConcurrentHashMap.newKeySet<String>()

    /** How many waiting changes [watch] has (the release line names them). */
    @Volatile var waitingCount: (watch: String) -> Int = { 0 }

    /** The hold of [watch] (address [address]) ended: its waiting changes go out. */
    @Volatile var onRelease: (watch: String, address: String) -> Unit = { _, _ -> }

    /** A watch was held or let go (the reads come more often while one is held). */
    @Volatile var onChange: () -> Unit = {}

    /** A `0x28` answer or notice [frame] (code byte first) of the watch with key [watch] and address [address]. */
    fun onCondition(watch: String, address: String, frame: ByteArray) {
        if (watch.isBlank() || frame.size <= BYTE || (frame[0].toInt() and 0xFF) != CODE) return
        val b8 = frame[BYTE].toInt() and 0xFF
        if (b8 and BIT != 0) busy(watch, address, b8) else {
            expired.remove(watch)
            if (holds[watch]?.untilLink != true) release(watch, "0x28 b8 bit 04 clear")
        }
    }

    /**
     * The watch answered a LifeLog poll busy (reason 4): in that state it refuses writes (GATT 132) until it ends the
     * link itself, so writes to [watch] wait for its next link ([onLink]).
     */
    fun busyUntilLink(watch: String, address: String) {
        if (watch.isBlank()) return
        val now = clock()
        var started = false
        holds.compute(watch) { _, h ->
            if (h == null) { started = true; Hold(address, now, now, 0, untilLink = true) } else h.copy(address = address.ifBlank { h.address }, untilLink = true)
        }
        if (started) {
            log("$PREFIX (watch busy, reason 4): settings writes wait for its next link${tag(watch)}")
            onChange()
        }
    }

    /** A new link of [watch]: a hold until the next link ([busyUntilLink]) ends and its waiting changes go out. */
    fun onLink(watch: String) {
        if (holds[watch]?.untilLink == true) release(watch, "a new link")
    }

    /** Whether writes to [watch] wait now. The safety bound is applied here too. */
    fun holds(watch: String): Boolean {
        val h = holds[watch] ?: return false
        if (clock() - h.since < maxHoldMs) return true
        expire(watch)
        return false
    }

    /** Whether any watch is held now. */
    fun anyHeld(): Boolean = holds.keys.any(::holds)

    /** [what] (a setting id, "watch alarms", a plugin's settings, the time adjustment) for [watch] was held: one line. */
    fun held(watch: String, what: String) {
        val h = holds.computeIfPresent(watch) { _, h -> h.copy(waits = h.waits + what) } ?: return
        log("$PREFIX (${h.why}): $what waits${tag(watch)}")
    }

    /** The safety bound passed for [watch] (a timer calls it): let go when it is still held. */
    fun checkBound(watch: String) {
        val h = holds[watch] ?: return
        if (clock() - h.since >= maxHoldMs) expire(watch)
    }

    /** Every watch held now, for Remote help. */
    fun state(): Map<String, Hold> = holds.toMap()

    private fun busy(watch: String, address: String, b8: Int) {
        if (watch in expired) return
        val now = clock()
        var started = false
        holds.compute(watch) { _, h ->
            if (h == null) { started = true; Hold(address, now, now, b8) } else h.copy(address = address.ifBlank { h.address }, lastSeenAt = now, b8 = b8)
        }
        if (started) {
            log("$PREFIX (0x28 b8 bit 04): settings writes wait${tag(watch)}")
            onChange()
        }
    }

    private fun expire(watch: String) {
        if (holds[watch] == null) return
        expired.add(watch)
        release(watch, "still set after ${maxHoldMs / 60_000} min, let go as a safety net")
    }

    private fun release(watch: String, why: String) {
        val h = holds.remove(watch) ?: return
        val n = runCatching { waitingCount(watch) }.getOrDefault(0)
        log("$PREFIX (${h.why}) released ($why): $n waiting changes sent${tag(watch)}")
        onChange()
        runCatching { onRelease(watch, h.address) }
    }

    private fun tag(watch: String) = " [$watch]"

    companion object {
        const val CODE = org.avmedia.gshockapi.io.WatchCondition.CODE
        /** Byte 8 of the frame, code byte first: "28 05 20 00 00 FA 00 00 04 00". */
        const val BYTE = org.avmedia.gshockapi.io.WatchCondition.CHANGE_POSITION
        const val BIT = org.avmedia.gshockapi.io.WatchCondition.NO_CHANGE
        const val MAX_HOLD_MS = 45 * 60_000L
        const val PREFIX = "Watch asks not to be changed"

        /** The app's one gate: every settings write of the app asks it ([CatalogStore], [SettingQueue], the plugins, the alarms, the time). */
        val shared = WatchBusyGate(log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) })
    }
}

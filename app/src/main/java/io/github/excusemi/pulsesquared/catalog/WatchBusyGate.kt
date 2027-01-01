package io.github.excusemi.pulsesquared.catalog

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.channels.awaitClose

/**
 * One watch busy in a measurement or exercise screen: its `0x28` has bit 0x04 of byte 8 set ("0x28 b8=04", code byte
 * first, [org.avmedia.gshockapi.io.WatchCondition.NO_CHANGE]). Traffic on the link then disturbed the measurement (the
 * watch showed ERROR during a breathing exercise's preparation while the app read it), so while it is set the app
 * leaves the watch alone: no LifeLog read ([org.avmedia.gshockapi.io.WatchQuiet] ends one before START), no settings
 * reads but `0x28`, no settings writes (each waits as a waiting change, [SettingQueue]), no time adjustment (as the
 * watch's own app), no faster reads. Only its `0x28` is read again, at [CHECK_GAPS_MS] ([dueChecks]); a reconnect
 * waits as long. Bit 04 is set for a message's pop-up or the open message list too, which lasts seconds: while a change
 * the person made waits, or when the bit was first seen within a minute after a message of ours, the `0x28` is read a few
 * times sooner, once per hold ([SOON_GAPS_MS]), then at the normal gaps. When a `0x28` with the bit clear comes the hold ends ([onRelease], [onFree]): what waited runs then.
 * A person's tap and a ringing wake-up alarm go through ([org.avmedia.gshockapi.io.WatchQuiet.Through]).
 *
 * Per watch: another watch is never held. A bit that stays set is let go after [maxHoldMs], as a safety net; it holds
 * again only after a clear `0x28`. A LifeLog poll answered busy (reason 4) holds the writes until the next link
 * ([busyUntilLink]): that hold is no measurement. Android-free.
 *
 * Times ([clock]) are monotonic, the clock the library stamps each `0x28` with ([org.avmedia.gshockapi.io.WatchQuiet.clock]):
 * a step of the phone's clock changes neither the order of the `0x28` nor the safety bound. [wall] is for text only.
 */
class WatchBusyGate(
    private val clock: () -> Long = org.avmedia.gshockapi.io.WatchQuiet::now,
    private val maxHoldMs: Long = MAX_HOLD_MS,
    private val log: (String) -> Unit = {},
    private val wall: () -> Long = System::currentTimeMillis,
) {
    /** One watch held since [since] (its address [address]), the bit last seen at [lastSeenAt], what waits. */
    data class Hold(
        val address: String, val since: Long, val lastSeenAt: Long, val b8: Int, val waits: Set<String> = emptySet(),
        /** Held until the watch's next link ([busyUntilLink]): a clear `0x28` does not end it. */
        val untilLink: Boolean = false,
        /** The `0x28` checks made so far ([checked]) and when the next one is due. */
        val checks: Int = 0,
        val nextCheckAt: Long = 0L,
        /** The reconnect tries made while unlinked ([reconnectTried]), their own count, and since when it is unlinked (0: linked). */
        val reconnects: Int = 0,
        /** The bit was first seen shortly after a message of ours ([afterMessage]). */
        val message: Boolean = false,
        /** The sooner checks made ([SOON_GAPS_MS]): -1 not begun, all of them: over for this hold. */
        val soon: Int = -1,
        val unlinkedSince: Long = 0L,
    ) {
        val why: String get() = if (untilLink) "watch busy, reason 4" else BIT_WORDS
    }

    private val holds = ConcurrentHashMap<String, Hold>()

    /** An `0x28` is judged (older or not) and taken in one step: the tap's and the library's may come at once. */
    private val lock = Any()

    /** When the newest `0x28` taken of each watch came: an older one (a copy passed on later) changes nothing. */
    private val newest = ConcurrentHashMap<String, Long>()

    /** Watches let go by the safety bound: not held again until a clear `0x28`. */
    private val expired = ConcurrentHashMap.newKeySet<String>()

    /**
     * The reason of our own alert the watch with the address shows now ([OwnAlerts.showing]); null: none. Bit 04 set
     * then is that alert's screen, no measurement: nothing is held for it. A hold already running stays (a real
     * measurement started before the alert).
     */
    @Volatile var ownAlert: (address: String) -> String? = { null }

    /**
     * Bit 04 of [watch] was taken for our alert: when the alert is gone the runtime reads the `0x28` again, so a real
     * measurement started meanwhile is held ([ownPending]).
     */
    @Volatile var onOwnAlert: (watch: String, address: String) -> Unit = { _, _ -> }

    /** True while [watch]'s last bit 04 was taken for our alert and no clear `0x28` or hold came since. */
    fun ownPending(watch: String): Boolean = ownSaid.containsKey(watch)

    /** Watches (to their address) whose bit 04 was said to be our alert, until a clear `0x28` or a real hold: one line each time. */
    private val ownSaid = ConcurrentHashMap<String, String>()

    /** Whether a message of ours alerted on the watch [watch] (address) less than a minute ago. */
    @Volatile var afterMessage: (watch: String, address: String) -> Boolean = { _, _ -> false }

    /** Whether a change the person made waits for [watch] and may go out once it is free. */
    @Volatile var personWaits: (watch: String) -> Boolean = { false }

    /** The sooner checks of [watch] (address) begin, or go on at a new link: a timer finer than the minute's asks [dueChecks]. */
    @Volatile var onSoon: (watch: String, address: String) -> Unit = { _, _ -> }

    /** How many waiting changes [watch] has (the release line names them). */
    @Volatile var waitingCount: (watch: String) -> Int = { 0 }

    /** The hold of [watch] (address [address]) ended: its waiting changes go out. */
    @Volatile var onRelease: (watch: String, address: String) -> Unit = { _, _ -> }

    /** A watch was held or let go. */
    @Volatile var onChange: () -> Unit = {}

    /** The `0x28` of [watch] (address) is read at once (a new link of a measuring watch); not counted by [dueChecks]. */
    @Volatile var onCheckNow: (watch: String, address: String) -> Unit = { _, _ -> }

    /** Called after [onRelease] with what waited ([held]): each part runs its own work again (the LifeLog read, the alarm check). */
    val onFree: MutableList<(watch: String, address: String, waited: Set<String>) -> Unit> = CopyOnWriteArrayList()

    /**
     * A `0x28` answer or notice [frame] (code byte first) of the watch with key [watch] and address [address], received
     * at [at]. One received before the newest one taken is ignored: a LifeLog read's `0x28`, passed on at its end, must
     * not end a hold a busy notice started during the read.
     */
    fun onCondition(watch: String, address: String, frame: ByteArray, at: Long = clock()) {
        if (watch.isBlank() || frame.size <= BYTE || (frame[0].toInt() and 0xFF) != CODE) return
        val b8 = frame[BYTE].toInt() and 0xFF
        val set = b8 and BIT != 0
        // Judged and taken under the lock; what follows (lines, the release's work) runs after it.
        val after: () -> Unit = synchronized(lock) {
            val last = newest[watch]
            if (last != null && at < last) {
                if (set != (holds[watch]?.untilLink == false)) {
                    val line = "$PREFIX: an older 0x28 (b8 bit 04 ${if (set) "set" else "clear"}, ${last - at} ms before the newest) ignored${tag(watch)}"
                    val said: () -> Unit = { log(line) }
                    return@synchronized said
                }
                return@synchronized NOTHING
            }
            newest[watch] = at
            val own = if (set && holds[watch] == null) runCatching { ownAlert(address) }.getOrNull() else null
            if (own != null) {
                if (ownSaid.put(watch, address) != null) return@synchronized NOTHING
                val line = "$PREFIX: not held, 0x28 b8 bit 04 set while the watch shows ${OwnAlerts.words(own)} (its alert screen, no measurement)${tag(watch)}"
                val said: () -> Unit = { log(line); runCatching { onOwnAlert(watch, address) } }
                return@synchronized said
            }
            ownSaid.remove(watch)
            if (set) busy(watch, address, b8) else {
                expired.remove(watch)
                if (holds[watch]?.untilLink != true) release(watch, "0x28 b8 bit 04 clear") else NOTHING
            }
        }
        after()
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

    /**
     * A new link of [watch]. A new link alone frees nothing (the watch was back in a measurement screen minutes after
     * one): a reason 4 hold now waits like the bit, for an `0x28` with b8 bit 04 clear, which is read at once.
     */
    fun onLink(watch: String) {
        val now = clock()
        var turned = false
        // Linked again: the reconnect count starts over, and the 0x28 is read at once ([onCheckNow]). That read is
        // not counted as a check: the gaps of the checks go on as they were.
        val h = holds.computeIfPresent(watch) { _, h ->
            if (h.untilLink) turned = true
            // This link's own read comes now: a sooner check that fell due while away waits its gap again.
            val next = if (h.untilLink) now + gap(0) else SOON_GAPS_MS.getOrNull(h.soon)?.let { now + it } ?: h.nextCheckAt
            h.copy(untilLink = false, nextCheckAt = next, reconnects = 0, unlinkedSince = 0L)
        } ?: run {
            // Away when our alert ended: the 0x28 that was our alert is read again on this link.
            ownSaid[watch]?.let { address -> runCatching { onOwnAlert(watch, address) } }
            return
        }
        if (turned) log("$PREFIX (watch busy, reason 4): a new link, still held until a 0x28 with b8 bit 04 clear${tag(watch)}")
        runCatching { onCheckNow(watch, h.address) }
        if (h.soon in SOON_GAPS_MS.indices) runCatching { onSoon(watch, h.address) }
    }

    /**
     * The watch kept as [from] is known as [to] from now on (paired again, [io.github.excusemi.pulsesquared.plugins.joined]):
     * its hold goes along. Left under [from] no `0x28` would end it, while [measuringAt] still found it by its address.
     * A clear `0x28` that came under [to] meanwhile ends it now.
     */
    fun joined(from: String, to: String) {
        if (from == to || to.isBlank()) return
        val after = synchronized(lock) {
            // With no hold the newest one is clear, unless its bit 04 was taken for our own alert or let go by the safety bound.
            val clearAt = newest[to]?.takeIf { holds[to] == null && !ownSaid.containsKey(to) && to !in expired }
            newest.remove(from)?.let { at -> newest.merge(to, at, ::maxOf) }
            if (expired.remove(from)) expired.add(to)
            ownSaid.remove(from)?.let { ownSaid[to] = it }
            // The hold of the link it has now; what waited under either key runs when it ends.
            val h = holds.remove(from)
            if (h != null) holds.merge(to, h) { old, new -> new.copy(waits = old.waits + new.waits) }
            if (h != null && !h.untilLink && clearAt != null && clearAt > h.lastSeenAt) release(to, "0x28 b8 bit 04 clear, under its new id") else NOTHING
        }
        after()
        onChange()
    }

    /** Whether writes to [watch] wait now. The safety bound is applied here too. */
    fun holds(watch: String): Boolean {
        val h = holds[watch] ?: return false
        if (clock() - h.since < maxHoldMs) return true
        expire(watch)
        return false
    }

    /** Whether [watch] is in a measurement or exercise screen now (b8 bit 04, not a reason 4 hold): nothing but its `0x28` goes to it. */
    fun measuring(watch: String): Boolean = holds(watch) && holds[watch]?.untilLink == false

    /** Whether the watch with the address [address] is [measuring] (the library asks by address). */
    fun measuringAt(address: String): Boolean =
        address.isNotBlank() && holds.entries.any { (w, h) -> h.address.equals(address, ignoreCase = true) && measuring(w) }

    /** Whether the watch with the address [address] is free of a measurement: now, then true at the end of each of its holds. */
    fun free(address: String): kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.callbackFlow {
        val ended: (String, String, Set<String>) -> Unit = { _, a, _ -> if (a.equals(address, ignoreCase = true)) trySend(true) }
        // Before the first look: a hold that ends in between is not missed.
        onFree += ended
        trySend(!measuringAt(address))
        awaitClose { onFree -= ended }
    }

    /** Whether the watch with the address [address] is held in any way (its connection setup writes wait then). */
    fun heldAt(address: String): Boolean =
        address.isNotBlank() && holds.entries.any { (w, h) -> h.address.equals(address, ignoreCase = true) && holds(w) }

    /** Whether any watch is held now. */
    fun anyHeld(): Boolean = holds.keys.any(::holds)

    /**
     * [what] (a setting id, "watch alarms", the LifeLog read, the time adjustment) for [watch] was held: one line the
     * first time in a hold, then nothing (a read tried every minute says it once).
     */
    fun held(watch: String, what: String) {
        var first = false
        val h = holds.computeIfPresent(watch) { _, h -> first = what !in h.waits; h.copy(waits = h.waits + what) } ?: return
        if (first) log("$PREFIX (${h.why}): $what waits${tag(watch)}")
        soon(watch)
    }

    /** Whether the sooner checks of [h] have a reason: the person's change waits, or anything does for a hold that began after our message. */
    private fun soonWanted(watch: String, h: Hold): Boolean =
        runCatching { personWaits(watch) }.getOrDefault(false) || h.message && h.waits.isNotEmpty()

    /** Begins the sooner checks of [watch] when they have a reason and did not run in this hold. */
    private fun soon(watch: String) {
        val seen = holds[watch]?.takeIf { it.soon < 0 && !it.untilLink } ?: return
        if (!soonWanted(watch, seen)) return
        var begun = false
        val h = holds.computeIfPresent(watch) { _, h ->
            if (h.soon >= 0 || h.untilLink) h
            else { begun = true; h.copy(soon = 0, nextCheckAt = minOf(h.nextCheckAt, clock() + SOON_GAPS_MS[0])) }
        }
        if (!begun || h == null) return
        log("$PREFIX: something waits, its 0x28 is read again sooner, ${SOON_GAPS_MS.size} times at most${tag(watch)}")
        runCatching { onSoon(watch, h.address) }
    }

    /** How long until the next of the sooner checks of [watch]; null when none is to come (free, over, not begun). */
    fun soonInMs(watch: String, now: Long = clock()): Long? =
        holds[watch]?.takeIf { !it.untilLink && it.soon in SOON_GAPS_MS.indices }?.let { (it.nextCheckAt - now).coerceAtLeast(0L) }

    /**
     * The measuring watches whose next `0x28` check is due at [now]: each is counted as checked ([CHECK_GAPS_MS] to
     * the next; the sooner ones have their own count, and end when nothing waits any more). A watch whose address is not [connected] is no check and is not counted (its reconnects have their
     * own count, [reconnectTried]). Pairs of key and address.
     */
    fun dueChecks(now: Long = clock(), connected: (address: String) -> Boolean = { true }): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (w in holds.keys) {
            if (!measuring(w)) continue
            if (!runCatching { connected(holds[w]?.address.orEmpty()) }.getOrDefault(false)) continue
            var due = false
            val wanted = holds[w]?.let { it.soon !in SOON_GAPS_MS.indices || soonWanted(w, it) } ?: continue
            holds.computeIfPresent(w) { _, h ->
                when {
                    h.untilLink || now < h.nextCheckAt -> h
                    h.soon !in SOON_GAPS_MS.indices -> { due = true; h.copy(checks = h.checks + 1, nextCheckAt = now + gap(h.checks + 1)) }
                    !wanted -> h.copy(soon = SOON_GAPS_MS.size, nextCheckAt = now + gap(h.checks))
                    else -> { due = true; h.copy(soon = h.soon + 1, nextCheckAt = now + (SOON_GAPS_MS.getOrNull(h.soon + 1) ?: gap(h.checks))) }
                }
            }
            if (due) holds[w]?.let { out += w to it.address }
        }
        return out
    }

    /**
     * How long a reconnect of [watch] waits at least now (its link is down; the first call notes since when): the gap
     * of its reconnect tries ([CHECK_GAPS_MS], counted by [reconnectTried] alone). 0 when it is not measuring, and
     * once it is unlinked [UNLINKED_NORMAL_MS] or longer: the normal reconnect pace then, no floor.
     */
    fun reconnectGapMs(watch: String, now: Long = clock()): Long {
        if (!measuring(watch)) return 0L
        val h = holds.computeIfPresent(watch) { _, h -> if (h.unlinkedSince == 0L) h.copy(unlinkedSince = now) else h } ?: return 0L
        if (now - h.unlinkedSince >= UNLINKED_NORMAL_MS) return 0L
        return gap(h.reconnects)
    }

    /** A reconnect of [watch] was tried while it measures: the next one waits the next gap ([CHECK_GAPS_MS]). */
    fun reconnectTried(watch: String, now: Long = clock()) {
        holds.computeIfPresent(watch) { _, h ->
            if (h.untilLink) h else h.copy(reconnects = h.reconnects + 1, unlinkedSince = if (h.unlinkedSince == 0L) now else h.unlinkedSince)
        }
    }

    /** The safety bound passed for [watch] (a timer calls it): let go when it is still held. */
    fun checkBound(watch: String) {
        val h = holds[watch] ?: return
        if (clock() - h.since >= maxHoldMs) expire(watch)
    }

    /** Every watch held now, for Remote help. */
    fun state(): Map<String, Hold> = holds.toMap()

    /** The wall time of [t], a time of [clock] (a hold's since), for text. */
    fun wallAt(t: Long): Long = wall() - (clock() - t)

    /** Under [lock]: holds [watch]; returns what follows (the line, [onChange]). */
    private fun busy(watch: String, address: String, b8: Int): () -> Unit {
        if (watch in expired) return NOTHING
        val now = clock()
        var started = false
        holds.compute(watch) { _, h ->
            if (h == null) { started = true; Hold(address, now, now, b8, nextCheckAt = now + gap(0)) }
            // A reason 4 hold turns into a measurement one: the bit is the stronger state.
            else h.copy(address = address.ifBlank { h.address }, lastSeenAt = now, b8 = b8, untilLink = false,
                nextCheckAt = if (h.untilLink) now + gap(0) else h.nextCheckAt)
        }
        if (!started) return { soon(watch) }
        return {
            log("$BUSY_START: no LifeLog reads, settings reads or writes until it ends; its 0x28 is read again in ${gap(0) / 60_000} min${tag(watch)}")
            onChange()
            if (runCatching { afterMessage(watch, address) }.getOrDefault(false)) holds.computeIfPresent(watch) { _, h -> h.copy(message = true) }
            // A change may wait already (kept by a write this watch did not take).
            soon(watch)
        }
    }

    private fun expire(watch: String) {
        val after = synchronized(lock) {
            val h = holds[watch] ?: return
            // A newer hold may have taken its place since the caller looked.
            if (clock() - h.since < maxHoldMs) return
            expired.add(watch)
            release(watch, "still set after ${maxHoldMs / 60_000} min, let go as a safety net")
        }
        after()
    }

    /** Under [lock]: ends the hold of [watch]; returns what follows, run outside the lock ([onRelease] reaches the library's setup lock). */
    private fun release(watch: String, why: String): () -> Unit {
        val h = holds.remove(watch) ?: return NOTHING
        val now = clock()
        return {
            val n = runCatching { waitingCount(watch) }.getOrDefault(0)
            log(releaseLine(h, why, n, now) + tag(watch))
            onChange()
            runCatching { onRelease(watch, h.address) }
            onFree.forEach { f -> runCatching { f(watch, h.address, h.waits) } }
        }
    }

    private fun tag(watch: String) = " [$watch]"

    companion object {
        private val NOTHING: () -> Unit = {}

        const val CODE = org.avmedia.gshockapi.io.WatchCondition.CODE
        /** Byte 8 of the frame, code byte first: "28 05 20 00 00 FA 00 00 04 00". */
        const val BYTE = org.avmedia.gshockapi.io.WatchCondition.CHANGE_POSITION
        const val BIT = org.avmedia.gshockapi.io.WatchCondition.NO_CHANGE
        const val MAX_HOLD_MS = 45 * 60_000L

        /** Unlinked this long while measuring: reconnects go at the normal pace again ([reconnectGapMs]). */
        const val UNLINKED_NORMAL_MS = 5 * 60_000L
        const val PREFIX = "Watch busy"
        const val BIT_WORDS = "0x28 b8 bit 04"
        /** Bit 04 is set for a measurement or exercise screen and for an alert screen; our own alerts never hold ([ownAlert]). */
        const val BUSY_START = "Watch busy (0x28 b8 bit 04, a measurement, exercise or alert screen)"

        /** The gaps between the `0x28` checks of a measuring watch (and its reconnect tries): 2, 5, then every 10 min. */
        val CHECK_GAPS_MS = listOf(2 * 60_000L, 5 * 60_000L, 10 * 60_000L)

        /**
         * The gaps between the sooner checks of a hold ([soon]), then [CHECK_GAPS_MS]: four single `0x28` reads at most,
         * as a real measurement may run. The one that showed ERROR had the app's larger reads beside it; of a single `0x28`
         * no harm is recorded.
         */
        val SOON_GAPS_MS = listOf(5_000L, 10_000L, 20_000L, 40_000L)

        /** The gap after [checks] checks. Pure. */
        fun gap(checks: Int): Long = CHECK_GAPS_MS[checks.coerceIn(0, CHECK_GAPS_MS.size - 1)]

        /** What waited for a hold: the LifeLog read, the alarm check, a plugin's values read ([held]). */
        const val LIFELOG = "the LifeLog read"
        const val ALARM_CHECK = "the watch alarm check"
        const val VALUES_READ = "the plugins' values read"
        const val LINK_UP = "the link-up work (wake-up alarms, waiting changes, routines, automatic face)"
        const val WORKOUTS = org.avmedia.gshockapi.io.WatchQuiet.WORKOUTS

        /** The line at the end of [h]. Pure. */
        fun releaseLine(h: Hold, why: String, waitingChanges: Int, now: Long): String {
            val head = if (h.untilLink) "$PREFIX (${h.why}) released ($why)" else "Watch free again ($why) after ${(now - h.since) / 60_000} min"
            val waited = h.waits.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "waited: ", postfix = "; ") ?: "nothing waited; "
            return "$head: $waited$waitingChanges waiting changes sent"
        }

        /** The app's one gate: every settings write of the app asks it ([CatalogStore], [SettingQueue], the plugins, the alarms, the time). */
        val shared = WatchBusyGate(log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) })
    }
}

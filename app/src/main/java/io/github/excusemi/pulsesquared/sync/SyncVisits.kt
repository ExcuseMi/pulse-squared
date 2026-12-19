package io.github.excusemi.pulsesquared.sync

import io.github.excusemi.pulsesquared.session.ConnectionButton
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A sync watch's visit ([io.github.excusemi.pulsesquared.session.WatchRoles.Role.SYNC_WHEN_NEARBY]): it connected
 * beside the always-connected watches, its link's setup wrote its time; the visit reads its battery and its health
 * data, writes its waiting setting changes, then lets it go. What else it does follows why the watch connected
 * ([Kind], as the watch's own app does): its lower-right button runs its actions first, its find phone button rings
 * the phone (no visit steps), a long press of its connect button holds it after the steps while its pages are used.
 * Every visit is logged: its start and why, what it read and wrote, and its end with the reason. Pure apart from [Steps].
 */
object SyncVisits {
    /**
     * After a visit ends, the same watch's presence flickers for a while: an appearance this soon after is ignored
     * (the flicker guard). After it, every appearance is a visit, whatever came before: a button press always works.
     */
    const val FLICKER_MS = 30_000L

    /** The steps of a visit at most; a visit whose steps take longer ends and lets the watch go. */
    const val VISIT_LIMIT_MS = 4 * 60_000L

    /** The end reason of a visit whose link dropped: nothing to let go. */
    const val DROPPED = "the link dropped"

    /** Why the watch connected, from the button its own link read; what the visit does follows it. */
    enum class Kind(val text: String) {
        /** The watch's automatic time adjustment: a plain visit. */
        TIME("its automatic time adjustment"),
        /** A short press of its lower-right button: its actions, then the visit. */
        ACTIONS("a short press of its lower-right button"),
        /** Its find phone button: the phone rings, then it is let go. */
        FIND_PHONE("its find phone button"),
        /** A long press of its connect button: the visit, then held while its pages are used. */
        HELD("a long press of its connect button"),
        /** A button the app does not know: a plain visit. */
        UNKNOWN("an unknown button"),
    }

    /**
     * The visit for [button] (the session's, from the watch's own link). [normalPressed]: its link read the connect
     * button itself (the session's NORMAL is also its default when nothing was read, which is a plain visit).
     */
    fun kindOf(button: ConnectionButton?, normalPressed: Boolean): Kind = when (button) {
        ConnectionButton.AUTOMATIC_SYNC -> Kind.TIME
        ConnectionButton.FROM_ACTION -> Kind.ACTIONS
        ConnectionButton.FIND -> Kind.FIND_PHONE
        ConnectionButton.NORMAL -> if (normalPressed) Kind.HELD else Kind.UNKNOWN
        ConnectionButton.ALWAYS_CONNECTED, null -> Kind.UNKNOWN
    }

    /** What a visit does with its watch; the app's, or a test's. */
    interface Steps {
        /** Its lower-right button's actions, run as the watch's own work; the line of what ran. */
        suspend fun actions(): String = "none"

        /** The phone finder, until its ring ends; the line of what it did. */
        suspend fun findPhone(): String = "none"

        /** Its battery level read and kept for its card; the line of what was kept. */
        suspend fun battery(): String = "not read"

        /** The health read, run as the watch's own work; the line of what it read. */
        suspend fun health(): String

        /** Whether the quiet night holds for the watch: the visit then reads its LifeLog only ([lifeLog]). */
        fun quietNight(): Boolean = false

        /** The LifeLog read alone (the quiet night's visit); the line of what it read. */
        suspend fun lifeLog(): String = health()

        /** The waiting setting changes written; the line of what was written. */
        suspend fun settings(): String

        /**
         * Held after the steps ([Kind.HELD]): its pages shown when the app is in front, then waits until it is let go
         * ([HeldVisits]); the reason ([DROPPED] when its link dropped).
         */
        suspend fun hold(): String = "nothing holds it"

        /** Lets the watch go (its session ends, its connection closes). */
        fun letGo(reason: String)

        /** Whether the watch is still connected. */
        fun connected(): Boolean
    }

    /** Where the start of each watch's last visit is kept, so it outlives the app's process; the app's store, or none. */
    interface Kept {
        fun load(address: String): Long?
        fun save(address: String, ms: Long)

        /** When [address]'s last visit ended (not a short connection's sync); null when none was kept. */
        fun loadVisit(address: String): Long? = null

        fun saveVisit(address: String, ms: Long) {}
    }

    /** Set by the app at its start; null keeps the visits in memory only (tests). */
    @Volatile var kept: Kept? = null

    private val lastStart = ConcurrentHashMap<String, Long>()
    private val running = ConcurrentHashMap.newKeySet<String>()

    /**
     * When [address] last visited (ms): its last visit in this process, or the one kept from before (a visit or a short
     * connection of its own, [recordSync]); null before any.
     */
    fun lastVisit(address: String): Long? {
        val a = address.uppercase()
        val stored = runCatching { kept?.load(a) }.getOrNull()
        return listOfNotNull(lastStart[a], stored).maxOrNull()
    }

    /**
     * A watch without a long connection came by itself and was synced outside a visit (the single-watch link): kept as
     * its last sync for the pages, without changing when it may visit again ([due]).
     */
    fun recordSync(address: String, ms: Long) {
        runCatching { kept?.save(address.uppercase(), ms) }
    }

    /** When each watch's last visit ended (ms, address upper case). */
    private val lastEnd = ConcurrentHashMap<String, Long>()

    /** The end of the visit whose guard window was logged already, per watch: one line per window. */
    private val logged = ConcurrentHashMap<String, Long>()

    /** When [address]'s last visit ended: in this process, else kept from before (an app restart); null before any. */
    private fun endOf(a: String): Long? = lastEnd[a] ?: runCatching { kept?.loadVisit(a) }.getOrNull()

    /**
     * Whether [address] may visit now: no visit running and its last visit ended [FLICKER_MS] ago or more (the flicker
     * guard). After it every appearance is a visit, decided by its button once connected.
     */
    fun due(address: String, now: Long): Boolean {
        val a = address.uppercase()
        if (a in running) return false
        // After an app restart the last visit kept from before counts too.
        val end = endOf(a) ?: return true
        return now - end !in 0 until FLICKER_MS
    }

    /**
     * The log line of an appearance of [address] that is not a visit ([due] false), once per guard window (and once
     * per running visit); null when that window's line was written already.
     */
    fun ignoredLine(address: String, now: Long): String? {
        val a = address.uppercase()
        if (a in running) {
            val start = lastStart[a] ?: 0L
            if (logged.put(a, -start) == -start) return null
            return "appeared again while its visit runs: ignored"
        }
        val end = endOf(a) ?: return null
        if (logged.put(a, end) == end) return null
        return "appeared again ${(now - end).coerceAtLeast(0) / 1000} s after its visit: ignored (flicker guard ${FLICKER_MS / 1000} s)"
    }

    /**
     * The visit of [address] ([name] for the log), for [kind]. Returns the end reason. One visit per watch at a time.
     * [VISIT_LIMIT_MS] bounds its steps; a held watch's hold comes after them and ends by its own triggers.
     */
    suspend fun run(
        address: String,
        name: String,
        steps: Steps,
        log: (String) -> Unit,
        now: () -> Long = System::currentTimeMillis,
        kind: Kind = Kind.TIME,
    ): String {
        val a = address.uppercase()
        if (!running.add(a)) return "a visit runs already"
        val started = now()
        lastStart[a] = started
        recordSync(a, started)
        // The watch by its name, never its Bluetooth address.
        val who = io.github.excusemi.pulsesquared.session.WatchLabel.named(a)
            ?: name.takeIf { it.isNotBlank() && !it.equals(a, ignoreCase = true) } ?: io.github.excusemi.pulsesquared.session.WatchLabel.unnamed(a)
        log("Sync visit: $who started by ${kind.text}; its time as the link's setup decided")
        var reason = "done"
        try {
            val finished = withTimeoutOrNull(VISIT_LIMIT_MS) {
                when (kind) {
                    Kind.ACTIONS -> log("Sync visit: $who actions: ${step { steps.actions() }}")
                    Kind.FIND_PHONE -> {
                        // As the watch's own app: the phone rings, nothing else is done on this connection.
                        log("Sync visit: $who phone finder: ${step { steps.findPhone() }}")
                        return@withTimeoutOrNull true
                    }
                    else -> Unit
                }
                // In the quiet night only the LifeLog is read, as the watch's own app does; the rest waits for a day visit.
                if (runCatching { steps.quietNight() }.getOrDefault(false)) {
                    log("Sync visit: $who battery: not read in the quiet night")
                    log("Sync visit: $who health read (the quiet night, the LifeLog only): ${step { steps.lifeLog() }}")
                } else {
                    log("Sync visit: $who battery: ${step { steps.battery() }}")
                    log("Sync visit: $who health read: ${step { steps.health() }}")
                }
                if (!steps.connected()) { reason = DROPPED; return@withTimeoutOrNull true }
                log("Sync visit: $who settings: ${step { steps.settings() }}")
                true
            }
            if (finished == null) reason = "timed out after ${VISIT_LIMIT_MS / 60_000} min"
            if (kind == Kind.HELD && reason == "done") {
                if (!steps.connected()) {
                    reason = DROPPED
                } else {
                    val min = HeldVisits.IDLE_MS / 60_000
                    log("Sync visit: $who held: it stays connected while its pages are used; let go after $min min without a touch on them, when another watch's pages open, or after $min min with the app in the background")
                    val why = step { steps.hold() }
                    reason = if (why == DROPPED) DROPPED else "held, let go: $why"
                }
            }
        } catch (e: CancellationException) {
            reason = "cancelled"
            throw e
        } finally {
            // The flicker guard runs from here: its presence right after the end is not a new visit.
            val ended = now()
            lastEnd[a] = ended
            runCatching { kept?.saveVisit(a, ended) }
            running.remove(a)
            log("Sync visit: $who ended ($reason)")
            if (reason != DROPPED) runCatching { steps.letGo("sync visit $reason") }
        }
        return reason
    }

    private suspend fun step(block: suspend () -> String): String =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            "failed (${e.message ?: e.javaClass.simpleName})"
        }

    internal fun resetForTest() {
        lastStart.clear()
        lastEnd.clear()
        logged.clear()
        running.clear()
    }
}

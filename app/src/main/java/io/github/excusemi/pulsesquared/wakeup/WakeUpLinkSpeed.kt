package io.github.excusemi.pulsesquared.wakeup

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the watches' short connection interval while the wake-up buzzes or rings them: on an idle link a call or its
 * delete is heard up to 1.2 s late, and the switch to the short interval takes up to 7 s. So it is asked [LEAD_MS]
 * before a moment the service knows ([due]: the alarm after its window, the end of a snooze, a question), held while a
 * buzz runs ([hold]) and let go a little after it ended ([releaseAfter]: the last deletes still go at once).
 * Every call returns at once: the work is done on this object's own thread.
 *
 * Never for ever: every hold has an end ([MAX_MS] at most; one taken for a moment that is due ends [DUE_LIMIT_MS]
 * after it unless the buzz began), given to the library too. A link that went and came back, or a watch that is new,
 * is asked again within [WATCH_MS]. [keep] may refuse (null) or fail: nothing here is waited for by the alarm, which
 * goes on exactly as without it. No frame to the watch changes: it is a request for the link's timing only.
 */
class WakeUpLinkSpeed(
    /**
     * Its own single thread: every call here only posts to it and returns, so the alarm never waits for Bluetooth (the
     * ask is a blocking call into the phone's Bluetooth process; one that hangs holds up this thread alone).
     */
    private val scope: CoroutineScope,
    /** Monotonic ms. */
    private val now: () -> Long,
    /** The watches the wake-up buzzes, connected now. */
    private val watches: () -> List<String>,
    /** Which link of a watch this is ([WakeUpLinks.link]). */
    private val link: (address: String) -> Int,
    /** The wall clock, ms: the wait before a due moment stands still while the phone sleeps, this does not. */
    private val wall: () -> Long = System::currentTimeMillis,
    /** [org.avmedia.gshockapi.WatchApi.keepShortInterval] on one watch for at most [maxMs]; null: no link to ask. */
    private val keep: (address: String, maxMs: Long) -> AutoCloseable?,
) {
    private class Kept(val link: Int, val until: Long, val handle: AutoCloseable)

    // All below on [scope]'s thread only.
    private val kept = HashMap<String, Kept>()

    /** Until when it is held ([now]); 0: not held. */
    @Volatile private var until = 0L
    private var dueJob: Job? = null
    private var watchJob: Job? = null

    val held: Boolean get() = until != 0L

    /**
     * A buzz may begin in [inMs]: the short interval is asked [LEAD_MS] before it. A newer moment replaces an older
     * one. When the wait ends with the moment already passed (the phone slept through a snooze: the service is gone
     * then, and its wake lock) nothing is asked: the ring itself holds it at its start ([hold]).
     */
    fun due(inMs: Long) {
        val at = wall() + inMs
        scope.launch {
            dueJob?.cancel()
            dueJob = launch {
                delay((inMs - LEAD_MS).coerceAtLeast(0))
                val left = at - wall()
                if (left > 0) holdNow(minOf(left, LEAD_MS) + DUE_LIMIT_MS)
            }
        }
    }

    /** A buzz runs, or is about to: held from now for [limitMs] at most, until [releaseAfter]. Said again it counts from then. */
    fun hold(limitMs: Long = MAX_MS) { scope.launch { holdNow(limitMs) } }

    /** The buzz ended: let go in [ms], after its last deletes; not when nothing is held. A [hold] before that keeps it. */
    fun releaseAfter(ms: Long = RELEASE_MS) {
        scope.launch {
            if (until == 0L) return@launch
            until = minOf(until, now() + ms.coerceAtLeast(0))
            sync()
        }
    }

    private fun holdNow(limitMs: Long) {
        until = maxOf(until, now() + limitMs.coerceIn(1, MAX_MS))
        sync()
        if (watchJob == null) watchJob = scope.launch { while (true) { delay(WATCH_MS); if (!tick()) break } }
    }

    private fun tick(): Boolean {
        if (until != 0L && now() < until) { sync(); return true }
        until = 0L
        kept.values.forEach { runCatching { it.handle.close() } }
        kept.clear()
        watchJob = null
        return false
    }

    /** Every watch of now is kept on its link of now, until [until]; one that went is let go. The new one is taken before the old is closed. */
    private fun sync() {
        val live = runCatching { watches() }.getOrDefault(emptyList()).map { it.uppercase() }
        kept.keys.filter { it !in live }.forEach { gone -> kept.remove(gone)?.let { runCatching { it.handle.close() } } }
        val left = until - now()
        if (left <= 0) return
        for (address in live) {
            val old = kept[address]
            val number = runCatching { link(address) }.getOrDefault(0)
            if (old != null && old.link == number && old.until == until) continue
            val new = runCatching { keep(address, left) }.getOrNull()
            old?.let { runCatching { it.handle.close() } }
            if (new != null) kept[address] = Kept(number, until, new) else kept.remove(address)
        }
    }

    companion object {
        /** Asked this long before a moment that is due: the switch from the idle interval takes up to 7 s. */
        const val LEAD_MS = 10_000L
        /** Let go this long after a buzz ended: its last deletes are out, and the phone is still awake for it ([WakeUpRings.END_LOCK_MS]). */
        const val RELEASE_MS = 10_000L
        /** A hold taken for a due moment ends this long after it when no buzz began (the service was stopped, the person was up). */
        const val DUE_LIMIT_MS = 30_000L
        /** The longest hold: the library's own limit. A state that buzzes lasts 10 minutes at most and says [hold] again when it changes. */
        const val MAX_MS = 30 * 60_000L
        /** How often the watches and their links are looked at while it is held. */
        const val WATCH_MS = 1_000L
        const val WHAT = "wake-up"

        @Volatile private var made: WakeUpLinkSpeed? = null

        /** The app's one: it outlives the wake-up service (a snooze, the last deletes after a stop). */
        fun shared(context: android.content.Context): WakeUpLinkSpeed = made ?: synchronized(this) {
            made ?: run {
                val app = context.applicationContext
                WakeUpLinkSpeed(
                    scope = CoroutineScope(SupervisorJob() + java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "wake-up-link-speed").apply { isDaemon = true } }.asCoroutineDispatcher()),
                    now = { System.nanoTime() / 1_000_000 },
                    watches = { io.github.excusemi.pulsesquared.watch.PerWatch.live().filter { io.github.excusemi.pulsesquared.watch.PerWatch.featureOn(app, it, "wake_up_buzz") } },
                    link = WakeUpLinks::link,
                    keep = { address, maxMs -> io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.keepShortInterval(WHAT, maxMs) },
                ).also { made = it }
            }
        }
    }
}

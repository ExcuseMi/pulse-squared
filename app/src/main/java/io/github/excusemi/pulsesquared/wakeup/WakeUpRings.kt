package io.github.excusemi.pulsesquared.wakeup

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The wake-up on the watch as rings: each round is one incoming call alert (the watch vibrates [RING_MS] for it and
 * shows two lines of ours), ended by our delete, which also marks its line read (measured on a GBX-H5600, 12-31). One
 * line in the watch's list per round, where the short buzzes ([WatchWakeUpBuzz.round]) take one line each.
 *
 * Every round is the same from the first on: a full ring, then [PAUSE_MS]. Never weaker than the short buzzes: the
 * first one goes out at the same moment, each ring is longer than the buzzes of any of their rounds, and the pause is
 * shorter than each of theirs. A button on the watch ends the running ring only: the rounds run on the clock. Pure.
 */
object WakeUpRings {
    /** How long a ring is: the watch's own length of a call alert. */
    const val RING_MS = 20_000L

    /** One short buzz is taken to last this long at most: the pause after a ring is that much shorter than the shortest of the short buzzes. */
    const val SHORT_BUZZ_MS = 1_000L

    /** The pause after a ring: the one of the short buzzes at their strongest, less one buzz. */
    val PAUSE_MS: Long = WatchWakeUpBuzz.round(WatchWakeUpBuzz.STRONGEST).pauseMs - SHORT_BUZZ_MS

    /** A ring only this long after the link's setup or the watch's start command: a call 0.8 s after it stayed silent once. */
    const val CALM_MS = 5_000L

    /** Calls are measured on this model only. */
    const val MEASURED = "GBX-H5600"

    /** After the last delete of an alarm the kept messages its lines pushed out go back. */
    const val PUT_BACK_AFTER_MS = 3_000L

    /** While a ring or its pause runs the link is looked at this often: the short buzzes are back that soon after it went or a new one came. */
    const val WATCH_MS = 1_000L

    /** While a call is written its link is looked at this often ([Calls.add]). */
    const val LINK_POLL_MS = 50L

    /**
     * After a stop the phone stays awake this long at most for the deletes, their tries and the put back of the kept
     * messages ([io.github.excusemi.pulsesquared.wakeup.WakeUpEndLock]); it lets go by itself then.
     */
    const val END_LOCK_MS = 12_000L

    /** A delete that did not go out at the end is tried again this often, [RETRY_MS] apart. */
    const val END_RETRIES = 3
    const val RETRY_MS = 1_000L

    /** When round [n] of the short buzzes begins, from the alarm's start. */
    fun shortStartMs(n: Int): Long = (0 until n).sumOf { shortRoundMs(it) }

    /** How long round [n] of the short buzzes takes: its buzzes and its pause. */
    fun shortRoundMs(n: Int): Long = WatchWakeUpBuzz.round(n).let { (it.buzzes - 1) * WatchWakeUpBuzz.GAP_MS + it.pauseMs }

    /** The round of the short buzzes that runs at [atMs] from the alarm's start. */
    fun shortRoundAt(atMs: Long): Int {
        var n = 0
        var t = 0L
        while (true) {
            t += shortRoundMs(n)
            if (t > atMs) return n
            n++
        }
    }

    /**
     * Why a round is short buzzes as before; null: it rings. [on]: the build has the rings; [model]: the watch's
     * ("GBX-H5600"); [callVibration]: the watch's own Call vibration as last read (null: not known); [setupOver]: the
     * link's setup is over now; [calmForMs]: since its end or the watch's last start command (null: none seen).
     */
    fun shortWhy(on: Boolean, model: String, callVibration: Boolean?, setupOver: Boolean, calmForMs: Long?): String? = when {
        !on -> "rings are off in this build"
        !model.equals(MEASURED, ignoreCase = true) -> "calls are not measured on ${model.ifBlank { "this model" }}"
        callVibration == null -> "the watch's Call vibration is not known"
        !callVibration -> "the watch's Call vibration is off"
        !setupOver -> "the link's setup is not over"
        calmForMs == null -> "the end of the link's setup was not seen"
        calmForMs < CALM_MS -> "the link's setup or the watch's start command is less than ${CALM_MS / 1000} s ago"
        else -> null
    }

    /** The App line when the way changes ([why]: [shortWhy]) for [what] ("wake-up"). */
    fun wayLine(what: String, why: String?): String =
        if (why == null) "Buzz pattern $what: rings like a call, every ring ${RING_MS / 1000} s then ${PAUSE_MS / 1000} s of pause, one call each, ended by the app's delete and marked read"
        else "Buzz pattern $what: short buzzes as before, $why"

    /**
     * What one alarm's rings need of the watches. [shortWhy]: why this round is short buzzes on all of them (null: it
     * rings). [add]: one call with an id of its own on each watch; true when it reached them all (at least one).
     * [cut]: deletes every call not deleted yet; one whose delete did not go out is tried again with the next.
     * [shortWhy] is asked before a call, behind its write and every [WATCH_MS] while the ring and its pause run.
     * [end]: the alarm stopped: [cut], tried again a few times, then the kept messages go back.
     */
    class Way(
        val shortWhy: () -> String?,
        val add: suspend () -> Boolean,
        val cut: suspend () -> Unit,
        val end: suspend () -> Unit = cut,
        val log: (String) -> Unit = {},
        /** After [end] and the buzz's own end, when this alarm does not ring any more: the kept messages go back. */
        val after: () -> Unit = {},
    )

    /**
     * The calls of one alarm on the watches ([targets]: those that buzz for the wake-up, now). Every call has an id
     * of its own ([nextId]), so a delete that comes late never ends a later ring, another alarm's, or a phone call.
     * [ring] and [delete] write to one watch (true: written). A call is remembered before its write and until its
     * delete went out; one of a link that ended ([link]: that watch's link, a count) is gone with that link's list
     * and is dropped without a write ([gone] hears it). Nothing here outlives the app's process: a ring that runs
     * then ends by itself on the watch, at most [RING_MS] after its call.
     */
    class Calls(
        private val targets: () -> List<String>,
        private val ring: suspend (address: String, id: Int) -> Boolean,
        private val delete: suspend (address: String, id: Int) -> Boolean,
        private val link: (address: String) -> Int = WakeUpLinks::link,
        private val nextId: () -> Int = org.avmedia.gshockapi.NotificationIds::next,
        private val gone: (address: String, id: Int) -> Unit = { _, _ -> },
        private val line: (address: String) -> Unit = { WakeUpLinks.line(it) },
    ) {
        private class Call(val address: String, val link: Int)
        private val calls = ConcurrentHashMap<Int, Call>()
        private val written = java.util.concurrent.atomic.AtomicInteger(0)

        /** How many calls were written: that many lines in the watches' lists. */
        val lines: Int get() = written.get()

        /** The calls not deleted yet. */
        fun left(): Set<Int> = calls.keys.toSet()

        /** One call on each watch; true when it reached them all (at least one). */
        suspend fun add(): Boolean {
            var tried = 0
            var sent = 0
            targets().forEach { address ->
                val id = nextId()
                tried++
                // Before the write: one whose outcome is not known is deleted too.
                calls[id] = Call(address, link(address))
                // As a message's ring ([io.github.excusemi.pulsesquared.notifications.WatchNotifications]): when the link drops under
                // the write it is stopped, so it is not written into the setup of the next one; no ring then.
                val was = link(address)
                val ok = kotlinx.coroutines.coroutineScope {
                    val sending = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        try { ring(address, id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }
                    }
                    val drops = launch { while (link(address) == was) kotlinx.coroutines.delay(LINK_POLL_MS); sending.cancel() }
                    try {
                        sending.await()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        // The alarm stopped: as any stop.
                        if (!isActive || link(address) == was) throw e
                        false
                    } finally {
                        drops.cancel()
                    }
                }
                // The link it is on now: should a stopped write have gone out after all, its delete goes there.
                calls.computeIfPresent(id) { _, _ -> Call(address, link(address)) }
                if (ok) { sent++; written.incrementAndGet(); line(address) }
            }
            return sent > 0 && sent == tried
        }

        /** Deletes every call not deleted yet, the oldest first; one whose delete does not go out stays for the next cut. */
        suspend fun cut() {
            calls.entries.filter { it.value.link != link(it.value.address) }.forEach { if (calls.remove(it.key) != null) gone(it.value.address, it.key) }
            calls.entries.sortedBy { it.key }.forEach { (id, call) ->
                if (runCatching { delete(call.address, id) }.getOrDefault(false)) calls.remove(id)
            }
        }

        /** The alarm stopped: [cut] at once, and again [END_RETRIES] times [RETRY_MS] apart for what did not go out. What is left then. */
        suspend fun end(): Set<Int> {
            cut()
            var tries = 0
            while (calls.isNotEmpty() && tries++ < END_RETRIES) {
                kotlinx.coroutines.delay(RETRY_MS)
                cut()
            }
            return left()
        }

        /** The App line at the end; null when no call was tried. */
        fun endLine(left: Set<Int>): String? = if (lines == 0 && left.isEmpty()) null else
            "The wake-up buzz ended: $lines ring line${if (lines == 1) "" else "s"} in the watch's list, " +
                if (left.isEmpty()) "all deleted (marked read)" else "${left.size} not deleted (id${if (left.size == 1) "" else "s"} ${left.sorted().joinToString()}; the watch was away or the write failed): " +
                    "a ring that runs ends by itself within ${RING_MS / 1000} s or by the watch's Light button, its line stays unread until the next link"
    }
}

/**
 * Each watch's link as the wake-up needs it: since when it is calm (its setup over, the watch's last start command),
 * which link it is (a count), and the lines the wake-up wrote to the watch's list on this link. Memory only.
 */
object WakeUpLinks {
    private class Link(val number: Int = 0, val calmSince: Long? = null, val lines: List<Long> = emptyList())

    private val links = ConcurrentHashMap<String, Link>()

    /** Monotonic ms. */
    @Volatile var clock: () -> Long = { System.nanoTime() / 1_000_000 }

    /** The link's setup is over, or the watch said its start command: calm counts from now. */
    fun started(address: String) {
        if (address.isBlank()) return
        val now = clock()
        links.compute(address.uppercase()) { _, l -> Link(l?.number ?: 0, now, l?.lines.orEmpty()) }
    }

    /** The link ended: the watch's list is gone with it, and the next link is not calm until its setup is over. */
    fun ended(address: String) {
        if (address.isBlank()) return
        links.compute(address.uppercase()) { _, l -> Link((l?.number ?: 0) + 1) }
    }

    /** For how long the link is calm; null: no setup of this link was seen. */
    fun calmForMs(address: String): Long? = links[address.uppercase()]?.calmSince?.let { clock() - it }

    /** Which link of [address] this is: another number after each end. */
    fun link(address: String): Int = links[address.uppercase()]?.number ?: 0

    /** The wake-up wrote a line to [address]'s list at [at] (epoch ms); the newest [KEPT] are kept. */
    fun line(address: String, at: Long = System.currentTimeMillis()) {
        if (address.isBlank()) return
        links.compute(address.uppercase()) { _, l -> Link(l?.number ?: 0, l?.calmSince, (l?.lines.orEmpty() + at).takeLast(KEPT)) }
    }

    /** The times of the wake-up's lines on this link (epoch ms), the oldest first. */
    fun lines(address: String): List<Long> = links[address.uppercase()]?.lines.orEmpty()

    /** More than the watch's list holds: older ones are below everything. */
    const val KEPT = 20

    fun resetForTest() {
        links.clear()
        clock = { System.nanoTime() / 1_000_000 }
    }
}

/**
 * Which kept messages go back to a watch after lines of others (the wake-up's) were written to its list: the watch's
 * list has [MAX] places, the newest on top, and every add is a new line. Pure.
 */
object PushedOut {
    const val MAX = 10

    /**
     * The keys to send again, the oldest first. [kept]: each kept message on the watch with when it got there;
     * [lines]: when each other line was written. One sent again takes a place on top and so pushes the lowest out:
     * a kept one that falls out by that goes again too, so each ends up in the list once and none twice.
     */
    fun plan(kept: List<Pair<String, Long>>, lines: List<Long>, max: Int = MAX): List<String> {
        // The list now, the newest first; a kept one at the same moment as a line is taken to be below it.
        val now = (kept.map { it.second to it.first } + lines.map { it to null }).withIndex()
            .sortedWith(compareByDescending<IndexedValue<Pair<Long, String?>>> { it.value.first }.thenBy { if (it.value.second == null) 0 else 1 }.thenByDescending { it.index })
            .map { it.value.second }
        val place = now.withIndex().filter { it.value != null }.associate { it.value!! to it.index }
        var again = emptySet<String>()
        while (true) {
            val next = place.filter { it.value + again.size >= max }.keys
            if (next.size == again.size) break
            again = next
        }
        return kept.map { it.first }.filter { it in again }.distinct().sortedBy { k -> -place.getValue(k) }
    }
}

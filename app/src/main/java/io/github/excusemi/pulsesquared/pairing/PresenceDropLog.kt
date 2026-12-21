package io.github.excusemi.pulsesquared.pairing

import android.os.Handler
import android.os.Looper
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The App log's words for companion presence losing a watch. The watch ends the link itself after a transfer and is
 * back a few seconds later, so the drop is logged as a dropped link; "Watch away" only follows when it stays gone for
 * [AWAY_AFTER_MS]. [schedule] runs a block after a delay and returns its cancel. Presence may say "lost" right after
 * "present" while the link comes back: a link that is up ([linkUp], [linked]) ends the wait, the watch is never away
 * while linked.
 *
 * The timer does not run while the phone sleeps, so it can end long after [AWAY_AFTER_MS], or not before the watch is
 * back. The line then says the real times ([now], from the drop): when it was lost and how long after that it is said,
 * or, when the watch is back first, how long it was gone.
 */
internal class PresenceDropLog(
    private val log: (String) -> Unit,
    private val schedule: (Long, () -> Unit) -> () -> Unit,
    private val linked: (String) -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private class Wait(val since: Long, val cancel: () -> Unit)

    private val pending = HashMap<String, Wait>()

    @Synchronized
    fun disappeared(address: String, detail: String) {
        val a = address.uppercase()
        pending.remove(a)?.cancel?.invoke()
        log("Watch link dropped: companion presence lost the watch ($detail)")
        pending[a] = Wait(now(), schedule(AWAY_AFTER_MS) { away(a) })
    }

    @Synchronized
    fun appeared(address: String) = back(address.uppercase())

    /** The link of [address] is up: the watch is back, whatever presence said last. */
    @Synchronized
    fun linkUp(address: String) = back(address.uppercase())

    /** Back before the timer ended; past [AWAY_AFTER_MS] by the clock (the phone slept), it was away all the same. */
    private fun back(address: String) {
        val w = pending.remove(address) ?: return
        w.cancel()
        val gone = now() - w.since
        if (gone >= AWAY_AFTER_MS) log("Watch away: not back ${AWAY_AFTER_MS / 1000} s after companion presence lost it at ${clock(w.since)}, back after ${gone / 1000} s (${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)})")
    }

    @Synchronized
    private fun away(address: String) {
        val w = pending.remove(address) ?: return
        if (linked(address)) return
        val late = now() - w.since
        val at = if (late - AWAY_AFTER_MS > LATE_MS) " at ${clock(w.since)} (said ${late / 1000} s after it: the phone slept)" else ""
        log("Watch away: not back ${AWAY_AFTER_MS / 1000} s after companion presence lost it$at (${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)})")
    }

    private fun clock(at: Long): String = TIME.format(Instant.ofEpochMilli(at).atZone(zone()))

    companion object {
        const val AWAY_AFTER_MS = 60_000L

        /** A timer this much later than asked is said with the real times. */
        private const val LATE_MS = 5_000L

        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

        /** On the main looper: the service may be unbound while the watch is gone, the process outlives it. */
        val main: PresenceDropLog by lazy {
            val handler = Handler(Looper.getMainLooper())
            PresenceDropLog(
                log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) },
                schedule = { delay, block ->
                    val r = Runnable { block() }
                    handler.postDelayed(r, delay)
                    ({ handler.removeCallbacks(r) })
                },
                linked = { runCatching { org.avmedia.gshockapi.ble.Connection.isConnected(it) }.getOrDefault(false) },
            )
        }
    }
}

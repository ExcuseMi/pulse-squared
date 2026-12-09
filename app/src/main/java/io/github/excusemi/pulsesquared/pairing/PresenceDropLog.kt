package io.github.excusemi.pulsesquared.pairing

import android.os.Handler
import android.os.Looper

/**
 * The App log's words for companion presence losing a watch. The watch ends the link itself after a transfer and is
 * back a few seconds later, so the drop is logged as a dropped link; "Watch away" only follows when it stays gone for
 * [AWAY_AFTER_MS]. [schedule] runs a block after a delay and returns its cancel.
 */
internal class PresenceDropLog(
    private val log: (String) -> Unit,
    private val schedule: (Long, () -> Unit) -> () -> Unit,
) {
    private val pending = HashMap<String, () -> Unit>()

    @Synchronized
    fun disappeared(address: String, detail: String) {
        pending.remove(address)?.invoke()
        log("Watch link dropped: companion presence lost the watch ($detail)")
        pending[address] = schedule(AWAY_AFTER_MS) { away(address) }
    }

    @Synchronized
    fun appeared(address: String) {
        pending.remove(address)?.invoke()
    }

    @Synchronized
    private fun away(address: String) {
        if (pending.remove(address) == null) return
        log("Watch away: not back ${AWAY_AFTER_MS / 1000} s after companion presence lost it ($address)")
    }

    companion object {
        const val AWAY_AFTER_MS = 60_000L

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
            )
        }
    }
}

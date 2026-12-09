package io.github.excusemi.pulsesquared.session

/**
 * Whether a link drop counts toward "Connection problems" ([LinkDrops]): only a real link loss while this process
 * holds the link and Bluetooth is on. Not counted, with why: a link this process never had up (a callback of the
 * process before an app update or restart), a drop in the first [SETTLE_MS] of the process (the old process's link
 * closing after an update or restart), Bluetooth off or turning off, and a disconnect the person or the app asked for
 * within [INTENDED_MS]. Pure.
 */
object LinkDropCause {
    const val SETTLE_MS = 2 * 60_000L
    const val INTENDED_MS = 30_000L

    /** Why the watch's own hang-up after a transfer ([org.avmedia.gshockapi.ble.DisconnectReason.afterTransfer]) does not count. */
    const val AFTER_TRANSFER = "the watch ended the link after the transfer, as it does"

    /**
     * Null when the drop counts, else why not, for the log line. [afterTransfer]: the watch hung up (0x13) within a
     * minute of a transfer, as it does after each one.
     */
    fun notCounted(linkUpHere: Boolean, bluetoothOn: Boolean?, processStartMs: Long, intendedAtMs: Long, now: Long, afterTransfer: Boolean = false): String? = when {
        !linkUpHere -> "the link was not up in this app process"
        now - processStartMs < SETTLE_MS -> "the app just started (update or restart)"
        bluetoothOn == false -> "Bluetooth is off"
        intendedAtMs != 0L && now - intendedAtMs in 0 until INTENDED_MS -> "a disconnect the person or the app asked for"
        afterTransfer -> AFTER_TRANSFER
        else -> null
    }
}

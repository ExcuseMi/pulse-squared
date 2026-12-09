package io.github.excusemi.pulsesquared.ui.devices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * The read after each connection that fills the watch's card on the Devices page: the battery, then the health read
 * when it is due (a watch never read yet always is). While it runs the card says "Reading...", and [finished] counts
 * the reads that ended so the page loads the stored values again. Failures end the read like a success.
 */
object CardRead {
    const val BATTERY_TIMEOUT_MS = 20_000L

    private val _reading = MutableStateFlow<Set<String>>(emptySet())

    /** The addresses (upper case) being read now. */
    val reading: StateFlow<Set<String>> = _reading

    private val _finished = MutableStateFlow(0L)

    /** Counts up each time a read ended. */
    val finished: StateFlow<Long> = _finished

    suspend fun run(
        address: String,
        battery: suspend () -> Int?,
        storeBattery: (Int) -> Unit,
        health: suspend () -> Unit,
    ) {
        val a = address.uppercase()
        if (a.isBlank()) return
        _reading.update { it + a }
        try {
            val level = try {
                withTimeoutOrNull(BATTERY_TIMEOUT_MS) { battery() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Timber.w(e, "Card read: the battery read failed"); null
            }
            level?.takeIf { it in 1..100 }?.let { runCatching { storeBattery(it) } }
            try {
                health()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Timber.w(e, "Card read: the health read failed")
            }
        } finally {
            _reading.update { it - a }
            _finished.update { it + 1 }
        }
    }
}

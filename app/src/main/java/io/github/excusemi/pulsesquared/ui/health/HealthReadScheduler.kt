package io.github.excusemi.pulsesquared.ui.health

import java.util.concurrent.atomic.AtomicBoolean

/**
 * How long the app waits for a background read: a little longer than the library lets the read run (its LifeLog job, the
 * workouts first, ends by itself within 20 minutes).
 */
const val HEALTH_READ_LIMIT_MS = 21 * 60_000L

/**
 * Waits for [read] to end, at most [limitMs]; null when it did not. The limit was 3 minutes: a long read (days of
 * LifeLog and workouts after a weekend away from the phone) went on in the library, its result was thrown away and the
 * read counted as failed, every time again.
 */
suspend fun <T : Any> awaitHealthRead(limitMs: Long = HEALTH_READ_LIMIT_MS, read: suspend () -> T?): T? =
    kotlinx.coroutines.withTimeoutOrNull(limitMs) { read() }

/** Where the scheduler keeps its times (persisted, so restarts and quick reconnects do not reset them). */
interface HealthReadStore {
    var lastSuccessMs: Long
    var lastFailureMs: Long
}

/**
 * Decides when the DW-H5600 LifeLog is read in the background: at most every [intervalMs] (the setting, 15 minutes by
 * default, 0 = off), a failed read is retried after 5 minutes, never two reads at once and never while [busy] (another
 * watch exchange or a watch action runs). The app's own screens use the result (opening a page reads nothing), so a
 * watch is read with or without plugins; a watch never read yet is read at its first connection even when the
 * setting is off. Called on each connection and on the periodic tick. Pure logic, the read itself is passed in.
 */
class HealthReadScheduler(
    private val store: HealthReadStore,
    private val clock: () -> Long,
    private val inFlight: AtomicBoolean = AtomicBoolean(false),
    private val intervalMs: () -> Long = { DEFAULT_INTERVAL_MS },
    private val busy: () -> Boolean = { false },
    /** How long after a failed read the next one is tried ([RETRY_MS]). */
    private val retryMs: () -> Long = { RETRY_MS },
) {
    enum class Outcome { SKIPPED_MODEL, OFF, NOT_DUE, BUSY, OK, FAILED }

    fun isDue(): Boolean {
        val now = clock()
        if (store.lastSuccessMs != 0L && now - store.lastSuccessMs < intervalMs()) return false
        if (store.lastFailureMs != 0L && now - store.lastFailureMs < retryMs()) return false
        return true
    }

    /**
     * Call on every connection. [read] returns true when the LifeLog was read and stored. [now]: read without looking at
     * the period, the setting or the back-off (the watch asked for it, or the second read after a long gap
     * ([LifeLogTriggers])); never two at once and never while [busy].
     */
    suspend fun onConnection(isH5600: Boolean, now: Boolean = false, read: suspend () -> Boolean): Outcome {
        if (!isH5600) return Outcome.SKIPPED_MODEL
        if (!now && intervalMs() <= 0L && store.lastSuccessMs != 0L) return Outcome.OFF
        if (!now && !isDue()) return Outcome.NOT_DUE
        if (busy()) return Outcome.BUSY
        if (!inFlight.compareAndSet(false, true)) return Outcome.BUSY
        try {
            // A read that was cancelled (its caller ended) did not fail: no failure is kept and the caller hears it.
            val ok = try {
                read()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                false
            }
            if (ok) {
                store.lastSuccessMs = clock()
                store.lastFailureMs = 0L
            } else {
                store.lastFailureMs = clock()
            }
            return if (ok) Outcome.OK else Outcome.FAILED
        } finally {
            inFlight.set(false)
        }
    }

    companion object {


        const val DEFAULT_INTERVAL_MS = 15 * 60_000L
        const val RETRY_MS = 5 * 60_000L

        /** The choices of the setting, in minutes; 0 = off. */
        val CHOICES_MIN = listOf(5, 15, 30, 60, 0)
    }
}

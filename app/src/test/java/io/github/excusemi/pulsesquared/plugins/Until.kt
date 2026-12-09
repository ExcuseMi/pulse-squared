package io.github.excusemi.pulsesquared.plugins

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/**
 * Waits until [ok] holds, [ms] at most. Only the time limit reads "timed out": an exception thrown by [ok] itself
 * (such as a ConcurrentModificationException from a list another thread writes) fails the test as it is. Lists that
 * the plugin coroutines write and the test reads go in a CopyOnWriteArrayList, which is safe to iterate.
 */
suspend fun until(what: String, ms: Long = 5_000, ok: () -> Boolean) {
    try {
        withTimeout(ms) { while (!ok()) delay(10) }
    } catch (e: TimeoutCancellationException) {
        throw AssertionError("timed out: $what", e)
    }
}

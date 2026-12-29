package io.github.excusemi.pulsesquared.routines

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs checks one at a time, one for all who ask while it waits for its turn: after a health read several ask at once.
 * Whoever asks gets a run that starts after the ask, so an ask during a run is a run of its own. Everyone waits in the
 * one queue and the first to reach its turn does the work for the rest: one that is cancelled, or whose run fails,
 * leaves it to the next.
 */
internal class SharedTurns {
    /** One run for those who asked before it started. [done] is only touched inside [lock]. */
    private class Turn { var done = false }

    private val lock = Mutex()
    /** The run of each key that has not started yet. */
    private val waiting = HashMap<String, Turn>()

    /** Returns once a [work] of [key] that started after this call has ended; [work] says whether it went well. */
    suspend fun run(key: String, work: suspend () -> Boolean) {
        val turn = synchronized(waiting) { waiting.getOrPut(key) { Turn() } }
        lock.withLock {
            if (turn.done) return
            // From here on it runs: who asks now gets the next one.
            synchronized(waiting) { if (waiting[key] === turn) waiting.remove(key) }
            val ok = work()
            // A run cut short may have swallowed its cancellation: it does not count for the others.
            currentCoroutineContext().ensureActive()
            turn.done = ok
        }
    }
}

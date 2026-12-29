package io.github.excusemi.pulsesquared.insights

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs one block at a time. One that keeps its turn longer than [limitMs] is given up ([onGivenUp]): the next goes on
 * without it, and the block given up sees that its turn is no longer its own.
 */
internal class OneAtATime(private val limitMs: () -> Long, private val onGivenUp: () -> Unit) {
    private class Turn {
        val lock = Mutex()
        @Volatile var since = 0L
    }

    @Volatile private var turn = Turn()

    /** Waits for its turn and runs [block]; `mine()` is false once the block was given up: it then does nothing more. */
    suspend fun <T> run(block: (mine: () -> Boolean) -> T): T {
        while (true) {
            val t = turn
            // Not the result of the wait: the turn may come just as the time is over.
            var got = false
            withTimeoutOrNull(limitMs()) { t.lock.lock(); got = true }
            if (!got) { giveUp(t); continue }
            try {
                t.since = System.nanoTime()
                if (t === turn) return block { t === turn }
            } finally {
                t.lock.unlock()
            }
        }
    }

    /** A long queue is no reason: only the block that has the turn now, and only when it has it too long. */
    private fun giveUp(t: Turn) {
        val stuck = synchronized(this) {
            (t === turn && System.nanoTime() - t.since >= limitMs() * 1_000_000).also { if (it) turn = Turn() }
        }
        if (stuck) onGivenUp()
    }
}

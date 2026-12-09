package io.github.excusemi.pulsesquared.testutil

import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.mockk.coEvery
import io.mockk.mockk

/** A relaxed repository whose [GShockRepository.onWatch] runs its block, as one watch at a time does. */
object OneLink {
    fun repository(): GShockRepository = mockk<GShockRepository>(relaxed = true).also { r ->
        coEvery { r.onWatch<Any?>(any(), any()) } coAnswers { secondArg<suspend () -> Any?>().invoke() }
    }
}

/**
 * Two fake watches, each on its own link: a relaxed repository whose [GShockRepository.onWatch] runs its block as that
 * watch's work ([PerWatch.element], so [PerWatch.acting] names it) and records which watch each block ran for. A watch
 * in [down] has no link: its blocks do not run (null), as the library's.
 */
class TwoLinks(val a: String = "AA:00:00:00:00:01", val b: String = "BB:00:00:00:00:02") {
    val ran = java.util.Collections.synchronizedList(mutableListOf<String>())
    val down = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    val repository: GShockRepository = mockk<GShockRepository>(relaxed = true).also { r ->
        coEvery { r.onWatch<Any?>(any(), any()) } coAnswers {
            val address = firstArg<String>().uppercase()
            if (address in down) null
            else {
                ran += address
                kotlinx.coroutines.withContext(PerWatch.element(address)) { secondArg<suspend () -> Any?>().invoke() }
            }
        }
        io.mockk.every { r.isConnectedTo(any()) } answers { firstArg<String>().uppercase() !in down }
    }
}

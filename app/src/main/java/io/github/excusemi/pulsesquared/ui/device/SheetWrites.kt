package io.github.excusemi.pulsesquared.ui.device

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A view model of a sheet whose writes to the watch must end before it is cleared. */
interface SheetWrites {
    /** Returns once no write of this view model is on its way (or waiting in its debounce). */
    suspend fun settled()
}

/**
 * The view models of a sheet that closes while a write runs: the store is cleared only once their writes ended (at most
 * [MAX_MS]), so swiping the sheet down right after a tap no longer cancels the write on its way to the watch.
 */
class SheetHolds(private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) {
    private val holds = java.util.Collections.synchronizedSet(LinkedHashSet<SheetWrites>())

    fun hold(vm: SheetWrites) { holds += vm }

    /** The sheet closed: [clear] runs after the writes of every held view model ended. */
    fun closed(clear: () -> Unit) {
        val waiting = synchronized(holds) { holds.toList() }
        if (waiting.isEmpty()) { clear(); return }
        scope.launch {
            withTimeoutOrNull(MAX_MS) { waiting.forEach { it.settled() } }
            clear()
        }
    }

    companion object {
        /** A write that hangs longer is let go: the store is cleared anyway. */
        const val MAX_MS = 30_000L
    }
}

package io.github.excusemi.pulsesquared.ui.today

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Writes the changes of Today's layout, one after the other in the order they were made, also when the page is gone
 * before a write is done. [load] gives a change that is still on its way.
 */
class TodayLayoutWriter {
    private class Change(val layout: StoredLayout?)

    // One at a time, first in first out: a write never waits inside.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val onTheirWay = ConcurrentHashMap<String, Change>()

    /** [layout] for [watch]; null: back to the standard one. */
    fun write(store: TodayLayoutStore, watch: String, layout: StoredLayout?) {
        val change = Change(layout)
        onTheirWay[watch] = change
        scope.launch {
            runCatching { if (layout == null) store.reset(watch) else store.save(watch, layout) }
                .onSuccess { Timber.i("Today layout for %s: %s", watch, layout?.encode() ?: "standard") }
                .onFailure { Timber.w(it, "Today layout not saved for %s", watch) }
            onTheirWay.remove(watch, change)
        }
    }

    fun load(store: TodayLayoutStore, watch: String): StoredLayout? = onTheirWay[watch].let { if (it != null) it.layout else store.load(watch) }

    companion object {
        /** The app's one. */
        val app = TodayLayoutWriter()
    }
}

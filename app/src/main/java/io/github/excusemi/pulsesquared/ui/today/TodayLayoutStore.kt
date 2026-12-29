package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.watch.WatchStore

/**
 * Today's layout per watch, in the app's settings (so Export data and a re-paired watch carry it). No layout stored:
 * the standard one. Android-free.
 */
class TodayLayoutStore(private val store: WatchStore) {
    fun load(watch: String): StoredLayout? = StoredLayout.decode(store.get(watch, NAME)?.value)

    fun save(watch: String, layout: StoredLayout) = store.put(watch, NAME, layout.encode())

    /** Back to the standard layout. */
    fun reset(watch: String) = store.delete(watch, NAME)

    companion object {
        const val NAME = "today_layout"
    }
}

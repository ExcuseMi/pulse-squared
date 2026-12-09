package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.WatchId

/**
 * What the plugin knows of each watch's dashboard, in the plugin's own storage (it outlives the watch, so a removed
 * watch's dashboard can still be checked): whether the plugin keeps it, the fingerprint of the config it saved last
 * ([Dashboard.hash]) and the language it was made in.
 */
class DashboardStore(private val storage: () -> PluginStorage?) {
    enum class State { MANAGED, TAKEN_OVER }

    data class Entry(val state: State, val hash: String?, val lang: String)

    fun get(w: WatchId): Entry? {
        val s = storage() ?: return null
        val state = when (s.get(KEY_STATE + w.key)) {
            MANAGED -> State.MANAGED
            TAKEN -> State.TAKEN_OVER
            else -> return null
        }
        return Entry(state, s.get(KEY_HASH + w.key), s.get(KEY_LANG + w.key) ?: "en")
    }

    fun put(w: WatchId, e: Entry) {
        storage()?.putAll(
            mapOf(KEY_STATE + w.key to if (e.state == State.MANAGED) MANAGED else TAKEN, KEY_HASH + w.key to e.hash, KEY_LANG + w.key to e.lang),
        )
    }

    fun delete(w: WatchId) {
        storage()?.putAll(mapOf(KEY_STATE + w.key to null, KEY_HASH + w.key to null, KEY_LANG + w.key to null))
    }

    companion object {
        const val KEY_STATE = "dashboard.state."
        const val KEY_HASH = "dashboard.hash."
        const val KEY_LANG = "dashboard.lang."
        private const val MANAGED = "managed"
        private const val TAKEN = "taken"
    }
}

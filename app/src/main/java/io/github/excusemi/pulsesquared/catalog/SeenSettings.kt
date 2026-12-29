package io.github.excusemi.pulsesquared.catalog

import java.util.concurrent.ConcurrentHashMap

/**
 * The watch settings the app's screens last read or wrote, per watch, with when: a page opened while the watch is away
 * shows them ([CatalogStore.cached]), also with no plugin on that keeps them. In memory only, gone with the process.
 */
class SeenSettings(private val clock: () -> Long = System::currentTimeMillis) {
    private val byWatch = ConcurrentHashMap<String, Map<String, Pair<Any, Long>>>()

    /** [watch] has [values] now (setting id to value; null: not read, what was seen stays). */
    fun seen(watch: String, values: Map<String, Any?>) {
        val now = clock()
        val new = values.mapNotNull { (id, v) -> v?.let { id to (it to now) } }.toMap()
        if (watch.isNotBlank() && new.isNotEmpty()) byWatch.merge(watch, new) { old, n -> old + n }
    }

    /** Of [ids] on [watch] the newer of what was seen here and [kept] (value and when it was read), and the newest moment. */
    fun over(watch: String, ids: Collection<String>, kept: Map<String, Pair<Any, Long>>): Pair<Map<String, Any>, Long?> {
        val here = byWatch[watch].orEmpty()
        val all = ids.mapNotNull { id -> listOfNotNull(here[id], kept[id]).maxByOrNull { it.second }?.let { id to it } }.toMap()
        return all.mapValues { it.value.first } to all.values.map { it.second }.filter { it > 0 }.maxOrNull()
    }

    companion object { val shared = SeenSettings() }
}

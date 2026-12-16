package io.github.excusemi.pulsesquared.smartalarm

import io.github.excusemi.pulsesquared.watch.WatchStore

/**
 * The regular alarms the person set in the app, per watch (Export data carries it): alarm index to the time (minutes)
 * set. The wake-up alarms never take such an alarm for a backup left behind ([io.github.excusemi.pulsesquared.wakeup.WatchAlarmMapper.strays]).
 * Android-free.
 */
class OwnAlarms(private val store: WatchStore) {
    fun load(watch: String): Map<Int, Int> = runCatching { decode(store.get(watch, KEY)?.value) }.getOrDefault(emptyMap())

    /** The person set alarm index to minutes ([set]) in the app. */
    fun record(watch: String, set: Map<Int, Int>) {
        if (watch.isBlank() || set.isEmpty()) return
        store.put(watch, KEY, encode(load(watch) + set))
    }

    companion object {
        const val KEY = "wake_watch.own"

        fun encode(m: Map<Int, Int>): String = m.toSortedMap().entries.joinToString(",") { "${it.key}:${it.value}" }

        fun decode(t: String?): Map<Int, Int> = t.orEmpty().split(',').mapNotNull { p ->
            val (i, m) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            (i.toIntOrNull() ?: return@mapNotNull null) to (m.toIntOrNull() ?: return@mapNotNull null)
        }.toMap()
    }
}

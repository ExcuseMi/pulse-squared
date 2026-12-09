package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore

/**
 * When each app last posted a phone notification, so the app list shows the recently notifying apps first. App-wide,
 * the latest [MAX] apps, stored at most once per app per [writeEveryMs] (some apps post every few seconds).
 */
class NotificationRecency(
    private val store: KeyValueStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val writeEveryMs: Long = 10 * 60_000L,
) {
    private var times: MutableMap<String, Long>? = null

    @Synchronized
    fun posted(packageName: String) {
        val m = load()
        val now = clock()
        val last = m.put(packageName, now)
        if (last == null || now - last >= writeEveryMs) {
            val kept = m.entries.sortedByDescending { it.value }.take(MAX)
            m.keys.retainAll(kept.map { it.key }.toSet())
            store.put(KEY, kept.joinToString("\n") { "${it.key}=${it.value}" })
        }
    }

    /** Each app's last notification time (ms). */
    @Synchronized
    fun all(): Map<String, Long> = HashMap(load())

    private fun load(): MutableMap<String, Long> = times ?: HashMap<String, Long>().also { m ->
        store.get(KEY).orEmpty().lineSequence().forEach { line ->
            val at = line.substringAfterLast('=', "").toLongOrNull() ?: return@forEach
            m[line.substringBeforeLast('=')] = at
        }
        times = m
    }

    private companion object {
        const val KEY = "phone_notifications.recent"
        const val MAX = 100
    }
}

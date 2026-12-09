package io.github.excusemi.pulsesquared.catalog

import kotlinx.coroutines.delay

/**
 * The watch settings being written right now (by a plugin, or the app itself for a wake-up), by key, so the app's own
 * short change never lands in the middle of a plugin's change of the same setting.
 */
object SettingWrites {
    private val writing = HashMap<String, Int>()

    fun busy(key: String): Boolean = synchronized(writing) { (writing[key] ?: 0) > 0 }

    suspend fun <T> during(keys: Set<String>, work: suspend () -> T): T {
        synchronized(writing) { keys.forEach { writing[it] = (writing[it] ?: 0) + 1 } }
        try {
            return work()
        } finally {
            synchronized(writing) { keys.forEach { k -> writing[k] = (writing[k] ?: 1) - 1; if (writing[k]!! <= 0) writing.remove(k) } }
        }
    }

    /** Waits until no write of [key] runs, at most [maxMs]. */
    suspend fun awaitIdle(key: String, maxMs: Long = 60_000) {
        var waited = 0L
        while (busy(key) && waited < maxMs) { delay(500); waited += 500 }
    }
}

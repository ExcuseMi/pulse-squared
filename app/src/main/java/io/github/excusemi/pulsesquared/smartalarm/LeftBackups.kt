package io.github.excusemi.pulsesquared.smartalarm

import io.github.excusemi.pulsesquared.wakeup.SlotValue
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.RemovedWatchData
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.github.excusemi.pulsesquared.watch.WatchStore

/**
 * Backups the wake-up alarms wrote under the ids of watches that are not paired now. A reinstall or a new pairing can
 * give the same watch a new id; the alarm the backup filled under the old id then rings every day at its old time,
 * and nothing under the new id knows it. Android-free.
 */
class LeftBackups(private val kv: KeyValueStore) {
    /** Watch id [watch] (not paired now) filled alarm [slot] (index) with [value]. */
    data class Left(val watch: String, val slot: Int, val value: SlotValue)

    private val store = WatchStore(kv)

    /** The backups of the watches other than [current] that are not paired now ([paired]: their addresses). */
    fun of(current: String, paired: Collection<String>): List<Left> {
        val prefix = SmartAlarmStore.SYNC_SLOT + "@"
        val ids = runCatching { kv.keys() }.getOrDefault(emptySet()).filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
        val removed = RemovedWatchData(kv)
        return ids.filter { it != current && WatchKeys.addressOf(it) != null && !removed.isPaired(it, paired) }.flatMap { id ->
            val slot = store.get(id, SmartAlarmStore.SYNC_SLOT)?.value?.toIntOrNull() ?: return@flatMap emptyList()
            val b = SmartAlarmStore(store).load(id).backup
            // A write that failed may have arrived all the same.
            listOfNotNull(b.known, b.attempted).filter { it.on }.distinct().map { Left(id, slot, it) }
        }
    }

    /** The backups of [watches] are settled (turned off, or the person's now): forgotten. */
    fun forget(watches: Collection<String>) {
        for (id in watches.toSet()) store.putAll(id, mapOf(SmartAlarmStore.SYNC_SLOT to null, SmartAlarmStore.SYNC_BACKUP to null))
    }
}

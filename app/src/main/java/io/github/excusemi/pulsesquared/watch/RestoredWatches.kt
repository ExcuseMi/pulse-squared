package io.github.excusemi.pulsesquared.watch

/**
 * The watches a restore brought to this phone before they were linked here: their address is in the watch list, but
 * this phone has no link to it (a watch linked on another phone, or before a new install, has another address now).
 * The first pairing of that model joins such a watch ([io.github.excusemi.pulsesquared.ui.devices.DevicesModel.restoredMatch]).
 * Until then its entry in the list stays, though Android has no association of it; the mark goes when it is paired or removed.
 * A mark of this phone only: never exported ([io.github.excusemi.pulsesquared.backup.ExportRules]). Android-free.
 */
object RestoredWatches {
    const val PREFIX = "watch.restored."

    fun mark(kv: KeyValueStore, addresses: Collection<String>, now: Long) {
        val marks = addresses.filter { it.isNotBlank() }.associate { PREFIX + norm(it) to now.toString() }
        if (marks.isNotEmpty()) runCatching { kv.putAll(marks) }
    }

    fun isRestored(kv: KeyValueStore, address: String): Boolean =
        address.isNotBlank() && runCatching { kv.get(PREFIX + norm(address)) }.getOrNull() != null

    fun clear(kv: KeyValueStore, address: String) {
        if (address.isNotBlank()) runCatching { kv.delete(PREFIX + norm(address)) }
    }

    private fun norm(address: String) = address.filter { it.isLetterOrDigit() }.uppercase()
}

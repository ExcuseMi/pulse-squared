package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.PluginStorage

/**
 * What was written for one watch: per record key the version, fingerprint and clientRecordId prefix. A record seen
 * again unchanged is not written; a changed one is written with the next version under the same clientRecordId, so
 * Health Connect replaces it instead of adding one. An entry from before the rename ("<version>:<fingerprint>", no
 * prefix) is a record under [HcRecords.OLD_ID_PREFIX]: it keeps that id.
 */
class WriteLedger(private val storage: PluginStorage) {
    private data class Entry(val version: Long, val fingerprint: String, val prefix: String)

    /** The records of [planned] that are new or changed, each with the version and id prefix to write. */
    fun pending(planned: List<Planned>): List<Pending> = planned.distinctBy { it.key }.mapNotNull { p ->
        val old = entry(p.key)
        val fp = p.fingerprint()
        when {
            old == null -> Pending(p, 0)
            old.fingerprint == fp -> null
            else -> Pending(p, old.version + 1, old.prefix)
        }
    }

    /** Call after Health Connect took [written]. */
    fun commit(written: List<Pending>) {
        written.forEach { storage.put(storageKey(it.record.key), "${it.version}:${it.record.fingerprint()}:${it.idPrefix}") }
    }

    /** True when [key] was written before. */
    fun has(key: String): Boolean = entry(key) != null

    /** The clientRecordId prefix [key] was written under; [HcRecords.ID_PREFIX] for a key not written. */
    fun idPrefix(key: String): String = entry(key)?.prefix ?: HcRecords.ID_PREFIX

    /** Forgets [keys] (their records were deleted from Health Connect). */
    fun forget(keys: Collection<String>) {
        if (keys.isNotEmpty()) storage.putAll(keys.associate { storageKey(it) to null })
    }

    private fun entry(key: String): Entry? {
        val parts = (storage.get(storageKey(key)) ?: return null).split(':')
        val version = parts[0].toLongOrNull() ?: return null
        return Entry(version, parts.getOrElse(1) { "" }, parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: HcRecords.OLD_ID_PREFIX)
    }

    companion object {
        const val PREFIX = "written."

        /**
         * The storage key of record [key] ("sleep/2026-11-28", "steps/2026-11-28T09:00"). Plugin storage takes only
         * A-Z, a-z, 0-9, '.', '_' and '-', so every other character and '_' itself become '_' and the two hex digits
         * of each of its UTF-8 bytes ("written.sleep_2F2026-11-28"): one storage key per record key. The record key
         * itself (part of the clientRecordId) stays as it is. A key with '/' or ':' was always refused by the storage,
         * so no entry under the plain key exists.
         */
        fun storageKey(key: String): String = buildString {
            append(PREFIX)
            for (b in key.toByteArray(Charsets.UTF_8)) {
                val c = (b.toInt() and 0xFF).toChar()
                if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '-') append(c) else append('_').append("%02X".format(c.code))
            }
        }
    }
}

package io.github.excusemi.pulsesquared.backup

import android.content.Context
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.io.File

/**
 * Android's backup and device transfer restore the settings store as one file (data_extraction_rules.xml can leave out
 * whole files only). The first start of a restored app drops what must not move to another phone: the secrets (the
 * Home Assistant token, the MQTT password, private calendar links: [ExportRules]) and this phone's own ids and places
 * (the log upload's and remote help's device id, cursors, the outbox): the new phone gets a new device id.
 *
 * A restored app is told by a marker in no_backup (never backed up): settings there, no marker, and not an update of an
 * install that had this phone's data already.
 */
object RestoreCleanup {
    const val MARKER = "install.marker"

    /** This phone's own keys: they mean nothing (or the wrong thing) on another phone. */
    val PHONE_KEYS = setOf(
        "log_upload_device", "log_upload_cursor", "log_upload_seq", "log_upload_status", "log_upload_triggered", "log_upload_after_read",
        "watch_data_cursor", "watch_data_status", "remote_help_outbox", "remote_help_last", "remote_help_seen",
        "update_status", "update_ready_name", "update_build",
    )

    enum class Action { NONE, MARK, CLEAN }

    /** Pure: what the start does. */
    fun decide(marked: Boolean, hasData: Boolean, updated: Boolean): Action = when {
        marked -> Action.NONE
        !hasData || updated -> Action.MARK
        else -> Action.CLEAN
    }

    /** The keys [CLEAN] drops from [kv]. Pure apart from the store. */
    fun toDrop(kv: KeyValueStore): List<String> = kv.keys().filter { k ->
        k in PHONE_KEYS || kv.get(k)?.let { v -> ExportRules.verdict(k, v) == ExportRules.Verdict.SECRET } == true
    }.sorted()

    /** Whether the app was installed before this start's version (an update). */
    fun updated(c: Context): Boolean = runCatching {
        val i = c.packageManager.getPackageInfo(c.packageName, 0)
        i.lastUpdateTime > i.firstInstallTime
    }.getOrDefault(true)

    /** At the very start, before anything reads the store; the App log line (null when nothing was done). */
    fun runAtStart(context: Context, updated: Boolean): String? = runCatching {
        val marker = File(context.noBackupFilesDir, MARKER)
        val kv = AppStores.LocalKeyValueStore(context.applicationContext)
        val action = decide(marker.exists(), kv.keys().isNotEmpty(), updated)
        val line = if (action == Action.CLEAN) {
            val drop = toDrop(kv)
            kv.putAll(drop.associateWith { null })
            // The watches came with it, linked on the other phone only: the first pairing of the model joins them.
            io.github.excusemi.pulsesquared.watch.RestoredWatches.mark(kv,
                kv.get("DeviceAddresses").orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }, System.currentTimeMillis())
            "Restored from a backup or another phone: ${drop.size} secrets and this phone's ids left out " +
                "(${drop.filter { it !in PHONE_KEYS }.map(ExportRules::describe).distinct().joinToString().ifEmpty { "no secrets" }}); enter the secrets again"
        } else null
        if (action != Action.NONE) marker.writeText("1")
        line
    }.getOrNull()
}

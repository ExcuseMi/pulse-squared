package io.github.excusemi.pulsesquared.backup

import android.content.Context
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.io.File

/**
 * Android's backup and device transfer restore the settings store as one file (data_extraction_rules.xml can leave out
 * whole files only). The first start of a restored app drops what must not come with it. Always: this phone's own ids
 * and places (the log upload's and remote help's device id, cursors, the outbox) and their secrets, so the new phone
 * gets its own. From Google's cloud backup also every secret (tokens, passwords, private calendar links:
 * [ExportRules]). A direct copy from phone to phone keeps those: nothing went through a server.
 *
 * A restored app is told by a marker in no_backup (never backed up): settings there, no marker, and not an update of an
 * install that had this phone's data already. A direct copy is told by [TRANSFER_MARKER]: the device-transfer rules
 * carry that file, the cloud rules and the rules of Android 11 and lower leave it out. Anything unsure counts as cloud.
 */
object RestoreCleanup {
    const val MARKER = "install.marker"

    /** In the app's files folder: only Android's device transfer (API 31 and up) brings it to another phone, never the cloud backup. */
    const val TRANSFER_MARKER = "transfer.marker"

    /** A file every set of rules leaves out and every start writes: there at a first start, a tool copied without the rules. */
    const val NEVER_MOVES = "startup_line"

    /** Remote help's wake topic and key (testing build): this install's own. */
    const val REMOTE_HELP_SECRETS = "remote_help_secrets"

    /** The files with the person's own tokens and passwords: a direct copy brings them, the cloud backup never. */
    val SECRET_FILES: Set<String> = AppDataTransfer.SECRET_PREFS + io.github.excusemi.pulsesquared.watch.SecretSplitStore.FILE

    /** This phone's own keys: they mean nothing (or the wrong thing) on another phone. What this phone shares is turned on here, after its dialog. */
    val PHONE_KEYS = setOf(
        "log_upload_device", "log_upload_cursor", "log_upload_seq", "log_upload_status", "log_upload_triggered", "log_upload_after_read",
        "watch_data_cursor", "watch_data_status", "remote_help_outbox", "remote_help_last", "remote_help_seen",
        "update_status", "update_ready_name", "update_build",
        "share_log_on", "share_data_on", "remote_help_enabled", "log_upload_on", "watch_data_on",
    )

    /** The log upload's token: this phone's, as its device id. */
    private const val LOG_UPLOAD_TOKEN = "log_upload_token"

    /**
     * The MQTT client id the app made for this install (one the person typed stays): a broker drops the first of two
     * phones that connect with the same one, and with the password copied both would. A new one is made when it is gone.
     */
    private const val MQTT_CLIENT_ID = "plugin.home_assistant_mqtt.client_id"
    private val MADE_CLIENT_ID = Regex("pulsesquared-[0-9a-f]{8}")

    /** [CLEAN]: from the cloud, or not known. [TRANSFER]: straight from another phone, the secrets stay. */
    enum class Action { NONE, MARK, CLEAN, TRANSFER }

    /** Pure: what the start does. [transferred]: [TRANSFER_MARKER] is there; [unruled]: so is [NEVER_MOVES]. */
    fun decide(marked: Boolean, hasData: Boolean, updated: Boolean, transferred: Boolean = false, unruled: Boolean = false): Action = when {
        marked -> Action.NONE
        // The transfer marker is written after this phone's own: without that one it came from another phone, updated since or not.
        transferred -> if (unruled) Action.CLEAN else Action.TRANSFER
        !hasData || updated -> Action.MARK
        else -> Action.CLEAN
    }

    /** The keys a restored app drops from [kv]; with [keepSecrets] only this phone's own. Pure apart from the store. */
    fun toDrop(kv: KeyValueStore, keepSecrets: Boolean = false): List<String> = kv.keys().filter { k ->
        k in PHONE_KEYS || k == LOG_UPLOAD_TOKEN || kv.get(k)?.let { v ->
            (k == MQTT_CLIENT_ID && MADE_CLIENT_ID.matches(v)) || (!keepSecrets && ExportRules.verdict(k, v) == ExportRules.Verdict.SECRET)
        } == true
    }.sorted()

    /** Whether the app was installed before this start's version (an update). */
    fun updated(c: Context): Boolean = runCatching {
        val i = c.packageManager.getPackageInfo(c.packageName, 0)
        i.lastUpdateTime > i.firstInstallTime
    }.getOrDefault(true)

    /** At the very start, before anything reads the store; the App log line (null when nothing was done). */
    fun runAtStart(context: Context, updated: Boolean): String? = runCatching {
        val marker = File(context.noBackupFilesDir, MARKER)
        val transfer = File(context.filesDir, TRANSFER_MARKER)
        val kv = AppStores.LocalKeyValueStore(context.applicationContext)
        val action = decide(marker.exists(), kv.keys().isNotEmpty(), updated, transfer.exists(),
            unruled = context.getSharedPreferences(NEVER_MOVES, Context.MODE_PRIVATE).all.isNotEmpty())
        val line = if (action == Action.CLEAN || action == Action.TRANSFER) {
            val direct = action == Action.TRANSFER
            val drop = toDrop(kv, keepSecrets = direct)
            kv.putAll(drop.associateWith { null })
            for (name in if (direct) setOf(REMOTE_HELP_SECRETS) else SECRET_FILES + REMOTE_HELP_SECRETS) clear(context, name)
            // The days between the backup and now were not recorded.
            kv.putAll(io.github.excusemi.pulsesquared.battery.DayUseStore.restored(kv.keys().mapNotNull { k -> kv.get(k)?.let { k to it } }.toMap(), System.currentTimeMillis()))
            // Its home screen widgets have other ids here: the launcher says which.
            io.github.excusemi.pulsesquared.widget.HomeWidgetValues.aside(kv)
            // The watches came with it, linked on the other phone only: the first pairing of the model joins them.
            io.github.excusemi.pulsesquared.watch.RestoredWatches.mark(kv,
                kv.get("DeviceAddresses").orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }, System.currentTimeMillis())
            if (direct) "Copied straight from another phone: passwords and tokens came along, that phone's ids left out"
            else "Restored from a backup or another phone: ${drop.size} secrets and this phone's ids left out " +
                "(${drop.filter { it !in PHONE_KEYS }.map(ExportRules::describe).distinct().joinToString().ifEmpty { "no secrets" }}); enter the secrets again"
        } else null
        if (action != Action.NONE) marker.writeText("1")
        // Last: only an install with its own marker may tell the next phone that the copy is a direct one.
        if (!transfer.exists()) transfer.writeText("1")
        line
    }.getOrNull()

    private fun clear(context: Context, name: String) {
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        if (prefs.all.isNotEmpty()) prefs.edit().clear().commit()
    }
}

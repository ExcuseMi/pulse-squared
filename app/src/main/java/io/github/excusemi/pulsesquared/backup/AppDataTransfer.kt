package io.github.excusemi.pulsesquared.backup

import io.github.excusemi.pulsesquared.history.HistoryDao
import io.github.excusemi.pulsesquared.history.HistorySnapshot
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/** How Import data treats one watch's history: laid over what is there, or in its place. */
enum class ImportMode { MERGE, REPLACE }

/**
 * Export data and Import data on the app's stores: the key-value store (settings, watch ids and names, plugin
 * settings, JS plugins) and each watch's history. Secrets are never written ([ExportRules]); an import writes no
 * secret either and keeps the ones this phone has. Blocking: call off the main thread. Android-free.
 */
object AppDataTransfer {
    /** The store key that names a watch's history file ([io.github.excusemi.pulsesquared.history.HistoryDb.fileFor]). */
    private const val HISTORY_KEY = "history.db@"

    /** The watches with a history of their own on this phone. */
    fun watches(keys: Set<String>): List<String> = keys.filter { it.startsWith(HISTORY_KEY) }.map { it.removePrefix(HISTORY_KEY) }
        .filter { it.isNotBlank() && it != io.github.excusemi.pulsesquared.providers.core.SourceStore.ALL }.sorted()

    fun collect(kv: KeyValueStore, historyOf: (String) -> HistoryDao, app: String, now: Long): AppDataContent {
        val all = kv.keys().mapNotNull { k -> kv.get(k)?.let { k to it } }.toMap()
        val (settings, secrets) = ExportRules.split(all)
        val history = watches(all.keys).associateWith { historyOf(it).snapshot() }
        val manifest = ArchiveManifest(
            format = AppDataArchive.FORMAT, app = app, createdAt = now,
            watches = history.map { (w, h) -> summary(w, nameOf(all, w), h) },
            settings = settings.size, jsPlugins = jsPlugins(settings), leftOut = secrets.map(ExportRules::describe).distinct(),
        )
        return AppDataContent(manifest, settings, history)
    }

    /** Writes [content] into the stores: settings over the ones here (secrets kept), each watch's history per [modes] (merge when not named). */
    fun apply(content: AppDataContent, modes: Map<String, ImportMode>, kv: KeyValueStore, historyOf: (String) -> HistoryDao) {
        // A file written by hand or by another tool could carry a secret or a JS plugin's approval: neither is taken.
        // Which file holds a watch's history is this phone's own choice: the other phone's file name is not taken.
        val settings = content.settings.filter { (k, v) -> ExportRules.verdict(k, v) == ExportRules.Verdict.EXPORT && !k.startsWith(HISTORY_KEY) }
        kv.putAll(settings)
        content.history.forEach { (watch, rows) -> historyOf(watch).restore(rows, modes[watch] == ImportMode.REPLACE) }
    }

    /**
     * The SharedPreferences files Export data carries besides the key-value store: settings and records, nothing
     * secret; per file the keys left out (this phone's moment: the alarm's running state, what to put back after it).
     */
    val EXPORT_PREFS: Map<String, Set<String>> = mapOf(
        "wake_up" to setOf("state", "awake", "hr_restore", "heavy_for", "awake_check_for"),
        "heart_zones" to emptySet(),
        "insights" to setOf(io.github.excusemi.pulsesquared.insights.InsightLog.READINESS_KEY, io.github.excusemi.pulsesquared.insights.InsightLog.WEEK_KEY),
        "watch_button_hold" to emptySet(),
        "app_language" to emptySet(),
        // The waypoints saved with the watch button: the person's own positions, on this phone and in its export only.
        io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.PREFS to emptySet(),
        io.github.excusemi.pulsesquared.history.WorkoutUploadMarks.PREFS to emptySet(),
    )

    /** What of the preference files [all] (by name) goes into an export, typed. Pure. */
    fun exportPrefs(all: Map<String, Map<String, Any?>>): Map<String, Map<String, PrefValue>> =
        EXPORT_PREFS.mapNotNull { (name, skip) ->
            val values = all[name].orEmpty().filterKeys { it !in skip }.mapNotNull { (k, v) -> PrefValue.of(v)?.let { k to it } }.toMap()
            values.takeIf { it.isNotEmpty() }?.let { name to it }
        }.toMap()

    /** What an import takes of a file's preference files: the same files and keys only (never a secret from a hand-made file). Pure. */
    fun importPrefs(prefs: Map<String, Map<String, PrefValue>>): Map<String, Map<String, PrefValue>> =
        prefs.mapNotNull { (name, values) ->
            val skip = EXPORT_PREFS[name] ?: return@mapNotNull null
            values.filterKeys { it !in skip }.takeIf { it.isNotEmpty() }?.let { name to it }
        }.toMap()

    fun summary(watch: String, name: String?, h: HistorySnapshot): ArchiveWatch {
        val dates = (h.days.map { it.date } + h.nights.map { it.date }).sorted()
        return ArchiveWatch(watch, name, h.days.size, h.nights.size, h.workouts.size, dates.firstOrNull(), dates.lastOrNull())
    }

    /** The JS plugins in [settings]: the runtime keeps their ids in one key. */
    fun jsPlugins(settings: Map<String, String>): Int = settings["plugin.jsruntime.ids"]?.split(',')?.count { it.isNotBlank() } ?: 0

    /** The name a watch has in the app: the name given to it, else the one it says; null when neither is kept. */
    fun nameOf(all: Map<String, String>, watch: String): String? {
        val address = all.entries.firstOrNull { it.key.startsWith(ID_KEY) && it.value == watch }?.key?.removePrefix(ID_KEY) ?: return null
        fun byAddress(prefix: String) = all.entries.firstOrNull { it.key.startsWith(prefix) && norm(it.key.removePrefix(prefix)) == address }?.value?.takeIf { it.isNotBlank() }
        return byAddress(ALIAS) ?: byAddress(NAME)
    }

    private const val ID_KEY = "watch.id."
    private const val ALIAS = "WatchAlias_"
    private const val NAME = "DeviceName_"
    private fun norm(address: String) = address.filter { it.isLetterOrDigit() }.uppercase()
}

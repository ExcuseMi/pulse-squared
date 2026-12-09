package io.github.excusemi.pulsesquared.backup

import android.content.Context
import android.net.Uri
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores

/** [AppDataTransfer] on the phone's stores, to and from a file the person picked. Blocking: off the main thread. */
object AppDataFiles {
    private fun kv(context: Context) = AppStores.LocalKeyValueStore(context.applicationContext)
    private fun historyOf(context: Context): (String) -> io.github.excusemi.pulsesquared.history.HistoryDao =
        { watch -> HistoryDb.forWatch(context.applicationContext, watch).dao() }

    fun export(context: Context, uri: Uri): ArchiveManifest {
        val app = context.applicationContext
        val prefs = AppDataTransfer.exportPrefs(AppDataTransfer.EXPORT_PREFS.keys.associateWith { app.getSharedPreferences(it, Context.MODE_PRIVATE).all })
        val content = AppDataTransfer.collect(kv(context), historyOf(context), BuildConfig.VERSION_NAME, System.currentTimeMillis())
            .let { c ->
                val food = runCatching { io.github.excusemi.pulsesquared.history.FoodDb.get(app).dao().all() }.getOrDefault(emptyList())
                c.copy(manifest = c.manifest.copy(food = food.size), prefs = prefs, pluginStores = pluginStores(app), food = food)
            }
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("the file cannot be written")
        out.use { AppDataArchive.write(it, content) }
        val m = content.manifest
        AppLog.log(LogSource.App, "Data exported: ${m.watches.size} watches, ${m.settings} settings, ${prefs.size} preference files, ${m.jsPlugins} JS plugins (${content.pluginStores.size} stores), ${content.food.size} food entries; ${m.leftOut.size} secrets left out")
        return m
    }

    /** The JS plugins' stores: one file each in files/plugin_storage. */
    private fun storesDir(app: Context) = java.io.File(app.filesDir, io.github.excusemi.pulsesquared.plugin.jsruntime.PluginStoreFiles.EXPORT_DIR)

    private fun pluginStores(app: Context): Map<String, String> =
        storesDir(app).listFiles().orEmpty().filter { it.isFile && AppDataArchive.storeNameOk(it.name) }.associate { it.name to it.readText() }

    /** A store of the file in place of the one here (a plugin's store is one value, never merged). */
    private fun writeStores(app: Context, stores: Map<String, String>) {
        if (stores.isEmpty()) return
        val dir = storesDir(app).apply { mkdirs() }
        stores.filterKeys(AppDataArchive::storeNameOk).forEach { (name, text) ->
            val tmp = java.io.File(dir, "$name.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(java.io.File(dir, name))) tmp.delete()
        }
    }

    private fun writePrefs(app: Context, prefs: Map<String, Map<String, PrefValue>>) {
        prefs.forEach { (name, values) ->
            val e = app.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            values.forEach { (k, v) ->
                when (v.t) {
                    "s" -> e.putString(k, v.s)
                    "i" -> v.s?.toIntOrNull()?.let { e.putInt(k, it) }
                    "l" -> v.s?.toLongOrNull()?.let { e.putLong(k, it) }
                    "b" -> v.s?.toBooleanStrictOrNull()?.let { e.putBoolean(k, it) }
                    "f" -> v.s?.toFloatOrNull()?.let { e.putFloat(k, it) }
                    "set" -> e.putStringSet(k, v.set.orEmpty().toSet())
                }
            }
            e.commit()
        }
    }

    fun read(context: Context, uri: Uri): ArchiveRead {
        val input = context.contentResolver.openInputStream(uri) ?: return ArchiveRead.NotOurs
        return input.use { AppDataArchive.read(it) }
    }

    fun import(context: Context, content: AppDataContent, modes: Map<String, ImportMode>) {
        AppDataTransfer.apply(content, modes, kv(context), historyOf(context))
        val prefs = AppDataTransfer.importPrefs(content.prefs)
        writePrefs(context.applicationContext, prefs)
        writeStores(context.applicationContext, content.pluginStores)
        // Food entries by their id: one in the file takes the place of the same one here, the others stay.
        if (content.food.isNotEmpty()) io.github.excusemi.pulsesquared.history.FoodDb.get(context.applicationContext).dao().putAll(content.food)
        io.github.excusemi.pulsesquared.history.WorkoutUploadMarks.reload(context.applicationContext)
        AppLog.log(
            LogSource.App,
            "Data imported from ${content.manifest.app}: " +
                content.history.keys.joinToString { "$it ${(modes[it] ?: ImportMode.MERGE).name.lowercase()}" }.ifEmpty { "no history" } +
                ", ${content.settings.size} settings, ${prefs.size} preference files, ${content.pluginStores.size} plugin stores, ${content.food.size} food entries",
        )
        // The wake-up alarms came with it: planned on this phone now.
        runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.replan(context.applicationContext) }
            .onFailure { AppLog.log(LogSource.App, "Data import: the wake-up alarms not planned (${it.javaClass.simpleName})") }
    }
}

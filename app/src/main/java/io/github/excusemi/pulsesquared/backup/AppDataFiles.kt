package io.github.excusemi.pulsesquared.backup

import android.content.Context
import android.net.Uri
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.watch.AppStores

/** [AppDataTransfer] on the phone's stores, to and from a file the person picked. Blocking: off the main thread. */
object AppDataFiles {
    private fun kv(context: Context) = AppStores.LocalKeyValueStore(context.applicationContext)
    private fun historyOf(context: Context): (String) -> io.github.excusemi.pulsesquared.history.HistoryDao =
        { watch -> HistoryDb.forWatch(context.applicationContext, watch).dao() }

    /** [password]: a full backup ([FullBackup]), sealed with it; null: the normal backup, no secrets. */
    fun export(context: Context, uri: Uri, password: CharArray? = null): ArchiveManifest {
        val app = context.applicationContext
        val prefs = AppDataTransfer.exportPrefs(AppDataTransfer.EXPORT_PREFS.keys.associateWith { app.getSharedPreferences(it, Context.MODE_PRIVATE).all })
        val routineList = io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(app).also { it.reload() }.all.value
        // Recipients and keyed links in the routines travel with them (the steps keep working): the manifest says so.
        val included = RoutineRestore.sensitive(routineList)
        val content = AppDataTransfer.collect(kv(context), historyOf(context), BuildConfig.VERSION_NAME, System.currentTimeMillis(), full = password != null)
            .let { c ->
                val food = runCatching { io.github.excusemi.pulsesquared.history.FoodDb.get(app).dao().all() }.getOrDefault(emptyList())
                val secretFiles = AppDataTransfer.SECRET_PREFS.associateWith { app.getSharedPreferences(it, Context.MODE_PRIVATE).all }
                val secretPrefs = if (password == null) emptyMap() else AppDataTransfer.exportSecretPrefs(secretFiles)
                val secretsLeft = if (password == null) AppDataTransfer.secretPrefsLeftOut(secretFiles) else emptyList()
                c.copy(manifest = c.manifest.copy(food = food.size, leftOut = c.manifest.leftOut + secretsLeft + listOfNotNull(RoutineRestore.INCLUDED.takeIf { included })), prefs = prefs, secretPrefs = secretPrefs, pluginStores = pluginStores(app), food = food,
                    places = PhonePlaces.of(app).all(),
                    routines = routineList.takeIf { it.isNotEmpty() }?.let(io.github.excusemi.pulsesquared.routine.model.RoutineJson::encode))
            }
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("the file cannot be written")
        out.use { if (password != null) it.write(FullBackup.write(content, password)) else AppDataArchive.write(it, content) }
        val m = content.manifest
        if (password != null) AppLog.log(LogSource.App, "Full backup: sealed with a password, secrets (${content.secretPrefs.size} secret files) and plugin approvals in it")
        AppLog.log(LogSource.App, "Data exported: ${m.watches.size} watches, ${m.settings} settings, ${prefs.size} preference files, ${m.jsPlugins} JS plugins (${content.pluginStores.size} stores), ${content.food.size} food entries, ${content.places.size} places; ${RoutineRestore.reenter(m.leftOut).size} secrets left out" +
            (if (included) "; message recipients or keyed links in the routines included" else ""))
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

    /**
     * Home and the areas of the file joined with the ones here ([AppDataTransfer.mergePlaces]) and watched again; the
     * number of places after it. Nothing is written when the file has none or they are the same.
     */
    private fun importPlaces(app: Context, file: List<io.github.excusemi.pulsesquared.phoneevents.Place>): Int {
        val store = PhonePlaces.of(app)
        val here = store.all()
        val merged = AppDataTransfer.mergePlaces(here, file)
        if (merged != here) {
            store.restore(merged)
            runCatching { io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime.apply(app) }
                .onFailure { AppLog.log(LogSource.App, "Data import: Home and areas not watched yet (${it.javaClass.simpleName})") }
        }
        return merged.size
    }

    fun read(context: Context, uri: Uri): ArchiveRead {
        val input = context.contentResolver.openInputStream(uri)?.buffered() ?: return ArchiveRead.NotOurs
        // A full backup asks its password first ([unlock]).
        return input.use { FullBackup.readIfSealed(it)?.let(ArchiveRead::Locked) ?: AppDataArchive.read(it) }
    }

    /** A full backup opened with [password]: its content, or [ArchiveRead.WrongPassword]. */
    fun unlock(locked: ArchiveRead.Locked, password: CharArray): ArchiveRead = FullBackup.read(locked.file, password).also {
        AppLog.log(LogSource.App, if (it is ArchiveRead.Ok) "Full backup opened with its password" else "Full backup: not opened (${it.javaClass.simpleName})")
    }

    fun import(context: Context, content: AppDataContent, modes: Map<String, ImportMode>) {
        val joined = AppDataTransfer.apply(content, modes, kv(context), historyOf = historyOf(context))
        if (joined.isNotEmpty()) AppLog.log(LogSource.App, "Data import: the file's watch is linked here already, " +
            joined.entries.joinToString { (from, to) -> "$from joined $to" } + " (history and values on the linked watch)")
        val prefs = AppDataTransfer.importPrefs(content.prefs, joined)
        writePrefs(context.applicationContext, prefs)
        // Each watch's resting heart rate source is held in memory: read again from what was written.
        io.github.excusemi.pulsesquared.history.RestHrSources.reload(context.applicationContext)
        // The accounts' secrets: only from a full backup its password opened.
        val secretPrefs = AppDataTransfer.importSecretPrefs(content)
        writePrefs(context.applicationContext, secretPrefs)
        writeStores(context.applicationContext, content.pluginStores)
        // Food entries by their id: one in the file takes the place of the same one here, the others stay.
        if (content.food.isNotEmpty()) io.github.excusemi.pulsesquared.history.FoodDb.get(context.applicationContext).dao().putAll(content.food)
        io.github.excusemi.pulsesquared.history.WorkoutUploadMarks.reload(context.applicationContext)
        io.github.excusemi.pulsesquared.widget.HomeWidget.poke(context)
        val places = importPlaces(context.applicationContext, content.places)
        // The routines of the file take the place of those here (a backup is the whole set), each on the watch it joined
        // here; a file whose routines read as none (another format) leaves the ones here as they are.
        val routines = RoutineRestore.plan(content.routines, joined)
        if (routines != null && !routines.keepHere) {
            io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(context.applicationContext).save(routines.read)
            runCatching { io.github.excusemi.pulsesquared.routine.live.LiveRoutines.replan("data import") }
        }
        // A file of an older version: its alerts as they are now (the routines' at the save above).
        runCatching { io.github.excusemi.pulsesquared.notifications.SavedAlerts.run(context) }.getOrNull()?.let { AppLog.log(LogSource.App, it) }
        // The watch settings routines, the face's and the automatic rules came with the settings.
        runCatching { io.github.excusemi.pulsesquared.routines.WhileRunner.restored(context) }
            .onFailure { AppLog.log(LogSource.App, "Data import: the watch settings routines not started (${it.javaClass.simpleName})") }
        AppLog.log(
            LogSource.App,
            "Data imported from ${content.manifest.app}${if (content.full) " (full backup, secrets, ${secretPrefs.size} secret files and plugin approvals too)" else ""}: " +
                content.history.keys.joinToString { "$it ${(modes[it] ?: ImportMode.MERGE).name.lowercase()}" }.ifEmpty { "no history" } +
                ", ${content.settings.size} settings, ${prefs.size} preference files, ${content.pluginStores.size} plugin stores, ${content.food.size} food entries, " +
                "$places places, ${RoutineRestore.logLine(routines)}",
        )
        // A set-up app came back: no "Get started" card for it.
        if (io.github.excusemi.pulsesquared.ui.today.FirstRun.restored(context.applicationContext, content.settings, content.history.keys))
            AppLog.log(LogSource.App, "Data import: the file has a watch, the first-run card is done")
        // The wake-up alarms came with it: planned on this phone now.
        runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.replan(context.applicationContext, why = "a data import") }
            .onFailure { AppLog.log(LogSource.App, "Data import: the wake-up alarms not planned (${it.javaClass.simpleName})") }
    }
}

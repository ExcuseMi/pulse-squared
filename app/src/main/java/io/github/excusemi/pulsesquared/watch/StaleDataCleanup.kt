package io.github.excusemi.pulsesquared.watch

import android.content.Context
import io.github.excusemi.pulsesquared.history.HistoryDb
import java.io.File

/**
 * [StaleData] on the phone: the linked watches are Android's associations; the store, the history files, the
 * preference files Export data carries (no secret ones) and the plugins' files are read here. [apply] deletes what
 * [scan] finds, a history file only after the rows the linked watch's history lacks joined it. Blocking.
 */
object StaleDataCleanup {
    /** What [apply] did: per category how many went, the rows merged, and the items left (with why). */
    data class Done(val removed: Map<StaleData.Category, Int>, val merged: Int, val kept: List<Pair<StaleData.Item, String>>)

    /** Android's associations (tests set their own). */
    @Volatile internal var associations: (Context) -> List<String> = { org.avmedia.gshockapi.ble.GShockPairingManager.getAssociations(it) }

    /** The watches linked now, each address once, upper case. */
    fun linked(context: Context): List<String> =
        runCatching { associations(context.applicationContext) }.getOrDefault(emptyList())
            .filter { it.isNotBlank() }.distinctBy { it.uppercase() }.map { it.uppercase() }

    /**
     * The watches whose data and list entry stay: the linked ones and the restored ones that wait to be paired. Without
     * any watch linked none, as before.
     */
    private fun current(app: Context, kv: KeyValueStore): List<String> = linked(app).let { l ->
        if (l.isEmpty()) l else (l + DeviceAddressList.parse(kv.get(DeviceAddressList.KEY)).filter { RestoredWatches.isRestored(kv, it) }).distinct()
    }

    fun scan(context: Context): List<StaleData.Item> {
        val app = context.applicationContext
        val prefs = io.github.excusemi.pulsesquared.backup.AppDataTransfer.EXPORT_PREFS.keys.associateWith { name ->
            runCatching { app.getSharedPreferences(name, Context.MODE_PRIVATE).all.keys.toSet() }.getOrDefault(emptySet())
        }
        val plugins = PLUGIN_DIRS.flatMap { d -> File(app.filesDir, d).listFiles().orEmpty().filter { it.isFile }.map { "$d/${it.name}" } }
        val kv = AppStores.LocalKeyValueStore(app)
        return StaleData.find(StaleData.Input(
            kv = kv,
            linked = current(app, kv),
            databases = app.databaseList().toList(),
            history = { HistoryDb.snapshotOf(app, it) },
            prefs = prefs,
            pluginFiles = plugins,
        ))
    }

    fun apply(context: Context, items: List<StaleData.Item>): Done {
        val app = context.applicationContext
        val kv = AppStores.LocalKeyValueStore(app)
        val removed = LinkedHashMap<StaleData.Category, Int>()
        val kept = mutableListOf<Pair<StaleData.Item, String>>()
        var merged = 0
        fun done(c: StaleData.Category, n: Int = 1) { removed[c] = (removed[c] ?: 0) + n }
        items.forEach { i -> i.kept?.let { kept += i to it } }
        val todo = items.filter { it.kept == null }

        // History first: a file goes only once what it adds is in the linked watch's history.
        for (i in todo.filter { it.category == StaleData.Category.HISTORY }) {
            val ok = runCatching {
                if (i.rows > 0) merged += HistoryDb.mergeMissing(app, i.name, i.into ?: error("no history to join"))
                HistoryDb.delete(app, i.name.removePrefix("health_history-").removeSuffix(".db"), listOf(i.name))
            }
            ok.onSuccess { done(i.category) }.onFailure { kept += i to "not joined: ${it.javaClass.simpleName}" }
        }

        val keys = todo.filter { it.category == StaleData.Category.KEYS || it.category == StaleData.Category.MARKS }
        if (keys.isNotEmpty()) {
            runCatching { kv.putAll(keys.associate { it.name to null }) }
                .onSuccess { keys.forEach { done(it.category) } }.onFailure { e -> keys.forEach { kept += it to "not deleted: ${e.javaClass.simpleName}" } }
        }

        val list = todo.filter { it.category == StaleData.Category.ADDRESS_LIST }
        if (list.isNotEmpty()) {
            val stay = current(app, kv)
            val next = DeviceAddressList.parse(kv.get(DeviceAddressList.KEY)).filter { a -> stay.any { DeviceAddressList.same(it, a) } }
            runCatching { kv.put(DeviceAddressList.KEY, DeviceAddressList.join(next)) }
                .onSuccess { done(StaleData.Category.ADDRESS_LIST, list.size) }.onFailure { e -> list.forEach { kept += it to "not written: ${e.javaClass.simpleName}" } }
        }

        todo.filter { it.category == StaleData.Category.LAST_WATCH }.forEach { i ->
            i.into?.let { runCatching { kv.put(i.name, it) }.onSuccess { done(i.category) } }
        }

        todo.filter { it.category == StaleData.Category.PREFS }.groupBy { it.file.orEmpty() }.forEach { (file, prefItems) ->
            val ok = runCatching { app.getSharedPreferences(file, Context.MODE_PRIVATE).edit().apply { prefItems.forEach { remove(it.name) } }.commit() }.getOrDefault(false)
            if (ok) done(StaleData.Category.PREFS, prefItems.size) else prefItems.forEach { kept += it to "not written" }
        }

        todo.filter { it.category == StaleData.Category.PLUGIN_FILES }.forEach { i ->
            val f = File(app.filesDir, i.name)
            if (!f.exists() || f.delete()) done(i.category) else kept += i to "not deleted"
        }

        // The screens' lists of watches read the store again.
        runCatching { io.github.excusemi.pulsesquared.session.KeepConnected.load(app) }
        runCatching { io.github.excusemi.pulsesquared.session.WatchRoles.load(app) }
        return Done(removed, merged, kept)
    }

    private val PLUGIN_DIRS = listOf("plugin_storage", "plugin_ui")
}

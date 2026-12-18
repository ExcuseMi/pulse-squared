package io.github.excusemi.pulsesquared.routine.store

import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineJson
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The routines, one JSON file ([RoutineJson]) in the app's files, written whole (a temp file renamed over it). It holds
 * only settings: what ran and when is in the [RoutineStateDb], which may be deleted at any time without losing one.
 */
class RoutineStore(internal val file: File) {
    private val _all = MutableStateFlow(read())
    val all: StateFlow<List<Routine>> = _all

    fun get(id: String): Routine? = _all.value.firstOrNull { it.id == id }

    @Synchronized
    fun save(list: List<Routine>) {
        val distinct = list.distinctBy { it.id }
        write(RoutineJson.encode(distinct))
        _all.value = distinct
    }

    /** Adds [r] or replaces the one with its id, in place. */
    @Synchronized
    fun put(r: Routine) {
        val list = _all.value
        save(if (list.any { it.id == r.id }) list.map { if (it.id == r.id) r else it } else list + r)
    }

    @Synchronized
    fun remove(id: String) = save(_all.value.filter { it.id != id })

    @Synchronized
    fun update(id: String, change: (Routine) -> Routine): Routine? {
        val r = get(id) ?: return null
        return change(r).also(::put)
    }

    /** Reads the file again (a restore wrote it). */
    fun reload() { _all.value = read() }

    /**
     * The routines in the file; none when there is none. A file that does not read is copied aside first
     * ([FILE].unreadable), so the next save does not take the only copy of the person's routines.
     */
    private fun read(): List<Routine> {
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText() }.getOrNull()
        val list = text?.let(RoutineJson::decode).orEmpty()
        // [RoutineJson.decode] gives none for a file it cannot read; only a file that says it has none is empty.
        if (list.isEmpty() && (text == null || !saysNone(text))) {
            runCatching { file.copyTo(File(file.parentFile, file.name + UNREADABLE), overwrite = true) }
            runCatching { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Routines: the routines file did not read; kept aside as ${file.name}$UNREADABLE") }
        }
        return list
    }

    /** [text] is a routines file of this version with no routines in it. */
    private fun saysNone(text: String): Boolean = runCatching {
        val o = com.google.gson.JsonParser.parseString(text).asJsonObject
        o.get("v")?.asInt == RoutineJson.VERSION && (o.get("routines")?.asJsonArray?.size() ?: 0) == 0
    }.getOrDefault(false) || text.isBlank()

    private fun write(text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        // On the disk before the rename: a power loss leaves the old file or the new one, never an empty one.
        java.io.FileOutputStream(tmp).use { out -> out.write(text.toByteArray(Charsets.UTF_8)); out.fd.sync() }
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
    }

    companion object {
        const val FILE = "routines.json"
        /** The suffix of a routines file that did not read, kept aside. */
        const val UNREADABLE = ".unreadable"

        @Volatile private var app: RoutineStore? = null

        /** The app's store, in its files folder. */
        fun of(context: android.content.Context): RoutineStore {
            val f = File(context.applicationContext.filesDir, FILE)
            // Another files folder (a test's new app): its own store.
            app?.takeIf { it.file == f }?.let { return it }
            return synchronized(this) { app?.takeIf { it.file == f } ?: RoutineStore(f).also { app = it } }
        }
    }
}

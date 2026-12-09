package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import java.io.File

/** Where one store's JSON lives: [read] null when there is none, [write] null deletes it. */
interface StoreFile {
    fun read(): String?
    fun write(text: String?)
}

/** A store as one key of a [PluginStorage]: only for a host without files (JVM tests). */
class KvStoreFile(private val storage: PluginStorage, private val key: String) : StoreFile {
    override fun read(): String? = storage.get(key)
    override fun write(text: String?) { if (text == null) storage.delete(key) else storage.put(key, text) }
}

/** A store as its own file ([PluginStoreFiles]): written to a temporary file next to it, then renamed over it. */
class DiskStoreFile(private val file: File) : StoreFile {
    override fun read(): String? = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()

    override fun write(text: String?) {
        if (text == null) { file.delete(); return }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) { tmp.delete(); throw JsRefused("storage: not written") } }
    }
}

/**
 * The JS plugins' stores on the phone: one file per plugin (`<id>.json`) and per watch instance (`<id>@<watch>.json`)
 * in [dir] (`files/plugin_storage` of the app: in Android's backup and, as [EXPORT_DIR], in Export data). Megabytes do
 * not belong in the app's settings store, which is read whole at every start.
 */
class PluginStoreFiles(val dir: File) {
    fun file(id: String, watch: String?): File = File(dir, name(id, watch))

    /** The blocks plugin [id] shows ([JsUi]): next to the stores, not in Export data (the plugin shows them again). */
    fun uiFile(id: String): File = File(File(dir.parentFile, UI_DIR), "$id.json")

    /** Every store of plugin [id] (its own and its watches') and its blocks. */
    fun deleteAll(id: String) {
        dir.listFiles()?.filter { it.name == "$id.json" || it.name.startsWith("$id@") }?.forEach { it.delete() }
        uiFile(id).delete()
    }

    /** Every plugin's store of [watch] (the watch's data was deleted). */
    fun deleteWatch(watch: String) { val s = "@${safe(watch)}.json"; dir.listFiles()?.filter { it.name.endsWith(s) }?.forEach { it.delete() } }

    companion object {
        /** The folder under the app's files: Export data carries every file in it. */
        const val EXPORT_DIR = "plugin_storage"
        const val UI_DIR = "plugin_ui"

        fun name(id: String, watch: String?): String = if (watch == null) "$id.json" else "$id@${safe(watch)}.json"

        private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }
}

/**
 * `storage.get/set/remove/keys` for a JS plugin (`permissions.storage: true`, the permission `storage`): a key-value
 * store of JSON values, kept in its own file ([PluginStoreFiles]; it survives restarts and is part of Export data; put
 * tokens in a setting of type secret instead). [MAX_BYTES] for keys and values together, [MAX_VALUE] for one value.
 */
class JsStorage(private val file: StoreFile) {
    /** The store as one key of [storage] (a host without files). */
    constructor(storage: PluginStorage, id: String) : this(KvStoreFile(storage, "$id.$SUFFIX"))

    private val gson = Gson()
    private val type = object : TypeToken<Map<String, String>>() {}.type

    /** What the file holds, read once (a store of megabytes is not parsed again at every call). */
    @Volatile private var cached: Map<String, String>? = null

    /** The values as JSON texts by key. */
    fun all(): Map<String, String> = cached ?: (file.read()?.let { runCatching { gson.fromJson<Map<String, String>>(it, type) }.getOrNull() }.orEmpty()).also { cached = it }

    fun write(values: Map<String, String>) {
        file.write(if (values.isEmpty()) null else gson.toJson(values))
        cached = values.toMap()
    }

    companion object {
        const val PERMISSION = "storage"
        const val SUFFIX = "store"
        const val MAX_BYTES = 4 * 1024 * 1024
        const val MAX_VALUE = 1024 * 1024
        const val MAX_KEYS = 4096
        const val MAX_KEY = 100

        fun size(values: Map<String, String>): Int = values.entries.sumOf { (k, v) -> k.toByteArray().size + v.toByteArray().size }
    }
}

/**
 * The calls of one context on its plugin's [JsStorage]: checked (permission, key, value, quota; [JsRefused]). A dry
 * run writes into memory only ([dry]): what it would store never reaches the plugin's store. The changes of a call are
 * written at its end ([flush]).
 */
class StorageCalls(private val store: JsStorage?, private val allowed: () -> String?, private val dry: Boolean) {
    private val gson = Gson()
    /** The values as this call changes them; a dry run keeps them for good (it never writes). */
    private var overlay: MutableMap<String, String>? = null
    private var dirty = false
    /** The bytes of [overlay]'s keys and values, kept as it changes (a set never counts the whole store again). */
    private var bytes = 0

    private fun values(): MutableMap<String, String> = overlay ?: (store?.all().orEmpty().toMutableMap()).also { overlay = it; bytes = JsStorage.size(it) }

    private fun entryBytes(k: String, v: String?) = if (v == null) 0 else k.toByteArray().size + v.toByteArray().size

    private fun save(@Suppress("UNUSED_PARAMETER") v: Map<String, String>) { if (!dry) dirty = true }

    /** The end of a call: what it changed is written once (thousands of sets in one call are one write). */
    fun flush() {
        if (dry) return
        val v = overlay
        overlay = null
        if (dirty && v != null) { dirty = false; store?.write(v) }
    }

    /** `storage.<op>` with [argsJson] from the prelude: its answer as JSON. */
    fun call(op: String, argsJson: String): String {
        allowed()?.let { throw JsRefused(it) }
        val a = runCatching { JsonParser.parseString(argsJson).asJsonObject }.getOrNull() ?: throw JsRefused("storage: bad arguments")
        fun key(): String {
            val k = a.get("key")?.takeIf { it.isJsonPrimitive }?.asString ?: throw JsRefused("storage: a key")
            if (k.isEmpty() || k.length > JsStorage.MAX_KEY) throw JsRefused("storage: a key of 1 to ${JsStorage.MAX_KEY} characters")
            return k
        }
        return when (op) {
            "get" -> values()[key()]?.let { "{\"value\":$it}" } ?: "{}"
            "keys" -> gson.toJson(mapOf("keys" to values().keys.sorted()))
            "remove" -> { val v = values(); val k = key(); v.remove(k)?.let { bytes -= entryBytes(k, it); save(v) }; "{}" }
            "set" -> {
                val k = key()
                val raw = a.get("value")?.takeIf { it.isJsonPrimitive }?.asString ?: throw JsRefused("storage.set(key, value): a value JSON can hold")
                if (raw.toByteArray().size > JsStorage.MAX_VALUE) throw JsRefused("storage: a value of more than ${JsStorage.MAX_VALUE / 1024 / 1024} MB")
                val v = values()
                if (k !in v && v.size >= JsStorage.MAX_KEYS) throw JsRefused("storage: more than ${JsStorage.MAX_KEYS} keys")
                val next = bytes - entryBytes(k, v[k]) + entryBytes(k, raw)
                if (next > JsStorage.MAX_BYTES) throw JsRefused("storage: more than ${JsStorage.MAX_BYTES / 1024 / 1024} MB")
                v[k] = raw
                bytes = next
                save(v)
                "{}"
            }
            else -> throw JsRefused("storage: unknown call $op")
        }
    }
}

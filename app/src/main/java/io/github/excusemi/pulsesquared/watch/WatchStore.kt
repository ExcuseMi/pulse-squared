package io.github.excusemi.pulsesquared.watch

import com.google.gson.Gson

/**
 * Every value the app keeps about a watch, kept per watch ([WatchKeys]) with the time it was stored, as a
 * [StoredValue]. Android-free.
 */
class WatchStore(
    /** The app-wide store under it (the alert patterns live there, the same for every watch). */
    val kv: KeyValueStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val gson = Gson()

    companion object {
        /** The pseudo watch of what is the same on every watch. */
        const val ALL = "_all"
    }

    private class Envelope(val v: String? = null, val at: Long = 0)

    fun put(watch: String, name: String, value: String, atMs: Long = clock()) {
        if (watch.isBlank()) return
        kv.put(WatchKeys.scoped(name, watch), gson.toJson(Envelope(value, atMs)))
    }

    /** Several values of [watch] in one store write; a null value deletes its name. */
    fun putAll(watch: String, values: Map<String, String?>, atMs: Long = clock()) {
        if (watch.isBlank()) return
        kv.putAll(values.entries.associate { (name, v) -> WatchKeys.scoped(name, watch) to v?.let { gson.toJson(Envelope(it, atMs)) } })
    }

    /** The value of [name] for [watch]; null for none. */
    fun get(watch: String, name: String): StoredValue<String>? {
        if (watch.isBlank()) return null
        val raw = kv.get(WatchKeys.scoped(name, watch)) ?: return null
        val e = runCatching { gson.fromJson(raw, Envelope::class.java) }.getOrNull() ?: return null
        return e.v?.let { StoredValue(it, watch, e.at) }
    }

    fun delete(watch: String, name: String) {
        if (watch.isNotBlank()) kv.delete(WatchKeys.scoped(name, watch))
    }

    /** A re-paired watch has a new key: every value of [from] goes to [to]. */
    fun move(from: String, to: String) {
        if (from.isBlank() || to.isBlank() || from == to) return
        for (key in kv.keys().filter { WatchKeys.belongsTo(it, from) }) {
            val name = key.removeSuffix("@$from")
            kv.get(key)?.let { kv.put(WatchKeys.scoped(name, to), it) }
            kv.delete(key)
        }
    }

    /**
     * A watch paired again took its earlier id ([WatchIdentity]): what was stored meanwhile under [from] joins [to];
     * a value [to] has already stays (the watch's ids, Home Assistant's among them, are never replaced).
     */
    fun mergeInto(from: String, to: String) {
        if (from.isBlank() || to.isBlank() || from == to) return
        val keys = kv.keys()
        for (key in keys.filter { WatchKeys.belongsTo(it, from) }) {
            val target = WatchKeys.scoped(key.removeSuffix("@$from"), to)
            if (target !in keys) kv.get(key)?.let { kv.put(target, it) }
            kv.delete(key)
        }
    }
}

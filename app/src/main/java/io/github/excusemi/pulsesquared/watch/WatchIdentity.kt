package io.github.excusemi.pulsesquared.watch

/**
 * The stable id of each physical watch, the key of every per-watch store (the app's, the plugins', Home Assistant's
 * and Health Connect's ids hang off it). The Bluetooth address is only an attribute: a watch paired again gets a new
 * address and keeps its id. A watch the app has not seen before gets the id of its first address ([WatchKeys.of]),
 * the id older versions gave it, so the upgrade changes no stored id. Android-free.
 */
class WatchIdentity(private val kv: KeyValueStore, private val clock: () -> Long = System::currentTimeMillis) {
    /** The id of the watch at [address]; "" for no address. */
    fun of(address: String): String {
        if (address.isBlank()) return ""
        return stored(address) ?: WatchKeys.of(address)
    }

    /** True once the id of [address] is decided ([settle] or [sameWatch]). */
    fun decided(address: String): Boolean = address.isNotBlank() && stored(address) != null

    /**
     * Decides once which watch [address] is, at its pairing or first connection. A watch seen before under its own id
     * ([seenUnder]) keeps it. Else the one known id that is no longer paired and was last seen with the same [name]
     * ([io.github.excusemi.pulsesquared.plugins.RePair]) is this watch, paired again; with none or several, its own id.
     * [known]: the ids seen at a connection; [paired]: the paired addresses now. Returns the id and the id it would
     * have had on its own when that differs (its stores written meanwhile belong to the id now).
     */
    fun settle(address: String, name: String, known: List<String>, paired: List<String>, nameOf: (String) -> String?, seenUnder: (String) -> Boolean): Settled {
        if (address.isBlank()) return Settled("", null)
        stored(address)?.let { return Settled(it, null) }
        val own = WatchKeys.of(address)
        val others = paired.filterNot { same(it, address) }.map(::of).toSet()
        val from = if (seenUnder(own)) null else io.github.excusemi.pulsesquared.plugins.RePair.find(own, name, known, others, nameOf)
        val id = from ?: own
        put(address, id)
        return Settled(id, own.takeIf { it != id })
    }

    /**
     * True when the app knows nothing of [address]: no id decided for it and no removed mark. Read at a pairing,
     * before it decides anything: a watch new to this phone whose bond is not made leaves no data, while one seen
     * before (removed with its data kept, paired again at the same address) keeps its history.
     */
    fun unknown(address: String): Boolean =
        address.isNotBlank() && stored(address) == null && runCatching { kv.get(REMOVED + norm(address)) }.getOrNull() == null

    /**
     * The person said the watch at [newAddress] is the one at [oldAddress] ("Same watch as X?"): it takes that watch's
     * id. Returns the id it had before when that differs (to merge what was stored under it).
     */
    fun sameWatch(newAddress: String, oldAddress: String): Settled {
        val id = of(oldAddress)
        if (newAddress.isBlank() || id.isBlank()) return Settled(of(newAddress), null)
        val before = of(newAddress)
        put(newAddress, id)
        return Settled(id, before.takeIf { it != id })
    }

    /** [address] is a watch of its own ("Keep both"). */
    fun ownWatch(address: String) {
        if (address.isNotBlank()) put(address, of(address))
    }

    /**
     * [address] was removed (its watch named [name]): its id stays with it, marked removed, so the watch paired again
     * under a new address can be asked about ("Same watch as X?", [removed]) and takes its id back.
     */
    fun forget(address: String, name: String = "") {
        if (address.isBlank()) return
        put(address, of(address))
        runCatching { kv.put(REMOVED + norm(address), "${clock()}\t$name") }
    }

    /**
     * The removed watches ([forget]) that are not paired now ([paired]: no address of their id is), one per id, the
     * latest removal of each; newest first.
     */
    fun removed(paired: List<String>): List<Removed> {
        val pairedIds = paired.map(::of).toSet()
        val pairedNorm = paired.map(::norm).toSet()
        return runCatching { kv.keys() }.getOrDefault(emptySet()).filter { it.startsWith(REMOVED) }.mapNotNull { key ->
            val n = key.removePrefix(REMOVED)
            val v = runCatching { kv.get(key) }.getOrNull() ?: return@mapNotNull null
            val address = n.chunked(2).joinToString(":")
            val id = of(address)
            if (n in pairedNorm || id.isBlank() || id in pairedIds) return@mapNotNull null
            Removed(address, id, v.substringAfter('\t', ""), v.substringBefore('\t').toLongOrNull() ?: 0L)
        }.sortedByDescending { it.atMs }.distinctBy { it.id }
    }

    /** The addresses of watch [id] other than [except] the app knows (decided ones), the latest removed first. */
    fun addressesOf(id: String, except: String): List<String> {
        if (id.isBlank()) return emptyList()
        val keys = runCatching { kv.keys() }.getOrDefault(emptySet())
        val at = { n: String -> runCatching { kv.get(REMOVED + n) }.getOrNull()?.substringBefore('\t')?.toLongOrNull() ?: 0L }
        return keys.filter { it.startsWith(KEY) }.map { it.removePrefix(KEY) }
            .filter { it != norm(except) && stored(it) == id }
            .sortedByDescending(at).map { it.chunked(2).joinToString(":") }
    }

    /** The paired address of watch [id] (the latest of [paired]); else the address an id made from one names. */
    fun addressOf(id: String, paired: List<String>): String? =
        paired.lastOrNull { of(it) == id } ?: WatchKeys.addressOf(id)

    /** True when another of [paired] than [address] belongs to the same watch. */
    fun sharedWithOther(address: String, paired: List<String>): Boolean {
        val id = of(address)
        return id.isNotBlank() && paired.any { !same(it, address) && of(it) == id }
    }

    /** What [settle] or [sameWatch] decided: the watch's [id], and [mergeFrom], the id used before when it differs. */
    data class Settled(val id: String, val mergeFrom: String?)

    /** A removed watch: its last [address], its [id], the [name] it had and when it was removed. */
    data class Removed(val address: String, val id: String, val name: String, val atMs: Long)

    private fun stored(address: String): String? = runCatching { kv.get(KEY + norm(address)) }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun put(address: String, id: String) {
        runCatching { kv.put(KEY + norm(address), id) }
    }

    private fun same(a: String, b: String) = norm(a) == norm(b)

    private fun norm(address: String) = address.filter { it.isLetterOrDigit() }.uppercase()

    companion object {
        const val KEY = "watch.id."
        const val REMOVED = "watch.removed."
    }
}

/** The app's [WatchIdentity] on its storage, set at app start; before that, every address is its own watch. */
object WatchIds {
    @Volatile var identity: WatchIdentity? = null

    fun of(address: String): String = identity?.of(address) ?: WatchKeys.of(address)
}

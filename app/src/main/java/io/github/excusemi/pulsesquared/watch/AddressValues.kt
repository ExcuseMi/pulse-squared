package io.github.excusemi.pulsesquared.watch

/**
 * The values the app keeps per Bluetooth address: the card's name, Keep connected, the watch's role, its stored watch
 * name and the home snapshot. A watch paired again gets a new address and keeps its id ([WatchIdentity]); these values
 * follow it once, from its old address or, when that was removed, from what was kept under its id at the removal
 * ([keep]). Android-free.
 */
class AddressValues(private val kv: KeyValueStore, private val store: WatchStore = WatchStore(kv)) {
    /** One kind of value: its store key is [prefix] and the address; [replaces]: the old one wins over the new one's. */
    enum class Kind(val prefix: String, val label: String, val replaces: Boolean) {
        ALIAS("WatchAlias_", "its name", false),
        KEEP_CONNECTED("KeepConnected_", "Keep connected", true),
        ROLE("WatchRole_", "its role", true),
        DEVICE_NAME("DeviceName_", "its watch name", false),
        SNAPSHOT("home.snapshot.", "its home values", false),
    }

    /** [address] of watch [id] is removed: its values are kept under the id (the address's own go with the removal). */
    fun keep(address: String, id: String) {
        if (address.isBlank() || id.isBlank()) return
        for (k in Kind.entries) read(k, address)?.let { store.put(id, kept(k), it) }
    }

    /**
     * Watch [id], paired again at [to]: each value of [from] (else the one kept under the id) goes to [to], once (the
     * source is deleted). A value [to] has already stays unless the kind [Kind.replaces]. Returns the kinds moved.
     */
    fun move(from: String?, to: String, id: String): List<Kind> {
        if (to.isBlank()) return emptyList()
        val moved = ArrayList<Kind>()
        for (k in Kind.entries) {
            val old = from?.takeIf { it.isNotBlank() && norm(it) != norm(to) }
            val fromAddress = old?.let { read(k, it) }
            val value = fromAddress ?: id.takeIf { it.isNotBlank() }?.let { store.get(it, kept(k))?.value } ?: continue
            if (k.replaces || read(k, to) == null) {
                kv.put(k.prefix + to.uppercase(), value)
                moved += k
            }
            if (fromAddress != null) old.let { a -> listOf(a, a.uppercase()).distinct().forEach { kv.delete(k.prefix + it) } }
            if (id.isNotBlank()) store.delete(id, kept(k))
        }
        return moved
    }

    private fun read(k: Kind, address: String): String? =
        (kv.get(k.prefix + address.uppercase()) ?: kv.get(k.prefix + address))?.takeIf { it.isNotBlank() }

    private fun kept(k: Kind) = "address." + k.prefix

    private fun norm(a: String) = a.filter { it.isLetterOrDigit() }.uppercase()

    companion object {
        /** "its name, Keep connected" for the log. */
        fun describe(kinds: List<Kind>): String = kinds.joinToString(", ") { it.label }
    }
}

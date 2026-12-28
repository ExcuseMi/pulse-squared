package io.github.excusemi.pulsesquared.watch

/**
 * The form of a watch's id: "gshock-aabbccddeeff", made once from the first address the app saw it with. The id of
 * the watch at an address is [WatchIdentity.of]: a watch paired again keeps its id under its new address.
 */
object WatchKeys {
    /** The id an address gives a watch seen with it first; "" for no address. Which watch an address is: [WatchIds.of]. */
    fun of(address: String): String = if (address.isBlank()) "" else "gshock-" + address.filter { it.isLetterOrDigit() }.lowercase()

    /** "gshock-aabbccddeeff" gives "AA:BB:CC:DD:EE:FF"; null for a key that holds no address. */
    fun addressOf(key: String): String? {
        val hex = key.removePrefix("gshock-")
        if (hex.length != 12 || !hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return hex.uppercase().chunked(2).joinToString(":")
    }

    /** The store key of [name] for [watch]: "name@gshock-aabbccddeeff". */
    fun scoped(name: String, watch: String): String = "$name@$watch"

    /** True for a store key that belongs to [watch]. */
    fun belongsTo(storeKey: String, watch: String): Boolean = watch.isNotBlank() && storeKey.endsWith("@$watch")

    /** True for a feature's store key that ends with [watch] ("lastTimeSync_<watch>", "links.<watch>"); a plugin's own key is not one. */
    fun trailedBy(storeKey: String, watch: String): Boolean = watch.isNotBlank() && !pluginGlobal(storeKey) &&
        storeKey.length > watch.length && storeKey.endsWith(watch) && storeKey[storeKey.length - watch.length - 1] in "_./"

    /** A key of a plugin's store for all watches (or Home Assistant's): the plugin's own, whatever id it holds. */
    fun pluginGlobal(storeKey: String): Boolean = storeKey.startsWith("plugin.") || storeKey.startsWith("ha.")
}

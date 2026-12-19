package io.github.excusemi.pulsesquared.session

/**
 * How a log line names its watch: "GBX-H5600", never its Bluetooth address ("watch ..EE:FF" while its name is not
 * known), null without an address. Every line of the session, sync, notification, setting, smart alarm and health paths uses it.
 */
object WatchLabel {
    /** The watch by its name in a log line, never its Bluetooth address; without a name, [unnamed]. */
    fun of(address: String?): String? {
        val a = address?.uppercase()?.takeIf { it.isNotBlank() } ?: return null
        return named(a) ?: unnamed(a)
    }

    /**
     * Its name when one is known, else null. Two known watches of the same name each get their address's last two bytes
     * after it ("GBX-H5600 ..EE:FF"), so their lines stay apart without the address.
     */
    fun named(address: String): String? {
        val a = address.uppercase()
        val name = nameOf(a) ?: return null
        val twin = runCatching { WatchRoles.addresses() }.getOrDefault(emptyList()).any { !it.equals(a, ignoreCase = true) && nameOf(it.uppercase()) == name }
        return if (twin) "$name ..${a.takeLast(5)}" else name
    }

    private fun nameOf(a: String): String? = runCatching { WatchRoles.nameOf(a) }.getOrNull()?.removePrefix("CASIO")?.trim()?.takeIf { it.isNotBlank() }

    /**
     * The watch for a log line when the caller has a [name] too (its session's): [named], else [name] (not an
     * address), else [unnamed]. Null without an address.
     */
    fun of(address: String?, name: String?): String? {
        val a = address?.uppercase()?.takeIf { it.isNotBlank() } ?: return null
        return named(a) ?: name?.removePrefix("CASIO")?.trim()?.takeIf { it.isNotBlank() && !it.equals(a, ignoreCase = true) } ?: unnamed(a)
    }

    private val KEY = Regex("gshock-([0-9a-f]{12})(?![0-9a-fA-F])")

    /** [text] with each watch key ("gshock-aabbccddeeff") as the watch's log name ([of]): no address in a log line. */
    fun keysNamed(text: String): String = if ("gshock-" !in text) text else KEY.replace(text) { m ->
        of(io.github.excusemi.pulsesquared.watch.WatchKeys.addressOf(m.value)) ?: m.value
    }

    /**
     * [text] with each full Bluetooth address as the watch's log name ([of]): a line that still holds one names it. The
     * addresses as the log's last guard finds them ([io.github.excusemi.pulsesquared.log.LogMask.eachAddress]).
     */
    fun addressesNamed(text: String): String = io.github.excusemi.pulsesquared.log.LogMask.eachAddress(text) { a -> of(a) ?: a }

    /** A watch with no name known: its address's last two bytes only, as the uploaded log masks it ("watch ..EE:FF"). Pure. */
    fun unnamed(address: String): String = "watch .." + address.uppercase().takeLast(5)

    /** The watch the running code works for ([io.github.excusemi.pulsesquared.watch.PerWatch.acting]); null outside one watch's work. */
    fun acting(): String? = of(io.github.excusemi.pulsesquared.watch.PerWatch.acting())

    /** " of <watch>" for a line, "" without one. */
    fun suffix(address: String?): String = of(address)?.let { " of $it" }.orEmpty()
}

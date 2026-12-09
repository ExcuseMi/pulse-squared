package io.github.excusemi.pulsesquared.session

/**
 * How a log line names its watch: "GBX-H5600 (AA:BB:CC:DD:EE:FF)", the address alone while its name is not known, null
 * without an address. Every line of the session, sync, notification, setting, smart alarm and health paths uses it.
 */
object WatchLabel {
    fun of(address: String?): String? {
        val a = address?.uppercase()?.takeIf { it.isNotBlank() } ?: return null
        val name = runCatching { WatchRoles.nameOf(a) }.getOrNull()?.removePrefix("CASIO")?.trim()?.takeIf { it.isNotBlank() }
        return if (name == null) a else "$name ($a)"
    }

    /** The watch the running code works for ([io.github.excusemi.pulsesquared.watch.PerWatch.acting]); null outside one watch's work. */
    fun acting(): String? = of(io.github.excusemi.pulsesquared.watch.PerWatch.acting())

    /** " of <watch>" for a line, "" without one. */
    fun suffix(address: String?): String = of(address)?.let { " of $it" }.orEmpty()
}

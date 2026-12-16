package io.github.excusemi.pulsesquared.watch

/**
 * The stored watch list ("DeviceAddresses": addresses joined by commas). One entry per watch however its address was
 * written: "aa:bb:..." and "AA:BB:..." (or with spaces around) are the same watch, kept once, in upper case as Android
 * gives addresses. Pure.
 */
object DeviceAddressList {
    const val KEY = "DeviceAddresses"

    /** The entries of [raw], each address once (the first spelling's place), upper case. */
    fun parse(raw: String?): List<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy(::norm).map { it.uppercase() }

    /** [raw] with [address] added unless it is there in any spelling; null when nothing changes. */
    fun add(raw: String?, address: String): String? {
        if (address.isBlank()) return null
        val list = parse(raw)
        if (list.any { same(it, address) }) return join(list).takeIf { it != raw }
        return join(list + address.trim().uppercase())
    }

    /** [raw] without [address] in any spelling; null when it was not there. */
    fun remove(raw: String?, address: String): String? {
        val entries = raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (entries.none { same(it, address) }) return null
        return join(parse(raw).filterNot { same(it, address) })
    }

    /** The entries of [raw] that repeat an earlier one (another spelling of the same address) or are not addresses. */
    fun duplicates(raw: String?): List<String> {
        val seen = HashSet<String>()
        return raw.orEmpty().split(',').filter { e -> val n = norm(e); n.isEmpty() || !seen.add(n) }.map { it.ifBlank { "(empty)" } }
    }

    fun join(list: List<String>) = list.joinToString(",")

    fun same(a: String, b: String) = norm(a) == norm(b)

    private fun norm(address: String) = address.filter { it.isLetterOrDigit() }.uppercase()
}

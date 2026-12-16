package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.delay

/**
 * The safety net after a restart: a kept watch normally comes back by Android's presence event; one that is still not
 * linked [AFTER_MS] after the boot is connected once by the app (as after an update). [admits] says no during an
 * update's install ([LinksBeforeInstall]). There is no night rule for the link itself: the quiet night holds the reads
 * and writes, not the connect. Android-free.
 */
object BootReconnect {
    const val AFTER_MS = 30_000L

    /**
     * After [AFTER_MS]: each watch of [kept] that [admits] and that is not [linked] is logged and [connect]ed once.
     * Returns the addresses it connected.
     */
    suspend fun check(
        kept: Collection<String>,
        nameOf: (String) -> String,
        admits: (name: String, address: String) -> Boolean,
        linked: (String) -> Boolean,
        connect: (String) -> Unit,
        log: (String) -> Unit,
        wait: suspend (Long) -> Unit = { delay(it) },
    ): List<String> {
        wait(AFTER_MS)
        return kept.filter { address ->
            val name = nameOf(address).ifBlank { address }
            if (!admits(name, address) || linked(address)) return@filter false
            log(line(name, address))
            connect(address)
            true
        }
    }

    fun line(name: String, address: String): String =
        "Boot: $name ($address) not linked ${AFTER_MS / 1000} s after the restart: the app connects it"
}

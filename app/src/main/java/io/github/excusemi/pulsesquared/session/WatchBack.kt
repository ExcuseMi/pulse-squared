package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Back to the watch shown before (several watches): the main screens tell each change of the shown watch ([shown]);
 * Back on a tab's root then opens the one before, one level only (a second Back does not bounce to the other again).
 */
object WatchBack {
    private val _previous = MutableStateFlow<String?>(null)
    /** The watch to go back to, null when there is none. */
    val previous: StateFlow<String?> = _previous

    private var current: String? = null
    private var returning: String? = null

    /** The main screens now show [address]. */
    @Synchronized fun shown(address: String?) {
        val a = address?.uppercase()?.takeIf { it.isNotBlank() } ?: return
        val before = current
        current = a
        if (before == null || OpenOnConnect.sameAddress(before, a)) return
        if (OpenOnConnect.sameAddress(returning, a)) { returning = null; return }
        returning = null
        _previous.value = before
    }

    /** Back was pressed: the watch to open, and none after it. */
    @Synchronized fun back(): String? {
        val p = _previous.value ?: return null
        _previous.value = null
        returning = p
        return p
    }

    /** A removed watch is never gone back to. */
    @Synchronized fun removed(address: String) {
        if (OpenOnConnect.sameAddress(_previous.value, address)) _previous.value = null
    }

    @Synchronized fun reset() { _previous.value = null; current = null; returning = null }
}

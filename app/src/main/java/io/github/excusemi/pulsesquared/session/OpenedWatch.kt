package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The watch whose screens are open (a tap on its card on the Devices page), null on the Devices page. App-level, like
 * the watch list: its screens stay on its stored data whatever the connection does, until the chip goes back.
 */
object OpenedWatch {
    private val _address = MutableStateFlow<String?>(null)
    val address: StateFlow<String?> = _address

    /** Told of every change (the session manager moves the focus with several watches). */
    @Volatile var listener: (() -> Unit)? = null

    /** Whether a watch's screens may open (a supported model); the app sets it at its start. */
    @Volatile var supported: (String) -> Boolean = { true }

    /** The watch opened instead of one that is not supported (another paired, supported one); null: none. */
    @Volatile var fallback: () -> String? = { null }

    /** The watch opened last, kept over a restart: [remember] stores it, [last] reads it; the app sets both. */
    /** Its key in the app's store. */
    const val KEY_LAST = "opened_watch_last"

    @Volatile var remember: (String) -> Unit = {}
    @Volatile var last: () -> String? = { null }

    /** The paired watches' addresses; the app sets it. */
    @Volatile var paired: () -> List<String> = { emptyList() }

    /**
     * Opens [address]'s screens; a watch that is not supported opens the [fallback] instead, or nothing. Only a
     * person's own open ([byPerson]: a tap on its card, a pairing) is kept as the watch opened [last]; a sync watch's
     * held visit and the app's own opens are not.
     */
    fun open(address: String, byPerson: Boolean = false) {
        _address.value = if (supported(address.uppercase())) address.uppercase() else fallback()?.uppercase()
        if (byPerson) {
            startPin = null
            _address.value?.let { a -> runCatching { remember(a) } }
        }
        listener?.invoke()
    }

    /**
     * The watch [openAtStart] opened, until the screen state takes it as its own auto-open ([takeStartPin]): released
     * only once the person connects another watch and this one is not connected.
     */
    @Volatile private var startPin: String? = null

    /** The watch [openAtStart] opened while [opened] still shows it, once; null otherwise. */
    fun takeStartPin(opened: String?): String? {
        val pin = startPin ?: return null
        startPin = null
        return pin.takeIf { OpenOnConnect.sameAddress(opened, it) }
    }

    /**
     * The app shown at its start with no watch opened: the watch opened last opens (one paired watch: that one), not
     * the watch list; on its stored data while it connects or is away, whichever other watch is connected already or
     * connects first. Several watches and none opened before: the list. It is the app's own open: let go only when
     * the person connects another watch while it is away.
     */
    fun openAtStart() {
        if (_address.value != null) return
        val pick = runCatching { startPick(last(), paired(), supported) }.getOrNull() ?: return
        open(pick)
        startPin = _address.value
    }

    /** The watch [openAtStart] opens: [last] while it is still paired and supported, else the only supported one. Pure. */
    fun startPick(last: String?, paired: List<String>, supported: (String) -> Boolean): String? {
        val usable = paired.map { it.uppercase() }.filter(supported)
        return last?.uppercase()?.takeIf { it in usable } ?: usable.singleOrNull()
    }

    fun close() {
        startPin = null
        _address.value = null
        listener?.invoke()
    }

    /** A removed watch can no longer be the open one. */
    fun removed(address: String) {
        WatchBack.removed(address)
        if (OpenOnConnect.sameAddress(_address.value, address)) close()
    }
}

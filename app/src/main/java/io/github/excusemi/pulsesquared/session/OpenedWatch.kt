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

    /** Opens [address]'s screens; a watch that is not supported opens the [fallback] instead, or nothing. */
    fun open(address: String) {
        _address.value = if (supported(address.uppercase())) address.uppercase() else fallback()?.uppercase()
        listener?.invoke()
    }

    fun close() {
        _address.value = null
        listener?.invoke()
    }

    /** A removed watch can no longer be the open one. */
    fun removed(address: String) {
        WatchBack.removed(address)
        if (OpenOnConnect.sameAddress(_address.value, address)) close()
    }
}

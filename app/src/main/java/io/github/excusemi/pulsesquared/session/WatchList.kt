package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The watch list (pair, choose, remove) opened from the connected screens. It is app-level, like the Home
 * Assistant screen: the session may reconnect, drop or close while it is open, and the list stays until the
 * person leaves it. While it is open, a watch that appears connects only when the list allows it ([admits]):
 * nothing connects during a pairing; a choice holds no other watch back.
 */
object WatchList {
    private val _open = MutableStateFlow(false)
    val open: StateFlow<Boolean> = _open

    @Volatile private var pairing = false

    fun show() { _open.value = true }

    fun hide() {
        _open.value = false
        pairing = false
    }

    fun pairingStarted() { if (_open.value) pairing = true }

    fun pairingEnded() { pairing = false }

    /** Whether a watch that appeared may connect now: always, except during a pairing from the open list. */
    fun admits(@Suppress("UNUSED_PARAMETER") address: String): Boolean = !(_open.value && pairing)
}


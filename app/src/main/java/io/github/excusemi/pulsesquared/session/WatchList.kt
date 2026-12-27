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

    /**
     * How often the list was left for a watch's screens on purpose (a card, a visit, the widget): the screens under it
     * then start anew, on Today. Back ([back]) returns to them as they were.
     */
    @Volatile var leftForAWatch = 0
        private set

    /** Back from the list. */
    fun back() {
        _open.value = false
        pairing = false
    }

    fun hide() {
        if (_open.value) leftForAWatch++
        _open.value = false
        pairing = false
    }

    fun pairingStarted() { if (_open.value) pairing = true }

    fun pairingEnded() { pairing = false }

    /** Whether a watch that appeared may connect now: always, except during a pairing from the open list. */
    fun admits(@Suppress("UNUSED_PARAMETER") address: String): Boolean = !(_open.value && pairing)
}


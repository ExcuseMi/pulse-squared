package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.takeWhile

/**
 * The watch's disconnected and connected events of a Ready session whose link drops and comes back (an
 * always-connected watch keeps its session across link drops). A short drop says nothing: the watch is gone only when
 * the app shows the Watch disconnected bar ([LinkState.LOST], after [Session.RECONNECT_WINDOW_MS]), or when it comes
 * back only after that window while the phone slept ([SessionState.lost]); it is connected again once, when it is back.
 * [emit] gets false with when it went ([SessionState.lostAt]), true with null when back.
 */
class LinkEvents(private val emit: (connected: Boolean, at: Long?) -> Unit) {
    /** True while the watch is gone and its disconnected event was sent. */
    @Volatile var gone = false
        private set

    private var seen = 0

    fun on(s: SessionState) {
        if (s.lost > seen) {
            seen = s.lost
            if (!gone) {
                gone = true
                emit(false, s.lostAt)
            }
        }
        if (s.link == LinkState.UP && gone) {
            gone = false
            emit(true, null)
        }
    }

    /** Follows [state] until the session closes. */
    suspend fun follow(state: StateFlow<SessionState>) {
        state.takeWhile { it.phase !is SessionPhase.Closed }.collect { on(it) }
    }
}

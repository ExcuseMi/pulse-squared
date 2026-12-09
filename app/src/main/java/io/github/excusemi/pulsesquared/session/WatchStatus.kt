package io.github.excusemi.pulsesquared.session

/** The status a watch card shows, live from the session. */
enum class WatchStatus {
    /** Connected now. */
    CONNECTED,
    /** Keep connected in background is on, but the watch is not here now: its next reconnect is admitted. */
    WAITING,
    NOT_CONNECTED;

    companion object {
        /** [keepsConnected]: the watch has "Keep connected in background" ([KeepConnected.holds]). */
        /** [sync]: a watch that connects when it asks (several watches): away it is never waited for, only "seen". */
        fun of(address: String, session: SessionState, keepsConnected: Boolean, sync: Boolean = false): WatchStatus = when {
            session.phase is SessionPhase.Ready && session.link == LinkState.UP &&
                OpenOnConnect.sameAddress(session.watch.address, address) -> CONNECTED
            sync -> NOT_CONNECTED
            keepsConnected -> WAITING
            else -> NOT_CONNECTED
        }
    }
}

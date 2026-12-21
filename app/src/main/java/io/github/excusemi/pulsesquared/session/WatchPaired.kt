package io.github.excusemi.pulsesquared.session

/**
 * Whether a watch may have a link and a session: associated with the app (Android's companion association).
 * emu479b: a watch removed (or its bond refused) got a session again 20 s later from a connect retry that started
 * before. Android-free: the app installs [state] at its start ([io.github.excusemi.pulsesquared.pairing.PairedState]).
 */
object WatchPaired {
    enum class State { PAIRED, BONDING, NOT_BONDED, NOT_ASSOCIATED, UNKNOWN }

    /** The state of an address (upper case); a test gives its own. [State.UNKNOWN] refuses nothing. */
    @Volatile var state: (String) -> State = { State.UNKNOWN }

    fun of(address: String): State = runCatching { state(address.uppercase()) }.getOrDefault(State.UNKNOWN)

    /**
     * Why a session of [address] is refused, or null when it is not: only a watch no longer associated with the app
     * (removed, or its bond refused and its association undone). The bond is not asked for: the library ran unbonded
     * links before Android 14, and an associated watch that is not bonded must still connect.
     */
    fun refusal(address: String): String? = when (of(address)) {
        State.NOT_ASSOCIATED -> "not associated with the app"
        else -> null
    }
}

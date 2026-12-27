package io.github.excusemi.pulsesquared.ui.devices

import kotlinx.coroutines.delay

/**
 * "Same watch as X?" only joins a new watch that is really paired: bonded and still associated. A new watch whose bond
 * was not made (cancelled, refused, timed out) or that went is never joined, so X keeps its id and its link
 * (emu479: a cancelled pairing's "Replace" removed the connected watch). Android-free.
 */
object RePairGuard {
    enum class Verdict { JOIN, WAIT, REFUSE }

    /** The new watch's state now: its bond was not made or it is not associated: refuse; bonded: join; else wait for the bond. */
    fun verdict(bonded: Boolean, associated: Boolean, bondFailed: Boolean): Verdict = when {
        bondFailed || !associated -> Verdict.REFUSE
        bonded -> Verdict.JOIN
        else -> Verdict.WAIT
    }

    /**
     * Whether a new watch whose bond was not made loses its data: only one the app knew nothing of at its pairing
     * ([io.github.excusemi.pulsesquared.watch.WatchIdentity.unknown]); a removed watch paired again keeps its history.
     */
    fun deletesData(unknownAtPairing: Boolean): Boolean = unknownAtPairing

    /** The question after the watch at [address] went (not bonded or removed): null when it asked about that watch. */
    fun afterGone(ask: DevicesViewModel.RePairAsk?, address: String): DevicesViewModel.RePairAsk? =
        if (ask != null && ask.newAddress.equals(address, ignoreCase = true)) null else ask

    /** The question without the watches connected now ([connected]): null when none is left to ask about. */
    fun withoutConnected(ask: DevicesViewModel.RePairAsk?, connected: Collection<String>): DevicesViewModel.RePairAsk? {
        val left = DevicesModel.notConnected(ask?.candidates ?: return null, connected)
        return when (left.size) { 0 -> null; ask.candidates.size -> ask; else -> ask.copy(candidates = left) }
    }

    /**
     * Waits while [check] says [Verdict.WAIT] (the answer may come before Android's pairing dialog is done), at most
     * [timeoutMs]; still waiting then is a refusal.
     */
    suspend fun await(timeoutMs: Long, stepMs: Long = 500, sleep: suspend (Long) -> Unit = { delay(it) }, check: () -> Verdict): Verdict {
        var waited = 0L
        while (true) {
            val v = check()
            if (v != Verdict.WAIT) return v
            if (waited >= timeoutMs) return Verdict.REFUSE
            sleep(stepMs)
            waited += stepMs
        }
    }

    /** How long an answer waits for the bond: past the page's pairing timeout (60 s) with room for Android's dialog. */
    const val BOND_WAIT_MS = 120_000L
}

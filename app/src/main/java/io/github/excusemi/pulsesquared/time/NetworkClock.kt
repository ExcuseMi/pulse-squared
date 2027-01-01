package io.github.excusemi.pulsesquared.time

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Internet time seen at one instant of the clock that never jumps, with the server that gave it. */
data class NetworkSample(val timeMs: Long, val monotonicMs: Long, val roundTripMs: Long, val server: String)

/**
 * A wall clock backed by time servers: the last answer, carried forward with the clock that never jumps
 * ([monotonicMs], which also counts while the phone sleeps), so setting the phone's clock changes nothing and a sync
 * within [VALID_MS] of the last answer needs no network. Without such an answer it is the phone's clock ([phoneMs]).
 * [query] asks one server and times the exchange on the same [monotonicMs]. An answer more than [FAR_MS] from the
 * phone's clock is refused.
 *
 * Adapted from G-Sync by krax1337 (https://github.com/krax1337/gsync), Apache License 2.0.
 */
class NetworkClock(
    private val monotonicMs: () -> Long,
    private val phoneMs: () -> Long,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val query: suspend (host: String) -> SntpResult,
) {
    /** The time now, with the answer it is carried from ([sample], null: the phone's clock) and that answer's age. */
    data class Reading(val timeMs: Long, val sample: NetworkSample?, val ageMs: Long? = null)

    @Volatile private var latest: NetworkSample? = null

    /** Why the last [refresh] found no time, in plain words; null after one that did. */
    @Volatile var failure: String? = null
        private set

    private val refreshing = Mutex()

    /** The last answer while it is no older than [maxAgeMs]. */
    fun sample(maxAgeMs: Long = VALID_MS): NetworkSample? {
        val now = monotonicMs()
        return latest?.takeIf { now - it.monotonicMs in 0..maxAgeMs }
    }

    /**
     * Asks all [servers] at once and keeps the answer with the shortest round trip (the least room for an uneven
     * path). With an answer no older than [maxAgeMs] nothing is asked. Ends within [timeoutMs] whatever the network
     * does: servers that have not answered by then are left out. Null when no server answered ([failure] says why);
     * an older answer that is still valid stays in use.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun refresh(servers: List<String>, maxAgeMs: Long = 0L, timeoutMs: Long = REFRESH_TIMEOUT_MS): NetworkSample? = refreshing.withLock {
        if (maxAgeMs > 0) sample(maxAgeMs)?.let { return@withLock it }
        // Not children of the caller: a name lookup that hangs cannot be cancelled and must not hold the sync.
        val asked = servers.distinct().map { host -> scope.async { host to query(host) } }
        withTimeoutOrNull(timeoutMs) { asked.joinAll() }
        val answers = asked.filter { it.isCompleted }.mapNotNull { runCatching { it.getCompleted() }.getOrNull() }
        asked.forEach { it.cancel() }
        val given = answers.mapNotNull { (host, r) -> (r as? SntpResult.Ok)?.let { NetworkSample(it.timeMs, it.monotonicMs, it.roundTripMs, host) } }
        // An answer far from the phone's clock is not used: a time server's answer carries no proof of who sent it.
        val (near, far) = given.partition { kotlin.math.abs(it.timeMs + (monotonicMs() - it.monotonicMs) - phoneMs()) <= FAR_MS }
        val best = near.minByOrNull { it.roundTripMs }
        if (best != null) {
            latest = best
            failure = null
        } else {
            failure = far.firstOrNull()?.let { "${it.server}: more than ${FAR_MS / 60_000} minutes from the phone's clock, not used" } ?: answers.firstNotNullOfOrNull { (host, r) -> (r as? SntpResult.Failed)?.let { "$host: ${it.reason}" } }
                ?: "no server answered within ${timeoutMs / 100 / 10.0} s"
        }
        best
    }

    /** The time now: the last valid answer plus the time since, or the phone's clock. */
    fun now(): Reading {
        val monotonic = monotonicMs()
        val s = latest?.takeIf { monotonic - it.monotonicMs in 0..VALID_MS } ?: return Reading(phoneMs(), null)
        return Reading(s.timeMs + (monotonic - s.monotonicMs), s, monotonic - s.monotonicMs)
    }

    companion object {
        /** A phone's oscillator drifts tens of parts per million: half an hour keeps the error under about 50 ms. */
        const val VALID_MS = 30 * 60 * 1000L

        /** An internet time further than this from the phone's clock is refused: 2 minutes. */
        const val FAR_MS = 2 * 60 * 1000L

        /** The longest a refresh takes: a sync waits no longer for the network. */
        const val REFRESH_TIMEOUT_MS = 2_500L
    }
}

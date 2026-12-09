package io.github.excusemi.pulsesquared.sync

import io.github.excusemi.pulsesquared.session.OpenOnConnect
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.WatchLabel
import io.github.excusemi.pulsesquared.utils.AppForeground
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.withIndex

/**
 * A short-link watch held after its visit ([SyncVisits.Kind.HELD]: a long press of its connect button), as the watch's
 * own app stays connected while the person uses it. Per watch: it is let go after [IDLE_MS] without a touch on its
 * pages while the app is in front, when another watch's pages are opened, or after [IDLE_MS] with the app in the
 * background. Only the held watch's own link is ever let go.
 */
object HeldVisits {
    /** As the app's inactivity timeout (InactivityHandler): three minutes. */
    const val IDLE_MS = 3 * 60_000L

    /** The time the touches are stamped with; a test gives its fake clock. */
    @Volatile var clock: () -> Long = System::currentTimeMillis

    /** Each held watch's last touch on its pages (address, upper case). */
    private val touches = ConcurrentHashMap<String, MutableStateFlow<Long>>()

    /** Whether [address] is held now (the app's own inactivity timeout leaves it to its hold). */
    fun holds(address: String?): Boolean = !address.isNullOrBlank() && touches.containsKey(address.uppercase())

    /** A touch on the pages of [address] (the opened watch's); nothing for a watch that is not held. */
    fun touched(address: String?, now: Long = clock()) {
        if (address.isNullOrBlank()) return
        touches[address.uppercase()]?.let { t -> if (now > t.value) t.value = now }
    }

    private data class Now(val touch: Long, val front: Boolean, val since: Long, val other: String?, val up: Boolean)

    /**
     * Holds [address] until it is let go; returns why ([SyncVisits.DROPPED] when its link dropped). [linkUp]: its link
     * is up; [opened]: the watch whose pages are open (only a change after the start counts); [inFront]: the app is
     * in front of the person.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun hold(
        address: String,
        linkUp: Flow<Boolean>,
        opened: StateFlow<String?> = OpenedWatch.address,
        inFront: StateFlow<Boolean> = AppForeground.inFront,
        now: () -> Long = clock,
    ): String {
        val a = address.uppercase()
        val start = now()
        val touch = MutableStateFlow(start)
        touches[a] = touch
        try {
            val front = inFront.map { it to now() }
            // Only a watch opened after the hold started lets it go: the one shown before (in the background) does not.
            val other = opened.withIndex().map { (i, o) -> o?.takeIf { i > 0 && !OpenOnConnect.sameAddress(it, a) } }
            return combine(touch, front, other, linkUp.distinctUntilChanged()) { t, (f, since), o, up -> Now(t, f, maxOf(since, start), o, up) }
                .transformLatest { s ->
                    when {
                        !s.up -> emit(SyncVisits.DROPPED)
                        s.other != null -> emit("${WatchLabel.of(s.other)}'s pages were opened")
                        s.front -> {
                            delay((maxOf(s.touch, s.since) + IDLE_MS - now()).coerceAtLeast(0))
                            emit("${IDLE_MS / 60_000} min without a touch on its pages")
                        }
                        else -> {
                            delay((s.since + IDLE_MS - now()).coerceAtLeast(0))
                            emit("the app was in the background for ${IDLE_MS / 60_000} min")
                        }
                    }
                }
                .first()
        } finally {
            touches.remove(a, touch)
        }
    }

    internal fun resetForTest() {
        touches.clear()
        clock = System::currentTimeMillis
    }
}

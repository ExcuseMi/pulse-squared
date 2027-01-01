package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.currentStateAsState
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.ui.watchhealth.LinkWait
import io.github.excusemi.pulsesquared.ui.watchhealth.TideViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * A page's own read of the watch (its first read at open, a refresh, a reread) waits for the watch's setup of the link
 * ([SessionState.readsReady]), as the category reads do: while the watch is on its way back or sets up its link the read
 * waits ([LinkWait], [TideViewModel.awaitLink]); it never goes out in front of the setup (emu477: the Watch sound page
 * opened during a reconnect sent 42, 15 and 16 before the setup). Gone or not connected: the read goes as before. The
 * wait gives up when no page of the view model is on screen any more ([shown]), when the wait runs out or when the
 * watch is judged gone; the read it gave up then runs once, when the watch is ready and a page of it shows.
 * Background work (time sync, alarm check, night window, routines, wake-up) never goes through this.
 *
 * [state]: the session of the watch the page reads (null: none, the read goes at once); [scope]: the view model's, for
 * the read given up.
 */
class PageReads(private val scope: CoroutineScope, private val state: () -> StateFlow<SessionState>?) {
    /** How many pages of the view model are on screen; null until one said so (the page that opens it shows). */
    private val pages = MutableStateFlow<Int?>(null)

    /** The read that gave up or was kept back, with what it waits for: run once that is true and a page shows. */
    private val missed = MutableStateFlow<Pair<() -> Unit, Flow<Boolean>>?>(null)

    /** Whether a page of the view model is on screen (true until a page said otherwise). */
    val onScreen: Flow<Boolean> = pages.map { it == null || it > 0 }

    init {
        scope.launch {
            missed.collectLatest { m ->
                if (m == null) return@collectLatest
                combine(m.second, onScreen) { ok, v -> ok && v }.first { it }
                // One run: a page that rereads on the watch's return by itself skips it while its read runs.
                if (missed.compareAndSet(m, null)) m.first()
            }
        }
    }

    /**
     * Waits until the page may read: true at once when the watch is set up, gone or not connected; after the wait when
     * it was on its way back or setting up its link; false when the wait gave up (no page on screen, the watch did not
     * come in time, or it went away). Given up: [retry] runs once the watch is ready and a page shows.
     */
    suspend fun ready(retry: (() -> Unit)? = null): Boolean {
        val s = state() ?: return true
        val first = LinkWait.of(s.value)
        if (!TideViewModel.waits(first)) return true
        val ok = TideViewModel.awaitLink(s.map(LinkWait::of), onScreen)
        if (!ok) {
            // emu479b: a page stood on "Reading from the watch" for minutes; the line says what the wait saw.
            io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
                gaveUpLine(first, LinkWait.of(s.value), onScreen.first(), retry != null))
            if (retry != null) missed.value = retry to s.map { it.readsReady }
        }
        return ok
    }

    /**
     * The page's read was kept back by its busy watch ([io.github.excusemi.pulsesquared.ui.watchhealth.ReadKeptBack]):
     * [retry] runs once the watch with the address [address] is [free], its link set up, and a page shows.
     */
    fun whenFree(address: String, free: (String) -> Flow<Boolean> = io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared::free, retry: () -> Unit) {
        if (address.isBlank()) return
        val ready = state()?.map { it.readsReady } ?: kotlinx.coroutines.flow.flowOf(true)
        missed.value = retry to combine(ready, free(address)) { r, f -> r && f }
    }

    /** A page of the view model came on screen ([on]) or left it ([WhileShown]). */
    fun shown(on: Boolean) {
        pages.update { ((it ?: 0) + if (on) 1 else -1).coerceAtLeast(0) }
    }

    companion object {
        /** The App log line of a page read that gave up its wait for the watch. Pure. */
        internal fun gaveUpLine(first: LinkWait, last: LinkWait, shown: Boolean, retries: Boolean): String =
            "Page read: gave up waiting for the watch (${first.name.lowercase()} at the start, ${last.name.lowercase()} at the end" +
                (if (shown) "" else ", no page on screen") + "); the page shows it as not read" +
                (if (retries) ", it reads once the watch is ready" else "")

        /** The app's session state; none (a test without the app's graph): every read goes at once. */
        fun of(context: android.content.Context, scope: CoroutineScope): PageReads = PageReads(scope) {
            runCatching { context.appEntry().sessions().sessionState }.getOrNull()
        }

        /** The given session manager's state. */
        fun of(sessions: io.github.excusemi.pulsesquared.session.SessionManager, scope: CoroutineScope): PageReads = PageReads(scope) { sessions.sessionState }
    }
}

/** Tells [reads] while this page is on screen (at least STARTED): a page read that waits for the watch gives up when none is. */
@Composable
fun WhileShown(reads: PageReads) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateAsState()
    val visible = state.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    androidx.compose.runtime.DisposableEffect(reads, visible) {
        if (visible) reads.shown(true)
        onDispose { if (visible) reads.shown(false) }
    }
}

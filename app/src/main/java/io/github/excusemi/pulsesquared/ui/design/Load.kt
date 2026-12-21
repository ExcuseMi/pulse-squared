package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.Sw

/**
 * Where the first read of a screen (or of one part of it) is. Only [Ready] shows values: before that the screen
 * shows a [LoadLine] in their place, never a default, a zero or "--" that looks like data. A read over values
 * already shown stays [Ready]; the top bar's refresh indicator turns for it.
 */
enum class Load {
    Ready, Reading, NotConnected, Failed;

    companion object {
        /**
         * [hasData]: something real was read (or kept from an earlier read). [reading]: a read, or the connection it
         * waits for, runs now. [connected]: the watch can answer. Reading wins over not connected: while the header says
         * the app reads or connects, the page never says the watch is not connected.
         */
        fun of(hasData: Boolean, reading: Boolean, connected: Boolean = true): Load = when {
            hasData -> Ready
            reading -> Reading
            !connected -> NotConnected
            else -> Failed
        }
    }
}

/** True while the opened watch is connected and ready. The tabs provide it; a preview or a test counts as connected. */
val LocalWatchConnected = androidx.compose.runtime.compositionLocalOf { true }

/**
 * True while a page may read from the opened watch: connected and the watch's setup of the link done
 * ([io.github.excusemi.pulsesquared.session.SessionState.readsReady]). The tabs provide it; a preview or a test counts as ready.
 */
val LocalWatchReadsReady = androidx.compose.runtime.compositionLocalOf { true }

/**
 * One read for one return of the watch: a read of the page that started while the watch was away (it waited for the
 * watch) and still runs when the watch is back serves that return, so its end reads nothing more. A read or a write that
 * ran before the watch left (it may have gone out before the drop) does not: its end reads again.
 */
internal class AwayRead {
    private var lastBusy: Boolean? = null
    private var startedAway = false
    private var served = false

    /** Notes the page's work; true when the work that runs now started while the watch was away and the watch is back. */
    fun serves(connected: Boolean, busy: Boolean): Boolean {
        val before = lastBusy
        lastBusy = busy
        if (!busy) { startedAway = false; served = false; return false }
        // Away again after it served a return: it serves no second return (it may have run before this drop).
        if (served && !connected) { startedAway = false; served = false }
        // Started now (not running at the last look; unknown at the first) while the watch is away.
        if (before == false && !connected) startedAway = true
        if (startedAway && connected) served = true
        return startedAway && connected
    }
}

/**
 * When a watch setting page reads again after its watch comes back: only once the page has seen the watch away, only
 * while the page is on screen, and only when it shows no values (never read, or the last read failed). Values shown
 * stay: the link's short gap after each transfer is no reason to read everything again. A return while the page is
 * hidden, or while its own read or write runs, waits until it shows or is done.
 */
class ReconnectRead(private val awayState: androidx.compose.runtime.MutableState<Boolean> = androidx.compose.runtime.mutableStateOf(false)) {
    private var away by awayState
    private val awayRead = AwayRead()

    /** The connection, the page's visibility, its values or its work changed: true when the page should read now. */
    fun step(connected: Boolean, visible: Boolean, needsRead: Boolean = true, busy: Boolean = false): Boolean {
        // A read that waited for the watch while it was away serves its return ([AwayRead]).
        if (awayRead.serves(connected, busy)) { away = false; return false }
        if (!connected) { away = true; return false }
        if (!away || !visible || busy) return false
        away = false
        return needsRead
    }
}

/**
 * Calls [onReconnect] when the opened watch connects again while this page is on screen (at least STARTED) and the
 * page has no values ([needsRead]): the page then reads in place of its "no answer". [busy]: the page's own read or
 * write runs; the reread waits for its end. [reads]: the view model's [PageReads], told while the page shows. A page not on screen never reads (quiet night: a read only for a page the
 * person looks at).
 */
@Composable
fun RereadOnReconnect(needsRead: Boolean, busy: Boolean, onReconnect: () -> Unit, reads: PageReads) {
    // The page's own reads wait for the watch's setup while it shows, and give up when it does not ([PageReads]).
    WhileShown(reads)
    RereadOnReconnect(needsRead, busy, onReconnect)
}

/** [RereadOnReconnect] for a page whose view model has no [PageReads]. */
@Composable
fun RereadOnReconnect(needsRead: Boolean, busy: Boolean, onReconnect: () -> Unit) {
    // Back once the watch's setup of the link is done: the reread never goes in front of the setup.
    val connected = LocalWatchConnected.current && LocalWatchReadsReady.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateAsState()
    val visible = state.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    val read by androidx.compose.runtime.rememberUpdatedState(onReconnect)
    // Kept with the page's saved state: a page left in the back stack (its composition gone) that saw the watch away
    // still reads when it shows again.
    val away = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val gate = androidx.compose.runtime.remember(away) { ReconnectRead(away) }
    androidx.compose.runtime.LaunchedEffect(connected, visible, needsRead, busy) { if (gate.step(connected, visible, needsRead, busy)) read() }
}

/**
 * When a view model that outlives its page (a settings category, kept while the page is in the back stack or behind
 * Home) reads again: never while no page of it is on screen ([WhileShown]). A return of the watch while a page shows
 * reads only when [needsRead] says it shows no values (or its last read failed); the link's short gap after each
 * transfer reads nothing. A return the page missed while hidden reads once when it shows again, so a value changed on
 * the watch meanwhile comes in. A read asked for ([ask], the queue wrote or dropped a change) waits until a page shows
 * and the watch is there. Each waits for the page's own read or write ([busy]) to end.
 */
class ShownGate {
    private var away = false
    private var missed = false
    private val awayRead = AwayRead()

    /** The connection, the visibility, the values, the work or an asked read changed: true when the page reads now. */
    fun step(connected: Boolean, visible: Boolean, needsRead: Boolean, busy: Boolean = false, asked: Boolean = false): Boolean {
        // A read that waited for the watch while it was away serves its return ([AwayRead]): one return, one read.
        if (awayRead.serves(connected, busy)) { away = false; missed = false; return false }
        if (!connected) { away = true; return false }
        if (!visible) {
            if (away) { missed = true; away = false }
            return false
        }
        if (busy) return false
        val read = (away && needsRead) || missed || asked
        away = false
        missed = false
        return read
    }
}

/** [ShownGate] over the view model's flows; the pages tell it while they are on screen ([WhileShown]). */
class ShownReread(
    scope: kotlinx.coroutines.CoroutineScope,
    connected: kotlinx.coroutines.flow.Flow<Boolean>,
    needsRead: kotlinx.coroutines.flow.Flow<Boolean>,
    busy: kotlinx.coroutines.flow.Flow<Boolean>,
    read: () -> Unit,
) {
    private val shown = kotlinx.coroutines.flow.MutableStateFlow(0)
    private val asked = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val gate = ShownGate()

    init {
        scope.launch {
            kotlinx.coroutines.flow.combine(
                connected.distinctUntilChanged(), shown.map { it > 0 }.distinctUntilChanged(), needsRead.distinctUntilChanged(), busy.distinctUntilChanged(), asked,
            ) { c, v, n, b, a -> gate.step(c, v, n, b, a) }.collect { if (it) { asked.value = false; read() } }
        }
    }

    /** Whether a page of the view model is on screen now: a read that waits for the watch gives up when none is. */
    val onScreen: kotlinx.coroutines.flow.StateFlow<Boolean> = shown.map { it > 0 }
        .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, false)

    /** One page that shows the view model's values came on screen ([on]) or left it. */
    fun shown(on: Boolean) { shown.update { (it + if (on) 1 else -1).coerceAtLeast(0) } }

    /** A read wanted (a queued change was written or dropped): now while a page shows, else when one does. */
    fun ask() { asked.value = true }
}

/** Tells [reread] while this page is on screen (at least STARTED): the watch's return reads only then. */
@Composable
fun WhileShown(reread: ShownReread) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateAsState()
    val visible = state.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    androidx.compose.runtime.DisposableEffect(reread, visible) {
        if (visible) reread.shown(true)
        onDispose { if (visible) reread.shown(false) }
    }
}

/** [Load.of] with the watch connection of the tabs ([LocalWatchConnected]). */
@Composable
fun watchLoad(hasData: Boolean, reading: Boolean): Load = Load.of(hasData, reading, LocalWatchConnected.current)

/**
 * The one line every screen shows in place of its values while there are none: a small turning ring and
 * "Reading from the watch…", or that the watch is not connected, or that the read failed (with "Try again" where
 * [onRetry] is given). Nothing when [load] is ready. The screens pass their own words where they have better ones
 * ("Connect the watch to read the alarms.").
 */
@Composable
fun LoadLine(
    load: Load,
    modifier: Modifier = Modifier,
    reading: String = stringResource(R.string.load_reading),
    notConnected: String = stringResource(R.string.load_not_connected),
    failed: String = stringResource(R.string.load_failed),
    onRetry: (() -> Unit)? = null,
) {
    if (load == Load.Ready) return
    SwCard(modifier.testTag(loadTag(load))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            when (load) {
                Load.Reading -> CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp)
                Load.NotConnected -> Icon(Icons.Filled.BluetoothDisabled, contentDescription = null, tint = muted, modifier = Modifier.size(18.dp))
                else -> Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                when (load) { Load.Reading -> reading; Load.NotConnected -> notConnected; else -> failed },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (load == Load.Failed && onRetry != null) LabelAction(stringResource(R.string.load_try_again), onRetry)
        }
    }
}

/** The test tag of a [LoadLine]: "load-reading", "load-not-connected", "load-failed". */
fun loadTag(load: Load): String = when (load) {
    Load.Reading -> "load-reading"
    Load.NotConnected -> "load-not-connected"
    Load.Failed -> "load-failed"
    Load.Ready -> "load-ready"
}

/** Values read from storage (the history, the workouts): "Loading…" until the first answer. */
@Composable
fun StoredLoadLine(loading: Boolean, modifier: Modifier = Modifier) {
    if (loading) LoadLine(Load.Reading, modifier, reading = stringResource(R.string.load_loading))
}

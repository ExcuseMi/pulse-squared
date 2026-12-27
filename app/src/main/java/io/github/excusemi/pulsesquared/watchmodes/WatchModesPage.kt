package io.github.excusemi.pulsesquared.watchmodes

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.watchkept.readAt
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.swCardBorder
import io.github.excusemi.pulsesquared.ui.settings.HomeWidgetRow
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.WatchModesCodec

/** What the Watch widgets page shows of one watch. */
data class WatchModesUi(
    /** The list as the watch has it (read now or kept from the last read); null: never read. */
    val onWatch: List<Int>? = null,
    val readAtMs: Long = 0L,
    /** Every function this watch has shown, in its order: the only ones offered. */
    val seen: List<Int> = emptyList(),
    /** The person's last change while it is being written; null: none. */
    val draft: List<Int>? = null,
    /** The list that waits for the watch in the setting queue; null: none. */
    val waiting: List<Int>? = null,
    /** False after a write the watch did not keep: the page says the list is what it has now. */
    val kept: Boolean = true,
    val checked: Boolean = WatchModes.CHECKED,
    val connected: Boolean = false,
    val reading: Boolean = false,
    val save: SaveState = SaveState.Idle,
    val nowMs: Long = System.currentTimeMillis(),
) {
    /** The functions shown, in order: the person's change, else the waiting list, else the watch's. */
    val shown: List<Int> get() = draft ?: waiting ?: onWatch.orEmpty()

    /** Notifications is on the page, fixed at the top: this watch has it. */
    val notifications: Boolean get() = WatchModes.NOTIFY in WatchModes.fixed(shown, seen.toSet())

    /** The shown functions the person can move and hide, in order. */
    val movable: List<Int> get() = WatchModes.movable(shown)

    /** The functions this watch has shown that are hidden now. */
    val hidden: List<Int> get() = seen.filter { it !in shown && it != WatchModesCodec.TIME && it != WatchModes.NOTIFY }
}

/**
 * Writes lists one at a time, the newest waiting one next: changes made while one is written go to the watch in one
 * write after it, never one per change.
 */
class LatestWrites<T>(scope: CoroutineScope, private val write: suspend (T) -> Unit) {
    private val next = Channel<T>(Channel.CONFLATED)

    init { scope.launch { for (list in next) write(list) } }

    fun offer(value: T) { next.trySend(value) }
}

/** The Watch widgets page of the opened watch: reads its list, writes the whole list through the setting queue on each change. */
@HiltViewModel
class WatchModesViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val access: WatchSettingsAccess,
) : ViewModel() {
    private val _ui = MutableStateFlow(WatchModesUi())
    val ui: StateFlow<WatchModesUi> = _ui.asStateFlow()

    private val queue get() = context.appEntry().catalog().queue

    private val writes = LatestWrites<List<Int>>(viewModelScope) { write(it) }

    private fun key(): String = io.github.excusemi.pulsesquared.session.ScreenWatch.key()

    private fun seen() = WatchModes.Seen(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))

    private fun waiting(): List<Int>? = runCatching { WatchModes.decode(queue.of()[WatchModes.QUEUE_ID]?.value as? String) }.getOrNull()

    /** The kept list and the seen functions of the watch shown. */
    private fun kept() {
        val s = runCatching { seen() }.getOrNull() ?: return
        val last = s.last(key())
        val seen = s.seen(key())
        _ui.update { it.copy(onWatch = last?.first, readAtMs = last?.second ?: 0L, seen = (last?.first.orEmpty() + seen).distinct(), waiting = waiting()) }
    }

    fun open(connected: Boolean) {
        _ui.update { it.copy(connected = connected) }
        kept()
        if (connected) refresh()
        // One collector for the view model's life: open runs again at each reconnect.
        if (follows == null) follows = viewModelScope.launch { runCatching { queue.waiting.collect { _ui.update { u -> u.copy(waiting = waiting()) } } } }
    }

    private var follows: kotlinx.coroutines.Job? = null

    /** The page's reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(context, viewModelScope)

    private var readJob: kotlinx.coroutines.Job? = null

    /**
     * Reads again; nothing new while a read runs (the page's open, its refresh, a read given up earlier): that read is
     * returned. On the watch's way back after its setup of the link, and only while the page shows (else once it does).
     */
    fun refresh(): kotlinx.coroutines.Job = readJob?.takeIf { it.isActive } ?: viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        _ui.update { it.copy(reading = true) }
        if (!reads.ready { refresh() }) { _ui.update { it.copy(reading = false) }; return@launch }
        WatchModes.read(context, access)
        kept()
        _ui.update { it.copy(reading = false, nowMs = System.currentTimeMillis()) }
    }.also { readJob = it; it.start() }

    /** A screen reader's Move up or Move down. */
    fun move(code: Int, by: Int) = change(WatchModes.move(_ui.value.shown, code, by))

    /** A drop: [list] is the whole shown list in its new order. */
    fun reorder(list: List<Int>) = change(list)

    fun show(code: Int, on: Boolean) = change(WatchModes.show(_ui.value.shown, code, on))

    /** The person's change: shown at once, written as one whole list after the write that runs now. */
    private fun change(shown: List<Int>) {
        val now = _ui.value
        val seen = now.seen.toSet()
        val list = WatchModes.checked(shown, seen) ?: return
        if (list == WatchModes.checked(now.shown, seen)) return
        _ui.update { it.copy(draft = list, kept = true) }
        writes.offer(list)
    }

    private suspend fun write(list: List<Int>) {
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
            "Watch widgets: picked ${WatchModesCodec.describe(list)}")
        _ui.update { it.copy(save = SaveState.Saving) }
        val was = _ui.value.onWatch?.let(WatchModes::encode)
        val out = runCatching { queue.changeValue(WatchModes.QUEUE_ID, WatchModes.encode(list), was) }
            .getOrElse { WriteOutcome.Failed(it.message ?: "") }
        kept()
        _ui.update {
            it.copy(
                // A newer change stays shown: it is written next.
                draft = it.draft.takeIf { d -> d != list },
                kept = !(out is WriteOutcome.Failed && out.reason == io.github.excusemi.pulsesquared.watchvalues.SettingReasons.NOT_KEPT),
                nowMs = System.currentTimeMillis(),
                save = when (out) {
                    WriteOutcome.Done -> SaveState.Saved
                    WriteOutcome.Waiting -> SaveState.Idle
                    is WriteOutcome.Failed -> SaveState.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.forRow(out.reason))
                },
            )
        }
    }

    fun cancel() {
        runCatching { queue.cancel(WatchModes.QUEUE_ID) }
        _ui.update { it.copy(waiting = waiting()) }
    }
}

const val WATCH_MODES_TAG = "watch-modes"

@Composable
fun WatchModesScreen(onBack: () -> Unit, onHomeWidget: () -> Unit = {}, vm: WatchModesViewModel = hiltViewModel()) {
    val connected = LocalWatchConnected.current
    io.github.excusemi.pulsesquared.ui.design.WhileShown(vm.reads)
    LaunchedEffect(connected) { vm.open(connected) }
    val ui by vm.ui.collectAsState()
    WatchModesPage(ui, onBack = onBack, onMove = vm::move, onReorder = vm::reorder, onShow = vm::show, onCancel = vm::cancel, onRefresh = vm::refresh,
        onHomeWidget = onHomeWidget)
}

/** The name of the watch function [code] in the reader's language. */
@Composable
fun functionName(code: Int): String = when (code) {
    0x01 -> stringResource(R.string.watchmodes_fn_01)
    0x02 -> stringResource(R.string.watchmodes_fn_02)
    0x03 -> stringResource(R.string.watchmodes_fn_03)
    0x04 -> stringResource(R.string.watchmodes_fn_04)
    0x05 -> stringResource(R.string.watchmodes_fn_05)
    0x06 -> stringResource(R.string.watchmodes_fn_06)
    0x07 -> stringResource(R.string.watchmodes_fn_07)
    0x08 -> stringResource(R.string.watchmodes_fn_08)
    0x09 -> stringResource(R.string.watchmodes_fn_09)
    0x0A -> stringResource(R.string.watchmodes_fn_0a)
    0x0B -> stringResource(R.string.watchmodes_fn_0b)
    0x0C -> stringResource(R.string.watchmodes_fn_0c)
    0x0D -> stringResource(R.string.watchmodes_fn_0d)
    0x0E -> stringResource(R.string.watchmodes_fn_0e)
    0x0F -> stringResource(R.string.watchmodes_fn_0f)
    0x10 -> stringResource(R.string.watchmodes_fn_10)
    0x11 -> stringResource(R.string.watchmodes_fn_11)
    0x12 -> stringResource(R.string.watchmodes_fn_12)
    0x13 -> stringResource(R.string.watchmodes_fn_13)
    else -> stringResource(R.string.watchmodes_fn_other, "%02X".format(code))
}

/**
 * The watch's functions after Time and date (always the main screen, not on the page): Notifications fixed at the top,
 * then the others in the watch's order, each with a handle to drag it and a switch, then the hidden ones. Each drop
 * or switch writes the whole list ([onReorder], [onShow]); a screen reader moves a row with its Move up and Move down
 * actions ([onMove]). Hidden functions have no place on the watch, so only shown ones are ordered.
 */
@Composable
fun WatchModesPage(
    ui: WatchModesUi,
    onBack: () -> Unit = {},
    onMove: (Int, Int) -> Unit = { _, _ -> },
    onReorder: (List<Int>) -> Unit = {},
    onShow: (Int, Boolean) -> Unit = { _, _ -> },
    onCancel: () -> Unit = {},
    onRefresh: () -> Unit = {},
    /** The link to the widget for the phone's home screen: the names are alike. */
    onHomeWidget: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    io.github.excusemi.pulsesquared.ui.design.NextSyncWork(ui.waiting != null && !ui.connected)
    val title = stringResource(R.string.watchmodes_title)
    SwScreen(title, onBack = onBack, refreshing = ui.reading, onRefresh = onRefresh.takeIf { ui.connected },
        save = ui.save, saveLabel = stringResource(R.string.work_saving, stringResource(R.string.watchmodes_list)),
        modifier = Modifier.testTag(WATCH_MODES_TAG)) {
        Text(stringResource(R.string.watchmodes_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ui.onWatch == null && ui.waiting == null) {
            EmptyLine(stringResource(R.string.watchmodes_not_read))
            if (!ui.checked) InfoNote(stringResource(R.string.watchmodes_not_checked), Modifier.testTag("watchmodes-not-checked"))
            GroupCard(rows = listOf { HomeWidgetRow(onHomeWidget) })
            return@SwScreen
        }
        SectionLabel(stringResource(R.string.watchmodes_shown))
        val note = ui.readAtMs.takeIf { it > 0 }?.let { stringResource(R.string.classic_read_at, readAt(it, ui.nowMs)) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.row)) {
            ShownCard(ui, onMove, onReorder, onShow)
            if (note != null) InfoNote(note)
        }
        val hidden = ui.hidden
        if (hidden.isNotEmpty()) {
            SectionLabel(stringResource(R.string.watchmodes_hidden))
            GroupCard(Modifier.testTag("watchmodes-hidden"), note = stringResource(R.string.watchmodes_hidden_note), rows = hidden.map { code ->
                {
                    val name = functionName(code)
                    SwListRow(name, modifier = Modifier.testTag("watchmodes-fn:$code"), trailing = {
                        Switch(checked = false, onCheckedChange = { onShow(code, it) }, modifier = Modifier.semantics { contentDescription = name })
                    })
                }
            })
        }
        // The one status of watch writes: waiting, or when the watch last took a change.
        if (ui.waiting == null) io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ it == WatchModes.QUEUE_ID })
        if (ui.waiting != null && ui.draft == null) {
            androidx.compose.foundation.layout.Box(Modifier.testTag("watchmodes-waits")) {
                io.github.excusemi.pulsesquared.ui.design.WatchWriteStatusLine(io.github.excusemi.pulsesquared.ui.design.WatchWriteState(listOf(stringResource(R.string.watchmodes_title))))
            }
            GroupCard(rows = listOf {
                SwListRow(stringResource(R.string.watchmodes_cancel), icon = Icons.Filled.Close, onClick = onCancel, modifier = Modifier.testTag("watchmodes-cancel"))
            })
        }
        if (!ui.kept) InfoNote(stringResource(R.string.watchmodes_kept), Modifier.testTag("watchmodes-kept"), signal = true)
        if (!ui.checked) InfoNote(stringResource(R.string.watchmodes_not_checked), Modifier.testTag("watchmodes-not-checked"))
        GroupCard(rows = listOf { HomeWidgetRow(onHomeWidget) })
    }
}

/**
 * The shown functions in one card like [GroupCard]: Notifications fixed first, then the movable ones. A row is dragged
 * by its handle, or by a long press anywhere on it; the others slide out of its way and the new order is given to
 * [onReorder] once, on the drop.
 */
@Composable
private fun ShownCard(ui: WatchModesUi, onMove: (Int, Int) -> Unit, onReorder: (List<Int>) -> Unit, onShow: (Int, Boolean) -> Unit) {
    val movable = ui.movable
    val shown = ui.shown
    val drag = remember { RowDrag() }
    val scope = rememberCoroutineScope()
    val latestMovable by rememberUpdatedState(movable)
    val latestShown by rememberUpdatedState(shown)
    val latestReorder by rememberUpdatedState(onReorder)
    val callbacks = remember {
        DragCallbacks(
            start = { code -> drag.start(code, latestMovable) },
            by = { dy -> drag.by(dy) },
            end = { cancel ->
                val code = drag.code
                val from = code?.let { latestMovable.indexOf(it) } ?: -1
                val to = code?.let { drag.order.indexOf(it) } ?: -1
                if (!cancel && code != null && from >= 0 && to >= 0 && from != to) latestReorder(WatchModes.drop(latestShown, from, to))
                else if (cancel) drag.order = latestMovable
                scope.launch { drag.settle() }
            },
        )
    }
    val order = if (drag.code != null) drag.order else movable
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("watchmodes-shown"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = swCardBorder(),
    ) { Box { Column {
        if (ui.notifications) {
            SwListRow(functionName(WatchModes.NOTIFY), subtitle = stringResource(R.string.watchmodes_fixed),
                modifier = Modifier.testTag("watchmodes-fn:${WatchModes.NOTIFY}"))
        }
        order.forEachIndexed { i, code ->
            key(code) {
                val first = i == 0 && !ui.notifications
                MovableRow(code, first, index = i, count = order.size, drag, callbacks, onMove, onShow)
            }
        }
    }
        if (ui.reading) io.github.excusemi.pulsesquared.ui.design.CardReadingLine()
    } }
}

/** The drag of one row: which one, how far from its place, and the order it makes. */
@Stable
private class RowDrag {
    var code by mutableStateOf<Int?>(null)
    var order by mutableStateOf(emptyList<Int>())
    var offset by mutableFloatStateOf(0f)
    val heights = mutableStateMapOf<Int, Int>()

    private var drags = 0

    fun start(code: Int, movable: List<Int>) {
        drags++
        offset = 0f
        this.code = code
        order = movable
    }

    /** The row moved by [dy]: past half a neighbour it takes that neighbour's place. */
    fun by(dy: Float) {
        val code = code ?: return
        var off = offset + dy
        var list = order
        while (true) {
            val i = list.indexOf(code)
            val next = list.getOrNull(if (off > 0) i + 1 else i - 1) ?: break
            val h = heights[next] ?: break
            if (kotlin.math.abs(off) < h / 2f) break
            list = list.toMutableList().also { it.add(if (off > 0) i + 1 else i - 1, it.removeAt(i)) }
            off += if (off > 0) -h else h
        }
        order = list
        offset = off
    }

    /** The dropped row slides into its place. */
    suspend fun settle() {
        val drag = drags
        animate(offset, 0f) { v, _ -> if (drag == drags) offset = v }
        if (drag == drags) code = null
    }
}

private class DragCallbacks(val start: (Int) -> Unit, val by: (Float) -> Unit, val end: (cancel: Boolean) -> Unit)

/** One movable function: a handle, its name and a switch; screen readers get Move up and Move down. */
@Composable
private fun MovableRow(code: Int, first: Boolean, index: Int, count: Int, drag: RowDrag, callbacks: DragCallbacks, onMove: (Int, Int) -> Unit, onShow: (Int, Boolean) -> Unit) {
    val name = functionName(code)
    val dragged = drag.code == code
    val up = stringResource(R.string.watchmodes_move_up)
    val down = stringResource(R.string.watchmodes_move_down)
    val actions = buildList {
        if (index > 0) add(CustomAccessibilityAction(up) { onMove(code, -1); true })
        if (index < count - 1) add(CustomAccessibilityAction(down) { onMove(code, 1); true })
    }
    val gestures: suspend PointerInputScope.(Boolean) -> Unit = { long ->
        val onStart: (Offset) -> Unit = { callbacks.start(code) }
        val onEnd = { callbacks.end(false) }
        val onCancel = { callbacks.end(true) }
        val onDrag: (PointerInputChange, Offset) -> Unit = { change, amount -> change.consume(); callbacks.by(amount.y) }
        if (long) detectDragGesturesAfterLongPress(onDragStart = onStart, onDragEnd = onEnd, onDragCancel = onCancel, onDrag = onDrag)
        else detectDragGestures(onDragStart = onStart, onDragEnd = onEnd, onDragCancel = onCancel, onDrag = onDrag)
    }
    Column(
        Modifier
            .onSizeChanged { drag.heights[code] = it.height }
            .then(if (dragged) Modifier else Modifier.slideOnMove())
            .zIndex(if (dragged) 1f else 0f)
            .graphicsLayer { if (dragged) { translationY = drag.offset; shadowElevation = 6.dp.toPx() } }
            .background(if (dragged) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .pointerInput(code) { gestures(true) }
            .semantics { customActions = actions }
            .testTag("watchmodes-fn:$code"),
    ) {
        if (!first && !dragged) Box(Modifier.fillMaxWidth().padding(horizontal = Space.inner).height(1.dp).background(MaterialTheme.colorScheme.outline))
        else Spacer(Modifier.height(1.dp))
        SwListRow(name, leading = {
            Icon(Icons.Filled.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp).pointerInput(code) { gestures(false) }.padding(6.dp).testTag("watchmodes-handle:$code"))
        }, trailing = {
            Switch(checked = true, onCheckedChange = { onShow(code, it) }, modifier = Modifier.semantics { contentDescription = name })
        })
    }
}

/** A row that slides from where it was to where the list puts it now (the others while one is dragged). */
private fun Modifier.slideOnMove(): Modifier = composed {
    val scope = rememberCoroutineScope()
    var placed by remember { mutableStateOf<IntOffset?>(null) }
    val slide = remember { Animatable(IntOffset.Zero, IntOffset.VectorConverter) }
    onPlaced { coords ->
        val now = coords.positionInParent().round()
        val before = placed
        placed = now
        if (before != null && before != now) scope.launch {
            slide.snapTo(slide.value + before - now)
            slide.animateTo(IntOffset.Zero)
        }
    }.offset { slide.value }
}

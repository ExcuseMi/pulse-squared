package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.swCardBorder
import kotlinx.coroutines.launch

/** Where a drop puts the item at [from] when it is dragged to [to]: the list after it. Pure. */
object Reorder {
    fun <T> moved(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        return list.toMutableList().also { it.add(to, it.removeAt(from)) }
    }
}

/** A handle on a row of [ReorderCard]: the row is dragged by it. */
fun reorderHandleTag(key: String) = "reorder-handle:$key"

/**
 * One card like [io.github.excusemi.pulsesquared.ui.design.GroupCard] whose middle rows ([keys]) are put in order by
 * dragging the handle at their end: the others slide out of the way, [onReorder] gets (from, to) once, on the drop.
 * Screen readers get Move up and Move down. [above] and [below] are fixed rows of the same card.
 */
@Composable
fun ReorderCard(
    keys: List<String>,
    onReorder: (from: Int, to: Int) -> Unit,
    modifier: Modifier = Modifier,
    above: List<@Composable () -> Unit> = emptyList(),
    below: List<@Composable () -> Unit> = emptyList(),
    row: @Composable (key: String, index: Int, handle: @Composable () -> Unit) -> Unit,
) {
    val drag = remember { KeyDrag() }
    val scope = rememberCoroutineScope()
    val latestKeys by rememberUpdatedState(keys)
    val latestReorder by rememberUpdatedState(onReorder)
    val order = if (drag.key != null) drag.order else keys
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = swCardBorder(),
    ) {
        Column {
            var first = true
            above.forEach { r -> if (!first) Line(); first = false; r() }
            order.forEachIndexed { i, k ->
                key(k) {
                    val dragged = drag.key == k
                    val up = stringResource(R.string.button_up)
                    val down = stringResource(R.string.button_down)
                    val actions = buildList {
                        if (i > 0) add(CustomAccessibilityAction(up) { latestReorder(i, i - 1); true })
                        if (i < order.lastIndex) add(CustomAccessibilityAction(down) { latestReorder(i, i + 1); true })
                    }
                    val showLine = !(first && i == 0)
                    Column(
                        Modifier
                            .onSizeChanged { drag.heights[k] = it.height }
                            .then(if (dragged) Modifier else Modifier.slideOnMove())
                            .zIndex(if (dragged) 1f else 0f)
                            .graphicsLayer { if (dragged) { translationY = drag.offset; shadowElevation = 6.dp.toPx() } }
                            .background(if (dragged) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                            .semantics { customActions = actions },
                    ) {
                        if (showLine && !dragged) Line() else if (showLine) Spacer(Modifier.height(1.dp))
                        row(k, i) {
                            Icon(Icons.Filled.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp).testTag(reorderHandleTag(k)).pointerInput(k) {
                                    detectDragGestures(
                                        onDragStart = { drag.start(k, latestKeys) },
                                        onDragEnd = {
                                            val from = latestKeys.indexOf(k)
                                            val to = drag.order.indexOf(k)
                                            if (from >= 0 && to >= 0 && from != to) latestReorder(from, to)
                                            scope.launch { drag.settle() }
                                        },
                                        onDragCancel = { drag.order = latestKeys; scope.launch { drag.settle() } },
                                        onDrag = { change, amount -> change.consume(); drag.by(amount.y) },
                                    )
                                }.padding(6.dp))
                        }
                    }
                }
            }
            if (order.isNotEmpty()) first = false
            below.forEach { r -> if (!first) Line(); first = false; r() }
        }
    }
}

@Composable
private fun Line() = Box(Modifier.fillMaxWidth().padding(horizontal = Space.inner).height(1.dp).background(MaterialTheme.colorScheme.outline))

/** The drag of one row: which one, how far from its place, and the order it makes. */
@Stable
private class KeyDrag {
    var key by mutableStateOf<String?>(null)
    var order by mutableStateOf(emptyList<String>())
    var offset by mutableFloatStateOf(0f)
    val heights = mutableStateMapOf<String, Int>()
    private var drags = 0

    fun start(k: String, keys: List<String>) {
        drags++
        offset = 0f
        key = k
        order = keys
    }

    /** The row moved by [dy]: past half a neighbour it takes that neighbour's place. */
    fun by(dy: Float) {
        val k = key ?: return
        var off = offset + dy
        var list = order
        while (true) {
            val i = list.indexOf(k)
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
        val d = drags
        animate(offset, 0f) { v, _ -> if (d == drags) offset = v }
        if (d == drags) key = null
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

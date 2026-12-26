package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.util.lerp
import io.github.excusemi.pulsesquared.ui.design.LocalCardActions
import io.github.excusemi.pulsesquared.ui.design.SmallCard
import io.github.excusemi.pulsesquared.ui.design.SmallCardView
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.rememberSmallCardFit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A lifted card: where the finger took it, the size it had, and how many cards were in its row. */
internal data class Lifted(val id: String, val grab: Offset, val width: Int, val height: Int, val columns: Int, val start: Offset)

/** The drag of one card over Today's rows. The page's own state never waits for it: nothing changes until the card is let go. */
@Stable
internal class BoardDrag(private val scope: CoroutineScope) {
    var lifted by mutableStateOf<Lifted?>(null)
        private set
    /** The finger, in the window: the page can scroll under it. */
    var finger by mutableStateOf(Offset.Zero)
    var target by mutableStateOf<Drop?>(null)
        private set
    private var held = false
    private var moved by mutableStateOf(false)
    /** The board's place in the window. */
    var origin by mutableStateOf(Offset.Zero)
    /** -1: the finger is at the top edge of what shows, 1: at the bottom one. */
    var edge by mutableIntStateOf(0)
        private set

    // Written while the board is laid out, read by the next touch.
    var rows: List<RowBox> = emptyList()
    var view: Rect = Rect.Zero
    var heights: Map<List<String>, Int> = emptyMap()
    /** How tall one card of each row was when a card was lifted: a free place on a line of its own is as tall. */
    var cardHeights: Map<List<String>, Int> = emptyMap()
    private val places = mutableMapOf<String, Place>()
    private var moving = false
    private var settle: Job? = null

    fun place(id: String): Place = places.getOrPut(id) { Place() }
    fun rect(id: String): Rect? = rows.firstNotNullOfOrNull { r -> r.ids.indexOf(id).takeIf { it >= 0 }?.let { r.cards[it] } }
    fun cardAt(at: Offset): String? = rows.firstNotNullOfOrNull { r -> r.cards.indexOfFirst { it.contains(at) }.takeIf { it >= 0 }?.let { r.ids[it] } }

    fun lift(id: String, at: Offset, inWindow: Offset) {
        val r = rect(id) ?: return
        heights = rows.associate { it.ids to it.rect.height.toInt() }
        cardHeights = rows.associate { it.ids to it.cards.first().height.toInt() }
        settle?.cancel()
        finger = inWindow
        target = null
        held = false
        moved = false
        edge = 0
        moving = true
        lifted = Lifted(id, at - r.topLeft, r.width.toInt(), r.height.toInt(), rows.first { id in it.ids }.ids.size, inWindow)
        val place = place(id)
        settle = scope.launch { animate(0f, 1f, animationSpec = tween(LIFT_MS)) { v, _ -> place.lift.floatValue = v } }
    }

    fun move(inWindow: Offset, slop: Float, edgePx: Float) {
        val l = lifted ?: return
        finger = inWindow
        if (!moved && (inWindow - l.start).getDistance() <= slop) return
        moved = true
        edge = if (inWindow.y < view.top + edgePx) -1 else if (inWindow.y > view.bottom - edgePx) 1 else 0
    }

    fun aim(hold: Float, edgeMax: Float, most: (String) -> Int) {
        val l = lifted ?: return
        if (!moved) return
        target = DropTarget.of(rows, l.id, finger - origin, target, held, hold, edgeMax, most)
        held = true
    }

    /** The card is let go, or its touch was taken away ([cancel]): it moves from under the finger to its place. The place it was dropped at, null for its old one. */
    fun release(cancel: Boolean, scaleMax: Float): Pair<String, Drop>? {
        val l = lifted ?: return null
        val at = target.takeIf { !cancel }
        val place = place(l.id)
        place.from = finger - origin - l.grab * scaleOf(l, scaleMax)
        place.target = null
        lifted = null
        target = null
        edge = 0
        settle?.cancel()
        settle = scope.launch {
            animate(place.lift.floatValue, 0f, animationSpec = tween(MOVE_MS)) { v, _ -> place.lift.floatValue = v }
            moving = false
        }
        return at?.let { l.id to it }
    }

    /** The cards move to their new places instead of jumping (Undo). */
    fun glide() {
        moving = true
        settle?.cancel()
        settle = scope.launch { kotlinx.coroutines.delay(MOVE_MS * 2L); moving = false }
    }

    /** Card [id] is at [to] now: at once, or moving there while cards are being arranged. */
    fun put(id: String, to: Offset) {
        val p = place(id)
        val was = p.target
        if (was == to) return
        val from = if (was == null) p.from else Snapshot.withoutReadObservation { lerp(p.from, was, p.t.floatValue) }
        p.target = to
        p.job?.cancel()
        if (!moving || (was == null && p.from == Offset.Unspecified)) {
            p.from = to
            p.t.floatValue = 1f
            return
        }
        p.from = from
        p.t.floatValue = 0f
        p.job = scope.launch { animate(0f, 1f, animationSpec = tween(MOVE_MS, easing = FastOutSlowInEasing)) { v, _ -> p.t.floatValue = v } }
    }

    class Place {
        var target: Offset? = null
        var from: Offset = Offset.Unspecified
        /** From [from] (0) to [target] (1). */
        val t = mutableFloatStateOf(1f)
        /** 1: lifted, 0: on the page. */
        val lift = mutableFloatStateOf(0f)
        var job: Job? = null
    }

    companion object {
        const val LIFT_MS = 120
        const val MOVE_MS = 220
        /** A lifted card is smaller than it was where it is very tall, so the page under it can be seen. */
        fun scaleOf(l: Lifted, max: Float): Float = (max / l.height).coerceAtMost(LIFT_SCALE)
        private const val LIFT_SCALE = 0.96f
    }
}

private val LIFTED_MAX = 200.dp
private val LIFTED_SHAPE = RoundedCornerShape(20.dp)
private val GAP_OPEN = 12.dp

/**
 * Today's cards in their [rows]: alone in a row a card is big ([big]), beside others it is small ([small]; null: [big]
 * is also its half form). A long press lifts a card and it follows the finger in the same touch: a line between two rows
 * or a free place beside cards shows where it lands ([onDrop]). Nothing else of the page changes meanwhile, so a tap, a
 * scroll and a chart's own touch work as without it. [onDrop] null: the cards do not move. [under]: something of the
 * page itself under the first row.
 */
@Composable
internal fun TodayBoard(
    rows: List<List<String>>,
    most: (String) -> Int,
    scroll: ScrollState,
    drag: BoardDrag,
    small: @Composable (String, Int) -> SmallCard?,
    big: @Composable (String) -> Unit,
    actions: @Composable (String) -> List<CustomAccessibilityAction>,
    onDrop: ((String, Drop) -> Unit)?,
    under: (@Composable () -> Unit)? = null,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val slop = LocalViewConfiguration.current.touchSlop
    val fit = rememberSmallCardFit()
    val latestMost by rememberUpdatedState(most)
    val latestDrop by rememberUpdatedState(onDrop)
    val hold = with(density) { 10.dp.toPx() }
    val edgeMax = with(density) { 36.dp.toPx() }
    val edgeScroll = with(density) { 72.dp.toPx() }
    val scaleMax = with(density) { LIFTED_MAX.toPx() }

    // A card that is gone meanwhile (its plugin turned off) lets go of the finger.
    val lifted = drag.lifted?.takeIf { l -> rows.any { l.id in it } }
    if (drag.lifted != null && lifted == null) LaunchedEffect(Unit) { drag.release(cancel = true, scaleMax) }
    val target = if (lifted != null) drag.target else null
    val cells: List<List<String?>> = rows.map { r -> if (lifted == null) r else DropTarget.cells(r, lifted.id, target) }

    // What each card has beside others is kept for each size apart, so a card that is big again has what it had (its chosen period).
    val kept = rememberSaveableStateHolder()
    val columns = HashMap<String, Int>()
    cells.forEach { r -> r.forEach { id -> if (id != null) columns[id] = r.size } }
    lifted?.let { columns[it.id] = it.columns }
    val smalls = HashMap<String, SmallCard>()
    // While a card is over the page every card's small form is known: whether a row with it would stack depends on them all.
    val forms = HashMap<String, SmallCard>()
    columns.forEach { (id, n) -> key(id) { if (n > 1 || lifted != null) small(id, n)?.let { forms[id] = it; if (n > 1) smalls[id] = it } } }

    // At the top and bottom edge the page scrolls under the finger, as long as there is more of it.
    val edge = drag.edge
    LaunchedEffect(edge, lifted?.id) {
        if (edge == 0 || lifted == null) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (if (edge < 0) scroll.canScrollBackward else scroll.canScrollForward) {
            val now = withFrameNanos { it }
            val depth = (if (edge < 0) drag.view.top + edgeScroll - drag.finger.y else drag.finger.y - drag.view.bottom + edgeScroll) / edgeScroll
            scroll.dispatchRawDelta(edge * depth.coerceIn(0.15f, 1f) * SCROLL_DP_PER_S * density.density * (now - last) / 1e9f)
            last = now
        }
    }

    val accent = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    val slots = remember { mutableStateOf(Marks()) }
    SubcomposeLayout(
        // Over what follows on the page while a card is lifted: it never slides under it.
        Modifier.zIndex(if (lifted != null) 1f else 0f).fillMaxWidth().testTag("today-board")
            .onGloballyPositioned { c: LayoutCoordinates ->
                drag.origin = c.positionInRoot()
                drag.view = c.boundsInRoot()
                drag.aim(hold, edgeMax, latestMost)
            }
            .then(if (onDrop == null) Modifier else Modifier.pointerInput(drag) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // A touch that stops the moving page is no press on a card.
                    if (scroll.isScrollInProgress || drag.lifted != null) return@awaitEachGesture
                    val id = drag.cardAt(down.position) ?: return@awaitEachGesture
                    val pressed = try {
                        withTimeout(viewConfiguration.longPressTimeoutMillis) {
                            // Let go, moved, a second finger, or taken by a scroll or a chart: no long press.
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id }
                                if (c == null || !c.pressed || e.changes.size > 1 || c.isConsumed || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                            }
                            false
                        }
                    } catch (_: PointerEventTimeoutCancellationException) { true }
                    if (!pressed) return@awaitEachGesture
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.lift(id, down.position, down.position + drag.origin)
                    var done = false
                    try {
                        while (true) {
                            // Before the cards and the page see it, so nothing under the finger is tapped or scrolled.
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            // A touch the system takes away ends as one let go that is already consumed.
                            if (!c.pressed && c.isConsumed) break
                            e.changes.forEach { it.consume() }
                            drag.move(c.position + drag.origin, slop, edgeScroll)
                            drag.aim(hold, edgeMax, latestMost)
                            if (!c.pressed) { done = true; break }
                        }
                    } finally {
                        val landed = drag.release(cancel = !done, scaleMax)
                        if (landed != null) latestDrop?.invoke(landed.first, landed.second)
                    }
                }
            })
            .drawWithContent {
                val m = slots.value
                val r = CornerRadius(20.dp.toPx())
                m.ghost?.let { drawRoundRect(outline.copy(alpha = 0.35f), it.topLeft, it.size, r) }
                m.slot?.let {
                    drawRoundRect(accent.copy(alpha = 0.14f), it.topLeft, it.size, r)
                    drawRoundRect(accent, it.topLeft, it.size, r, style = Stroke(2.dp.toPx()))
                }
                m.line?.let { y -> drawLine(accent, Offset(6.dp.toPx(), y), Offset(size.width - 6.dp.toPx(), y), 4.dp.toPx(), StrokeCap.Round) }
                drawContent()
                m.swap?.let { drawRoundRect(accent, it.topLeft, it.size, r, style = Stroke(3.dp.toPx())) }
            },
    ) { constraints ->
        val gap = Space.gap.roundToPx()
        val inner = Space.row.roundToPx()
        val width = constraints.maxWidth
        val open = GAP_OPEN.toPx()
        fun cardWidth(n: Int) = ((width - inner * (n - 1)) / n).coerceAtLeast(0)

        val placed = mutableListOf<Triple<String, Placeable, Offset>>()
        val boxes = mutableListOf<RowBox>()
        var slot: Rect? = null
        var ghost: Rect? = null
        var swap: Rect? = null
        var line: Float? = null
        var y = 0
        val between = target as? Drop.Between
        var shift = 0f

        // The one place that builds a card: lifted, landed or at rest it stays the same composition, so it keeps all it has.
        fun card(id: String, w: Int, probe: Boolean = false): List<Measurable> = subcompose(if (probe) "probe:$id" else id) {
            val s = smalls[id]
            val inHand = !probe && lifted?.id == id
            Box((if (probe) Modifier.clearAndSetSemantics { } else Modifier).testTag(if (probe) "probe" else "today-card:$id"), propagateMinConstraints = inHand) {
                CompositionLocalProvider(LocalCardActions provides if (probe || onDrop == null) null else actions(id)) {
                    val half = columns[id] == 2
                    if (s != null) SmallCardView(s, fit.valueSize(s, w, half) ?: SMALLEST, half, probe) else if (probe) big(id) else kept.SaveableStateProvider(id) { big(id) }
                }
                // An edge around it: on a dark page its shadow does not show.
                if (inHand) Box(Modifier.matchParentSize().border(1.5.dp, outline, LIFTED_SHAPE))
            }
        }

        /** How many of [row] go on one line: all of them, or fewer where a word or number would not be whole (a large font, a long word). */
        fun perLine(row: List<String?>, of: Map<String, SmallCard>): Int = row.size.let { n ->
            if (n == 1) 1 else (n downTo 2).firstOrNull { k -> row.all { id -> of[id]?.let { fit.fits(it, cardWidth(k), n == 2) } != false } } ?: 1
        }

        cells.forEachIndexed { ri, row ->
            val ids = rows[ri]
            val n = row.size
            val c = perLine(row, smalls)
            val lines = row.chunked(c)
            val top = y
            val spots = HashMap<String?, Rect>()
            if (between != null && between.before != null && between.before in ids) { line = y - gap / 2f + open / 2f; shift = open }
            lines.forEachIndexed { li, cellsOfLine ->
                val w = cardWidth(cellsOfLine.size)
                // A card that only has its own form is as tall as it is; the small ones are as tall as the tallest of the line.
                val own = cellsOfLine.map { id -> if (id != null && (n == 1 || smalls[id] == null)) card(id, w).map { it.measure(Constraints.fixedWidth(w)) } else null }
                var h = own.maxOf { p -> p?.maxOfOrNull { it.height } ?: 0 }
                cellsOfLine.forEachIndexed { i, id ->
                    if (id != null && own[i] == null) h = maxOf(h, card(id, w, probe = true).maxOf { it.measure(Constraints.fixedWidth(w)).height })
                }
                if (cellsOfLine.all { it == null }) h = drag.cardHeights[ids] ?: 0
                // While a card is over the page a row keeps its height, so the places under the finger stay where they are.
                if (lifted != null && li == lines.lastIndex) h = maxOf(h, (drag.heights[ids] ?: 0) - (y - top))
                cellsOfLine.forEachIndexed { i, id ->
                    val x = i * (w + inner)
                    val rect = Rect(Offset(x.toFloat(), y.toFloat()), Size(w.toFloat(), h.toFloat()))
                    spots[id] = rect
                    if (id == null) { if (target is Drop.Beside && target.anchor in ids) slot = rect else ghost = rect.translate(0f, shift) }
                    else {
                        val p = own[i] ?: card(id, w).map { it.measure(Constraints.fixed(w, h)) }
                        p.forEach { placed += Triple(id, it, Offset(x.toFloat(), y + shift)) }
                        if ((target as? Drop.Swap)?.with == id) swap = rect
                    }
                }
                y += h + if (li < lines.lastIndex) inner else 0
            }
            if (y > top) {
                // Each card where it lies now; the free place is the one of the card that is over the page.
                val joined = lifted?.let { ids - it.id + it.id }
                boxes += RowBox(ids, Rect(0f, top.toFloat(), width.toFloat(), y.toFloat()), ids.map { spots[it] ?: spots[null] ?: Rect.Zero },
                    stacks = joined != null && joined.size > 1 && perLine(joined, forms) == 1)
                y += gap
            }
            if (ri == 0 && under != null) {
                val u = subcompose("under") { Box(Modifier.fillMaxWidth()) { under() } }.map { it.measure(Constraints.fixedWidth(width)) }
                val h = u.maxOfOrNull { it.height } ?: 0
                u.forEach { placed += Triple("under", it, Offset(0f, y.toFloat())) }
                if (h > 0) y += h + gap
            }
        }
        val height = (y - gap).coerceAtLeast(0)
        if (between != null && between.before == null) line = (height + gap / 2f).coerceAtMost(height.toFloat())
        val over = lifted?.let { l -> card(l.id, l.width).map { it.measure(Constraints.fixed(l.width, l.height)) } }.orEmpty()
        drag.rows = boxes
        Marks(slot, ghost, swap, line).let { if (Snapshot.withoutReadObservation { slots.value } != it) slots.value = it }

        layout(width, height) {
            placed.forEach { (id, p, at) ->
                drag.put(id, at)
                val place = drag.place(id)
                val l = place.lift
                p.placeWithLayer(0, 0, zIndex = if (Snapshot.withoutReadObservation { l.floatValue } > 0f) 1f else 0f) {
                    val now = place.target?.let { lerp(place.from, it, place.t.floatValue) } ?: at
                    translationX = now.x
                    translationY = now.y
                    if (l.floatValue > 0f) {
                        shape = LIFTED_SHAPE
                        shadowElevation = 10.dp.toPx() * l.floatValue
                    }
                }
            }
            lifted?.let { l ->
                val s = BoardDrag.scaleOf(l, scaleMax)
                val lift = drag.place(l.id).lift
                over.forEach { p ->
                    p.placeWithLayer(0, 0, zIndex = 2f) {
                        val k = lerp(1f, s, lift.floatValue)
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = k
                        scaleY = k
                        val at = drag.finger - drag.origin - l.grab * k
                        translationX = at.x
                        translationY = at.y
                        shadowElevation = 12.dp.toPx() * lift.floatValue
                        shape = LIFTED_SHAPE
                    }
                }
            }
        }
    }
}

/** The marks under and over the cards while one is lifted: its [ghost] where it was, a [slot] or a [line] where it lands, the card it changes places with. */
private data class Marks(val slot: Rect? = null, val ghost: Rect? = null, val swap: Rect? = null, val line: Float? = null)

private const val SCROLL_DP_PER_S = 900f
/** The smallest value size, for a word no width of the page can hold. */
private const val SMALLEST = 14

/** The board's drag, kept while its page is composed. */
@Composable
internal fun rememberBoardDrag(): BoardDrag {
    val scope = rememberCoroutineScope()
    return remember(scope) { BoardDrag(scope) }
}

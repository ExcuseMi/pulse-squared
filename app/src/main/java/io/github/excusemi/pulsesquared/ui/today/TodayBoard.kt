package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import io.github.excusemi.pulsesquared.R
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
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputChange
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.util.lerp
import io.github.excusemi.pulsesquared.ui.design.CardEdited
import io.github.excusemi.pulsesquared.ui.design.LocalCardActions
import io.github.excusemi.pulsesquared.ui.design.LocalCardEdited
import io.github.excusemi.pulsesquared.ui.design.QuietCross
import io.github.excusemi.pulsesquared.ui.design.SmallCard
import io.github.excusemi.pulsesquared.ui.design.SmallCardView
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.heroInks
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
    /** The finger went further than a tremble since the card was lifted. */
    var moved by mutableStateOf(false)
        private set
    /** A whole row in hand (its cards, and where on the board the finger took it), while Today is edited. */
    var row by mutableStateOf<LiftedRow?>(null)
        private set
    /** The row that one lands before (their number: under the last); null: where it is. */
    var rowTarget by mutableStateOf<Int?>(null)
        private set
    /** The card that was just added. */
    var marked by mutableStateOf<String?>(null)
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
    /** Where the x of each card is in the window, while Today is edited. */
    val crosses = mutableMapOf<String, Rect>()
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

    /** The row whose handle's strip is at [at], a point of the board. */
    fun handleAt(at: Offset): RowBox? = rows.firstOrNull { it.handle?.contains(at) == true }

    fun liftRow(r: RowBox, at: Offset) {
        settle?.cancel()
        finger = at + origin
        moved = false
        edge = 0
        moving = true
        rowTarget = null
        row = LiftedRow(r.ids, at.y)
    }

    fun moveRow(inWindow: Offset, edgePx: Float) {
        finger = inWindow
        edge = if (inWindow.y < view.top + edgePx) -1 else if (inWindow.y > view.bottom - edgePx) 1 else 0
        aimRow()
    }

    private fun aimRow() {
        val r = row ?: return
        val from = rows.indexOfFirst { it.ids == r.ids }
        val before = rows.count { it.rect.center.y < finger.y - origin.y }
        rowTarget = before.takeIf { from >= 0 && it != from && it != from + 1 }
    }

    /** The row is let go: it moves from under the finger to its place. From which row before which, null for its old place. */
    fun releaseRow(cancel: Boolean): Pair<Int, Int>? {
        val r = row ?: return null
        val from = rows.indexOfFirst { it.ids == r.ids }
        val before = rowTarget.takeIf { !cancel }
        val by = Offset(0f, finger.y - origin.y - r.y)
        (r.ids + handleOf(r.ids)).forEach { id -> place(id).let { p -> p.target?.let { t -> p.from = t + by; p.target = null } } }
        row = null
        rowTarget = null
        edge = 0
        glide()
        return if (from >= 0 && before != null) from to before else null
    }

    fun aim(hold: Float, edgeMax: Float) {
        aimRow()
        val l = lifted ?: return
        if (!moved) return
        target = DropTarget.of(rows, l.id, finger - origin, target, held, hold, edgeMax)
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
        /** The place of a row's handle, by its first card. */
        fun handleOf(ids: List<String>) = "handle:" + ids.first()
    }
}

/** A row in hand: its cards, and the height on the board where it was taken. */
internal class LiftedRow(val ids: List<String>, val y: Float)

/** What Today's cards do while the page is edited: [onRemove] takes one off, [onMoveRow] puts a row before another (their number: at the end). [isHero]: the card is filled with the accent. */
internal class BoardEdit(val title: @Composable (String) -> String, val onRemove: (String) -> Unit, val isHero: (String) -> Boolean, val onMoveRow: (Int, Int) -> Unit)

private val LIFTED_MAX = 200.dp
private val LIFTED_SHAPE = RoundedCornerShape(20.dp)
private val GAP_OPEN = 12.dp
/** While Today is edited: a row's handle above its cards, the most of a tall card, and a hold this short lifts one (a quick swipe scrolls). */
private val HANDLE = 36.dp
/** The part of that strip that lifts the row at once, in its middle; with the space above it it is 48 dp high. */
private val GRIP = 64.dp
private val EDIT_MAX = 132.dp
private val EDIT_MIN = 56.dp
private const val EDIT_HOLD_MS = 180L
/** The touch of a card's x: its top right corner, or the left one. */
private val REMOVE = 48.dp

/** The middle of a card's x from its right ([START]: left) and top edge: where the card has its icon, its arrow or its action. */
private enum class Corner(val x: Dp, val y: Dp) { SMALL(18.dp, 20.dp), LARGE(26.dp, 26.dp), HERO(32.dp, 36.dp), HEADING(16.dp, 14.dp), START(36.dp, 36.dp) }

/**
 * Today's cards in their [rows]: alone in a row a card is big ([big]), beside others it is small ([small]; null: [big]
 * is also its half form). A long press lifts a card and it follows the finger in the same touch: a line between two rows
 * or a free place beside cards shows where it lands ([onDrop]). Nothing else of the page changes meanwhile, so a tap, a
 * scroll and a chart's own touch work as without it. [onDrop] null: the cards do not move. [under]: something of the
 * page itself under the first row (alone when there is none). A long press let go without a move is [onEdit]. [edit]: the page is edited: every row
 * has a handle that moves it whole, every card an x, a tall one shows only its top, and a tap opens nothing.
 */
@Composable
internal fun TodayBoard(
    rows: List<List<String>>,
    scroll: ScrollState,
    drag: BoardDrag,
    small: @Composable (String, Int) -> SmallCard?,
    big: @Composable (String) -> Unit,
    actions: @Composable (String) -> List<CustomAccessibilityAction>,
    onDrop: ((String, Drop) -> Unit)?,
    under: (@Composable () -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    edit: BoardEdit? = null,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val slop = LocalViewConfiguration.current.touchSlop
    val fit = rememberSmallCardFit()
    val latestEdit by rememberUpdatedState(edit)
    val latestOnEdit by rememberUpdatedState(onEdit)
    val latestDrop by rememberUpdatedState(onDrop)
    val hold = with(density) { 10.dp.toPx() }
    val edgeMax = with(density) { 36.dp.toPx() }
    val edgeScroll = with(density) { 72.dp.toPx() }
    val scaleMax = with(density) { LIFTED_MAX.toPx() }

    // A card that is gone meanwhile (its plugin turned off) lets go of the finger.
    val lifted = drag.lifted?.takeIf { l -> rows.any { l.id in it } }
    if (drag.lifted != null && lifted == null) LaunchedEffect(Unit) { drag.release(cancel = true, scaleMax) }
    val target = if (lifted != null) drag.target else null
    val movedRow = drag.row?.takeIf { r -> rows.any { it == r.ids } }
    if (drag.row != null && movedRow == null) LaunchedEffect(Unit) { drag.releaseRow(cancel = true) }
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
    val inHand = lifted?.id ?: movedRow?.ids?.first()
    LaunchedEffect(edge, inHand) {
        if (edge == 0 || inHand == null) return@LaunchedEffect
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
        Modifier.zIndex(if (inHand != null) 1f else 0f).fillMaxWidth().testTag("today-board")
            .onGloballyPositioned { c: LayoutCoordinates ->
                drag.origin = c.positionInRoot()
                drag.view = c.boundsInRoot()
                drag.aim(hold, edgeMax)
            }
            .then(if (onDrop == null) Modifier else Modifier.pointerInput(drag) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // A touch that stops the moving page is no press on a card.
                    if (scroll.isScrollInProgress || drag.lifted != null || drag.row != null) return@awaitEachGesture
                    val editing = latestEdit != null
                    val handle = drag.handleAt(down.position)
                    if (editing && handle != null) {
                        // The handle itself lifts at once. Beside it the page may be meant: there a short hold lifts, a swipe scrolls.
                        if (handle.grip?.contains(down.position) != true) {
                            if (!heldStill(down, EDIT_HOLD_MS)) return@awaitEachGesture
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        drag.liftRow(handle, down.position)
                        var done = false
                        try {
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed && c.isConsumed) break
                                e.changes.forEach { it.consume() }
                                if (!c.pressed) { done = true; break }
                                drag.moveRow(c.position + drag.origin, edgeScroll)
                            }
                        } finally {
                            drag.releaseRow(cancel = !done)?.let { (from, before) -> latestEdit?.onMoveRow?.invoke(from, before) }
                        }
                        return@awaitEachGesture
                    }
                    val id = drag.cardAt(down.position) ?: return@awaitEachGesture
                    // The x of a card is a button, however long it is pressed.
                    if (editing && drag.crosses[id]?.contains(down.position + drag.origin) == true) return@awaitEachGesture
                    // While editing a card also goes along at once when it is pulled aside.
                    val pressed = heldStill(down, if (editing) EDIT_HOLD_MS else viewConfiguration.longPressTimeoutMillis, aside = editing)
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
                            drag.aim(hold, edgeMax)
                            if (!c.pressed) { done = true; break }
                        }
                    } finally {
                        val still = done && !drag.moved
                        val landed = drag.release(cancel = !done, scaleMax)
                        if (still && !editing) latestOnEdit?.invoke()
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

        val placed = mutableListOf<Placed>()
        val handles = HashMap<Int, Rect>()
        val gripWidth = GRIP.toPx()
        val boxes = mutableListOf<RowBox>()
        var slot: Rect? = null
        var ghost: Rect? = null
        var swap: Rect? = null
        var line: Float? = null
        // The first row's handle has the same space above it as the others.
        var y = if (edit != null && cells.isNotEmpty()) gap else 0
        val between = target as? Drop.Between
        var shift = 0f

        // The one place that builds a card: lifted, landed or at rest it stays the same composition, so it keeps all it has.
        fun card(id: String, w: Int, probe: Boolean = false): List<Measurable> = subcompose(if (probe) "probe:$id" else id) {
            val s = smalls[id]
            val held = !probe && lifted?.id == id
            Box((if (probe) Modifier.clearAndSetSemantics { } else Modifier).testTag(if (probe) "probe" else "today-card:$id"), propagateMinConstraints = true) {
                val half = columns[id] == 2
                val body = @Composable {
                    if (s != null) SmallCardView(s, fit.valueSize(s, w, half) ?: SMALLEST, half, probe) else if (probe) big(id) else kept.SaveableStateProvider(id) { big(id) }
                }
                CompositionLocalProvider(LocalCardActions provides if (probe || onDrop == null) null else actions(id)) {
                    // One place in the composition, edited or not: a card keeps all it has.
                    val corner = when {
                        s != null -> Corner.SMALL
                        edit?.isHero?.invoke(id) == true -> Corner.HERO
                        TodayCards.base(id) == TodayCards.TRENDS -> Corner.HEADING
                        else -> Corner.LARGE
                    }
                    EditedCard(edit?.takeIf { !probe }, id, tall = s == null, corner, { drag.crosses[id] = it }) { body() }
                }
                if (!probe && drag.marked == id) Box(Modifier.matchParentSize().border(3.dp, accent, LIFTED_SHAPE))
                // An edge around it: on a dark page its shadow does not show.
                if (held || !probe && drag.row?.ids?.contains(id) == true) Box(Modifier.matchParentSize().border(1.5.dp, outline, LIFTED_SHAPE))
            }
        }

        /** How many of [row] go on one line: all of them, or fewer where a word or number would not be whole (a large font, a long word). */
        fun perLine(row: List<String?>, of: Map<String, SmallCard>): Int = row.size.let { n ->
            if (n == 1) 1 else (n downTo 2).firstOrNull { k -> row.all { id -> of[id]?.let { fit.fits(it, cardWidth(k), n == 2) } != false } } ?: 1
        }

        fun placeUnder() {
            if (under == null) return
            val u = subcompose("under") { Box(Modifier.fillMaxWidth()) { under() } }.map { it.measure(Constraints.fixedWidth(width)) }
            val h = u.maxOfOrNull { it.height } ?: 0
            u.forEach { placed += Placed("under", it, Offset(0f, y.toFloat())) }
            if (h > 0) y += h + gap
        }

        // All cards removed: there is no first row to be under.
        if (cells.isEmpty()) placeUnder()
        cells.forEachIndexed { ri, row ->
            val ids = rows[ri]
            val n = row.size
            val c = perLine(row, smalls)
            val lines = row.chunked(c)
            val rowY = movedRow?.takeIf { it.ids == ids }?.y
            if (edit != null) {
                val hh = HANDLE.roundToPx()
                drag.rowTarget?.let { if (it == ri) line = y - gap / 2f }
                handles[ri] = Rect(0f, y.toFloat() - gap, width.toFloat(), (y + hh).toFloat())
                subcompose(BoardDrag.handleOf(ids)) { RowHandle(ids, ri, rows.size, edit) }.forEach {
                    placed += Placed(BoardDrag.handleOf(ids), it.measure(Constraints.fixed(width, hh)), Offset(0f, y.toFloat()), rowY)
                }
                y += hh
            }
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
                        p.forEach { placed += Placed(id, it, Offset(x.toFloat(), y + shift), rowY) }
                        if ((target as? Drop.Swap)?.with == id) swap = rect
                    }
                }
                y += h + if (li < lines.lastIndex) inner else 0
            }
            if (y > top) {
                // Each card where it lies now; the free place is the one of the card that is over the page.
                val joined = lifted?.let { ids - it.id + it.id }
                boxes += RowBox(ids, Rect(0f, top.toFloat(), width.toFloat(), y.toFloat()), ids.map { spots[it] ?: spots[null] ?: Rect.Zero },
                    stacks = joined != null && joined.size > 1 && perLine(joined, forms) == 1, handle = handles[ri],
                    grip = handles[ri]?.let { h -> Rect(h.center.x - gripWidth / 2, h.top, h.center.x + gripWidth / 2, h.bottom) })
                y += gap
            }
            if (ri == 0) placeUnder()
        }
        val height = (y - gap).coerceAtLeast(0)
        if (between != null && between.before == null) line = (height + gap / 2f).coerceAtMost(height.toFloat())
        if (drag.rowTarget == rows.size) line = (height + gap / 2f).coerceAtMost(height.toFloat())
        val over = lifted?.let { l -> card(l.id, l.width).map { it.measure(Constraints.fixed(l.width, l.height)) } }.orEmpty()
        drag.rows = boxes
        Marks(slot, ghost, swap, line).let { if (Snapshot.withoutReadObservation { slots.value } != it) slots.value = it }

        layout(width, height) {
            placed.forEach { (id, p, at, rowY) ->
                drag.put(id, at)
                val place = drag.place(id)
                val l = place.lift
                p.placeWithLayer(0, 0, zIndex = if (rowY != null) 2f else if (Snapshot.withoutReadObservation { l.floatValue } > 0f) 1f else 0f) {
                    val now = place.target?.let { lerp(place.from, it, place.t.floatValue) } ?: at
                    translationX = now.x
                    translationY = now.y + if (rowY != null) drag.finger.y - drag.origin.y - rowY else 0f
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

/**
 * Whether [down] stays where it is for [ms]. Let go, moved, a second finger, or taken by a scroll or a chart: no. With
 * [aside] a pull to the side counts too, at once.
 */
private suspend fun AwaitPointerEventScope.heldStill(down: PointerInputChange, ms: Long, aside: Boolean = false): Boolean = try {
    withTimeout(ms) {
        var pulled = false
        while (true) {
            val e = awaitPointerEvent()
            val c = e.changes.firstOrNull { it.id == down.id }
            if (c == null || !c.pressed || e.changes.size > 1 || c.isConsumed) break
            val by = c.position - down.position
            if (by.getDistance() > viewConfiguration.touchSlop) { pulled = aside && kotlin.math.abs(by.x) > kotlin.math.abs(by.y); break }
        }
        pulled
    }
} catch (_: PointerEventTimeoutCancellationException) { true }

/** Something of the board where it lies; [rowY]: it is in a row in hand, taken there ([LiftedRow.y]). */
private data class Placed(val id: String, val p: Placeable, val at: Offset, val rowY: Float? = null)

/** The handle above a row while Today is edited: a finger drags it at once, or the strip beside it after a short hold; a screen reader moves the row with its actions. */
@Composable
private fun RowHandle(ids: List<String>, row: Int, count: Int, edit: BoardEdit) {
    val names = ids.map { edit.title(it) }.joinToString(", ")
    val says = stringResource(R.string.today_row_handle, names)
    val up = stringResource(R.string.today_edit_move_up)
    val down = stringResource(R.string.today_edit_move_down)
    Box(Modifier.testTag("today-row:${ids.first()}").clearAndSetSemantics {
        contentDescription = says
        customActions = listOfNotNull(
            CustomAccessibilityAction(up) { edit.onMoveRow(row, row - 1); true }.takeIf { row > 0 },
            CustomAccessibilityAction(down) { edit.onMoveRow(row, row + 2); true }.takeIf { row < count - 1 },
        )
    }, contentAlignment = Alignment.Center) {
        // Seen as something to take hold of: what lifts at once is just around it.
        Surface(Modifier.size(56.dp, 28.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f)) {
            Icon(Icons.Filled.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(2.dp))
        }
    }
}

/**
 * [content] as it is, or while Today is edited ([edit]): only the top of a [tall] one, its name where it shows nothing
 * now, an x that takes it off the page, and no tap that reaches it.
 */
@Composable
private fun EditedCard(edit: BoardEdit?, id: String, tall: Boolean, corner: Corner, onCross: (Rect) -> Unit, content: @Composable () -> Unit) {
    val edited = remember(edit != null) { if (edit == null) null else CardEdited() }
    val actions = LocalCardActions.current.orEmpty()
    val title = edit?.title?.invoke(id).orEmpty()
    Box(propagateMinConstraints = true) {
    Layout(
        content = {
            Box(if (edit == null) Modifier else Modifier.clearAndSetSemantics { contentDescription = title; customActions = actions }, propagateMinConstraints = true) {
                CompositionLocalProvider(LocalCardEdited provides edited) { content() }
            }
            if (edit != null) {
                Box(Modifier.pointerInput(Unit) { detectTapGestures { } })
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp).wrapContentHeight())
                }
            }
        },
        modifier = if (edit == null) Modifier else Modifier.clip(LIFTED_SHAPE),
    ) { parts, c ->
        val whole = parts[0].measure(if (edit != null && tall) c.copy(minHeight = 0, maxHeight = Constraints.Infinity) else c)
        if (edit == null) return@Layout layout(whole.width, whole.height) { whole.place(0, 0) }
        val w = c.maxWidth
        val h = (if (tall) whole.height.coerceIn(EDIT_MIN.roundToPx(), EDIT_MAX.roundToPx()) else whole.height).coerceIn(c.minHeight, c.maxHeight)
        val shield = parts[1].measure(Constraints.fixed(w, h))
        val name = if (whole.height == 0) parts[2].measure(Constraints.fixed(w, h)) else null
        layout(w, h) {
            whole.place(0, 0)
            name?.place(0, 0)
            shield.place(0, 0)
        }
    }
    // In the place of what the card has in its corner, which is not seen meanwhile.
    if (edit != null) Box(Modifier.matchParentSize()) {
        val says = stringResource(R.string.today_edit_remove, title)
        val at = if (edited?.atStart == true) Corner.START else corner
        val start = at == Corner.START
        Box(Modifier.align(if (start) Alignment.TopStart else Alignment.TopEnd).size(REMOVE).onGloballyPositioned { onCross(it.boundsInRoot()) }.testTag("today-remove:$id").semantics { contentDescription = says }
            .clickable(interactionSource = null, indication = null, role = Role.Button) { edit.onRemove(id) }, contentAlignment = if (start) Alignment.TopStart else Alignment.TopEnd) {
            QuietCross(if (at == Corner.HERO) heroInks().text else MaterialTheme.colorScheme.onSurfaceVariant,
                // On the line of the card's name, which is taller at a larger font.
                Modifier.offset(if (start) at.x - 12.dp else 12.dp - at.x, at.y - 12.dp + if (at == Corner.SMALL || at == Corner.HEADING) 8.dp * (LocalDensity.current.fontScale - 1f).coerceIn(0f, 1f) else 0.dp))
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

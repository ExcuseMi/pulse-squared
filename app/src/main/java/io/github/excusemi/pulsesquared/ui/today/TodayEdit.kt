package io.github.excusemi.pulsesquared.ui.today

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwCard
import kotlinx.coroutines.launch

/** A card's name and one line on what it shows, for the edit list. */
data class TodayCardInfo(val title: String, val line: String)

/** The name and line of an app card or a plugin card ([plugins]: the cards of the plugins by their ids). */
@Composable
internal fun todayCardInfo(id: String, plugins: Map<String, TodayPluginCard>): TodayCardInfo = when (id) {
    TodayCards.STEPS -> TodayCardInfo(stringResource(R.string.steps), stringResource(R.string.today_card_steps_line))
    TodayCards.HEART -> TodayCardInfo(stringResource(R.string.today_heart_rate), stringResource(R.string.today_card_heart_line))
    TodayCards.BREATHING -> TodayCardInfo(stringResource(R.string.body_breathing), stringResource(R.string.today_card_breathing_line))
    TodayCards.NIGHT -> TodayCardInfo(stringResource(R.string.today_last_night), stringResource(R.string.today_card_night_line))
    TodayCards.DAY -> TodayCardInfo(stringResource(R.string.today_day_title), stringResource(R.string.today_card_day_line))
    TodayCards.WORKOUT -> TodayCardInfo(stringResource(R.string.today_last_workout), stringResource(R.string.today_card_workout_line))
    TodayCards.TIDE -> TodayCardInfo(stringResource(R.string.rt_tide_today), stringResource(R.string.today_card_tide_line))
    TodayCards.TRENDS -> TodayCardInfo(stringResource(R.string.today_trends), stringResource(R.string.today_card_trends_line))
    TodayCards.TABLE -> TodayCardInfo(stringResource(R.string.today_card_table), stringResource(R.string.today_card_table_line))
    TodayCards.INSIGHT -> TodayCardInfo(stringResource(R.string.today_card_insight), stringResource(R.string.today_card_insight_line))
    else -> TodayCardInfo(plugins[id]?.card?.title ?: id, stringResource(R.string.today_card_plugin_line))
}

/**
 * Today's cards laid out in [rows] ([TodayCards.rows]): a pair shares its row, a half card alone keeps half the
 * width with the other half empty. [card] draws a card; half: it is half as wide.
 */
@Composable
internal fun TodayRows(rows: List<List<CardPlace>>, fullOnly: (String) -> Boolean, card: @Composable (String, Boolean) -> Unit) {
    rows.forEach { row ->
        key(row.joinToString { it.id }) {
            val half = TodayCards.widthOf(row.first(), fullOnly) == CardWidth.HALF
            if (!half) card(row.first().id, false)
            else Row(Modifier.fillMaxWidth().testTag("today-row:" + row.joinToString("+") { it.id }), horizontalArrangement = Arrangement.spacedBy(Space.gap)) {
                row.forEach { c -> Box(Modifier.weight(1f)) { card(c.id, true) } }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * Edit Today: the cards that show, each with a handle to drag it, Move up and Move down, Hide and its width; then the
 * cards to add, each with its line; then Reset to the standard layout and Done. Each change goes to [onLayout] at once.
 */
@Composable
internal fun TodayEditList(
    layout: TodayLayout,
    available: List<String>,
    fullOnly: (String) -> Boolean,
    info: @Composable (String) -> TodayCardInfo,
    onLayout: (TodayLayout) -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
) {
    val shown = TodayCards.shown(layout, available)
    val hidden = TodayCards.hidden(layout, available)
    Row(Modifier.fillMaxWidth().testTag("today-edit-top"), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.today_edit_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f))
        Spacer(Modifier.width(Space.row))
        SwButton(stringResource(R.string.today_edit_done), onDone, Modifier.testTag("today-edit-done-top"), kind = ButtonKind.FILLED)
    }
    val drag = remember { CardDrag() }
    val scope = rememberCoroutineScope()
    val latestLayout by rememberUpdatedState(layout)
    val latestAvailable by rememberUpdatedState(available)
    val latestOnLayout by rememberUpdatedState(onLayout)
    val ids = shown.map { it.id }
    val latestIds by rememberUpdatedState(ids)
    val order = if (drag.id != null) drag.order else ids
    Column(Modifier.fillMaxWidth().testTag("today-edit-shown"), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        order.forEachIndexed { i, id ->
            key(id) {
                val place = shown.firstOrNull { it.id == id } ?: CardPlace(id)
                EditRow(place, info(id), index = i, count = order.size, fullOnly = fullOnly(id), drag = drag,
                    onStart = { drag.start(id, latestIds) },
                    onDragBy = { dy -> drag.by(dy) },
                    onEnd = { cancel ->
                        val to = drag.order.indexOf(id)
                        if (!cancel && to >= 0) latestOnLayout(TodayCards.move(latestLayout, latestAvailable, id, to))
                        scope.launch { drag.settle() }
                    },
                    onStep = { by -> onLayout(TodayCards.step(layout, available, id, by)) },
                    onHide = { onLayout(TodayCards.hide(layout, id)) },
                    onWidth = { w -> if (w != place.width) onLayout(TodayCards.toggleWidth(layout, id, fullOnly)) },
                )
            }
        }
    }
    SectionLabel(stringResource(R.string.today_edit_add), Modifier.testTag("today-edit-add"))
    if (hidden.isEmpty()) EmptyLine(stringResource(R.string.today_edit_add_none))
    hidden.forEach { id ->
        val i = info(id)
        val add = stringResource(R.string.today_edit_add_card, i.title)
        SwCard(Modifier.testTag("today-add:$id"), onClick = { onLayout(TodayCards.add(layout, id)) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(i.title, style = MaterialTheme.typography.titleSmall)
                    Text(i.line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Filled.Add, contentDescription = add, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            }
        }
    }
    SwButton(stringResource(R.string.today_edit_reset), onReset, Modifier.fillMaxWidth().testTag("today-edit-reset"), kind = ButtonKind.TEXT)
    SwButton(stringResource(R.string.today_edit_done), onDone, Modifier.fillMaxWidth().testTag("today-edit-done"), kind = ButtonKind.FILLED)
}

/** The drag of one card in the edit list: which one, how far from its place, and the order it makes. */
@Stable
private class CardDrag {
    var id by mutableStateOf<String?>(null)
    var order by mutableStateOf(emptyList<String>())
    var offset by mutableFloatStateOf(0f)
    val heights = mutableStateMapOf<String, Int>()
    private var drags = 0

    fun start(id: String, shown: List<String>) {
        drags++
        offset = 0f
        this.id = id
        order = shown
    }

    /** The card moved by [dy]: past half a neighbour it takes that neighbour's place. */
    fun by(dy: Float) {
        val id = id ?: return
        var off = offset + dy
        var list = order
        while (true) {
            val i = list.indexOf(id)
            val next = list.getOrNull(if (off > 0) i + 1 else i - 1) ?: break
            val h = heights[next] ?: break
            if (kotlin.math.abs(off) < h / 2f) break
            list = list.toMutableList().also { it.add(if (off > 0) i + 1 else i - 1, it.removeAt(i)) }
            off += if (off > 0) -h else h
        }
        order = list
        offset = off
    }

    suspend fun settle() {
        val drag = drags
        animate(offset, 0f) { v, _ -> if (drag == drags) offset = v }
        if (drag == drags) id = null
    }
}

/** One card in the edit list: handle, name, Move up and Move down, Hide; under it its width (or Full width only). */
@Composable
private fun EditRow(
    place: CardPlace, info: TodayCardInfo, index: Int, count: Int, fullOnly: Boolean, drag: CardDrag,
    onStart: () -> Unit, onDragBy: (Float) -> Unit, onEnd: (cancel: Boolean) -> Unit,
    onStep: (Int) -> Unit, onHide: () -> Unit, onWidth: (CardWidth) -> Unit,
) {
    val dragged = drag.id == place.id
    val up = stringResource(R.string.today_edit_move_up)
    val down = stringResource(R.string.today_edit_move_down)
    val actions = buildList {
        if (index > 0) add(CustomAccessibilityAction(up) { onStep(-1); true })
        if (index < count - 1) add(CustomAccessibilityAction(down) { onStep(1); true })
    }
    SwCard(
        Modifier
            .onSizeChanged { drag.heights[place.id] = it.height }
            .zIndex(if (dragged) 1f else 0f)
            .graphicsLayer { if (dragged) { translationY = drag.offset; shadowElevation = 6.dp.toPx() } }
            .semantics { customActions = actions }
            .testTag("today-edit:${place.id}"),
        padding = Space.row,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.DragHandle, contentDescription = stringResource(R.string.today_edit_drag, info.title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp).pointerInput(place.id) {
                    detectDragGestures(onDragStart = { onStart() }, onDragEnd = { onEnd(false) }, onDragCancel = { onEnd(true) },
                        onDrag = { change, amount -> change.consume(); onDragBy(amount.y) })
                }.padding(8.dp).testTag("today-handle:${place.id}"))
            Text(info.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = { onStep(-1) }, enabled = index > 0, modifier = Modifier.testTag("today-up:${place.id}")) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = up)
            }
            IconButton(onClick = { onStep(1) }, enabled = index < count - 1, modifier = Modifier.testTag("today-down:${place.id}")) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = down)
            }
            IconButton(onClick = onHide, modifier = Modifier.testTag("today-hide:${place.id}")) {
                Icon(Icons.Filled.VisibilityOff, contentDescription = stringResource(R.string.today_edit_hide, info.title))
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 40.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (fullOnly) Text(stringResource(R.string.today_edit_full_only), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("today-full-only:${place.id}"))
            else Row(Modifier.testTag("today-width:${place.id}")) {
                LabelAction(stringResource(R.string.today_edit_full), { onWidth(CardWidth.FULL) }, selected = place.width == CardWidth.FULL)
                LabelAction(stringResource(R.string.today_edit_half), { onWidth(CardWidth.HALF) }, selected = place.width == CardWidth.HALF)
            }
        }
    }
}

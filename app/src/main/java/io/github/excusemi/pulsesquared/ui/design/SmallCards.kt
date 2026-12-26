package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.SwType

/**
 * One value on a card of its own ([SmallCardView], [RoomyCard]): a short [label], the [value] (null: a quiet dash, never
 * 0) with its [unit], and the [icon] in the subject's colour. [title]: the full name, for a screen reader and where there
 * is room. [word]: the value is words, which may take two lines; a number stays on one. [line] is one small line under
 * it, [detail] another one where there is room, [bar] a small mark.
 */
class SmallCard(
    val id: String,
    val title: String,
    val label: String,
    val value: String?,
    val unit: String = "",
    val icon: ImageVector,
    val tint: Color,
    val onClick: () -> Unit,
    val word: Boolean = false,
    val line: String? = null,
    val detail: String? = null,
    val stale: Boolean = false,
    val bar: (@Composable () -> Unit)? = null,
    /** A line only a small card has, where its short [label] does not say it all ([title] does). */
    val smallLine: String? = null,
    /** Drawn in the icon's place on a small card ([MARK] large): the recovery's ring. */
    val mark: (@Composable (Dp) -> Unit)? = null,
)

/** What a screen reader can do with a card of a page that a finger moves (move up, hide): put on the card's one node. */
val LocalCardActions = androidx.compose.runtime.compositionLocalOf<List<androidx.compose.ui.semantics.CustomAccessibilityAction>?> { null }

/** [LocalCardActions] on this node. */
@Composable
internal fun Modifier.cardActions(): Modifier = LocalCardActions.current?.takeIf { it.isNotEmpty() }?.let { a -> semantics { customActions = a } } ?: this

private val PAD = 10.dp
private val ICON = 16.dp
private val ICON_GAP = 4.dp
private val MARK = 24.dp
private const val DASH = "--"

/** The sizes a value may have (sp), largest first: a longer one is smaller, so it stays whole. */
private val NUMBER_SIZES = listOf(22, 20, 18, 16)
private val WORD_SIZES = listOf(18, 16, 14)
private val NUMBER_SIZES_HALF = listOf(28, 24) + NUMBER_SIZES
private val WORD_SIZES_HALF = listOf(22, 20) + WORD_SIZES

@Composable
private fun labelStyle() = MaterialTheme.typography.labelMedium

private fun valueStyle(size: Int): TextStyle = SwType.medium.copy(fontSize = size.sp, lineHeight = (size + 5).sp)

/** What fits on a small card: how many go in a row, and how large each value is. No word and no number is ever broken. */
class SmallCardFit(private val measurer: TextMeasurer, private val label: TextStyle, private val density: Density) {
    private fun width(text: String, style: TextStyle) = measurer.measure(text, style, softWrap = false, maxLines = 1).size.width
    private fun words(text: String?, style: TextStyle, room: Float) = text.isNullOrEmpty() || text.split(' ').all { width(it, style) <= room }

    /** The room inside a card [cardWidth] px wide. */
    private fun room(cardWidth: Int) = with(density) { cardWidth - (PAD * 2).toPx() }

    /** The largest size (sp) at which the value of [c] fits a card [cardWidth] px wide: on one line, else (words only) with every word whole; null: none. */
    fun valueSize(c: SmallCard, cardWidth: Int, half: Boolean): Int? {
        val room = room(cardWidth)
        val text = c.value ?: DASH
        val sizes = if (c.word) (if (half) WORD_SIZES_HALF else WORD_SIZES) else if (half) NUMBER_SIZES_HALF else NUMBER_SIZES
        return sizes.firstOrNull { width(text, valueStyle(it)) <= room } ?: if (c.word) sizes.firstOrNull { words(text, valueStyle(it), room) } else null
    }

    /** Whether everything on [c] is whole on a card [cardWidth] px wide. */
    fun fits(c: SmallCard, cardWidth: Int, half: Boolean): Boolean {
        val room = room(cardWidth)
        val beside = with(density) { ((if (c.mark != null && c.value != null) MARK else ICON) + ICON_GAP).toPx() }
        return words(c.label, label, room - beside) && words(c.unit, label, room) && words(c.line, SwType.small, room) && words(c.smallLine, SwType.small, room) &&
            (!half || words(c.detail, SwType.small, room)) && valueSize(c, cardWidth, half) != null
    }
}

@Composable
fun rememberSmallCardFit(): SmallCardFit {
    val measurer = rememberTextMeasurer(cacheSize = 128)
    val label = labelStyle()
    val density = LocalDensity.current
    return remember(measurer, label, density) { SmallCardFit(measurer, label, density) }
}

/** [c] beside other cards, its value [size] sp large ([SmallCardFit.valueSize]). [half]: of two in a row. [probe]: only to measure, without its tag and tap. */
@Composable
fun SmallCardView(c: SmallCard, size: Int, half: Boolean, probe: Boolean, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(if (probe) modifier else modifier.testTag("small-card:${c.id}"), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface, border = swCardBorder()) {
        Box(if (probe) Modifier else Modifier.fillMaxSize().cardActions().clickable(onClick = c.onClick)) {
            StaleInk(c.stale && !probe && c.value != null) {
                Column(Modifier.padding(horizontal = PAD, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Text(c.label, style = labelStyle(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).semantics { if (c.title != c.label) contentDescription = c.title })
                        Spacer(Modifier.width(ICON_GAP))
                        // As tall as an icon to the row, so the values of a row of cards stay on one line.
                        c.mark?.takeIf { c.value != null }?.let { Box(Modifier.height(ICON).wrapContentHeight(Alignment.CenterVertically, unbounded = true)) { it(MARK) } } ?: Icon(c.icon, contentDescription = null, tint = c.tint, modifier = Modifier.size(ICON))
                    }
                    if (c.value == null) NoValue(valueStyle(if (half) NUMBER_SIZES_HALF.first() else NUMBER_SIZES.first()), muted)
                    else FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.Bottom) {
                        Text(c.value, style = valueStyle(size), color = MaterialTheme.colorScheme.onSurface)
                        if (c.unit.isNotEmpty()) Text(c.unit, style = labelStyle(), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp))
                    }
                    c.bar?.invoke()
                    listOfNotNull(c.smallLine, c.line).forEach { Text(it, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (half) c.detail?.let { Text(it, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

@Composable
private fun NoValue(style: TextStyle, color: Color) {
    val none = stringResource(R.string.today_no_data)
    Text(DASH, style = style, color = color, modifier = Modifier.semantics { contentDescription = none })
}

/** [c] alone in its row, for a value without a richer view: its icon on a badge, its full name and lines, the value large at the right. */
@Composable
fun RoomyCard(c: SmallCard) {
    SwCard(Modifier.testTag("roomy-card:${c.id}"), onClick = c.onClick, stale = c.stale && c.value != null) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(Space.row)) {
            Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(c.tint, size = 40.dp) { Icon(c.icon, contentDescription = null, tint = c.tint, modifier = Modifier.size(22.dp)) }
                Spacer(Modifier.width(14.dp))
                Text(c.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            }
            if (c.value == null) NoValue(SwType.medium, MaterialTheme.colorScheme.onSurfaceVariant)
            else Metric(c.value, c.unit, style = SwType.medium)
        }
        c.bar?.invoke()
        listOfNotNull(c.line, c.detail).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

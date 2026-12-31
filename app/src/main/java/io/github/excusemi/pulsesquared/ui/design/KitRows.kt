package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.theme.SwType

/**
 * A small label above a group: caps, always in the muted text ink, with an optional action on the right ("All", "Week").
 * A card about one measure marks it with an 8dp [dot] in the measure's colour before the label: the colour is on a mark,
 * never on the text.
 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, dot: Color? = null,
    /** In the dot's place, in its colour: the subject's icon on a card of Today, as its small card has it. */
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    /** Nothing follows on its line; false where the caller puts more at the right. */
    ends: Boolean = true, action: (@Composable () -> Unit)? = null) {
    Row((if (ends && action == null) modifier.cardCornerRoom() else modifier).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            androidx.compose.material3.Icon(icon, contentDescription = null, tint = dot ?: MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
        } else if (dot != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(8.dp))
        }
        // More lines at a large font size rather than a label cut short.
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6, modifier = Modifier.weight(1f).cardActions())
        if (action != null) Row(Modifier.cardCorner(), verticalAlignment = Alignment.CenterVertically) { action() }
    }
}

/** The card around is edited on its page: an x stands in the place of what it has in its top right corner. */
@androidx.compose.runtime.Stable
class CardEdited {
    /** The card has its value there and keeps it: the x takes the place of the icon at the start ([RoomyCard]). */
    var atStart by androidx.compose.runtime.mutableStateOf(false)
}

/** [CardEdited] of the card around; null: it is not edited. */
val LocalCardEdited = androidx.compose.runtime.compositionLocalOf<CardEdited?> { null }

/** What a card has in its top right corner (its icon, an arrow, "See all"): not seen while the x stands there, and its room stays, so nothing moves. */
@Composable
internal fun Modifier.cardCorner(): Modifier = if (LocalCardEdited.current != null) alpha(0f) else this

/** A line of words that may reach the corner: it ends before the x. */
@Composable
internal fun Modifier.cardCornerRoom(): Modifier = if (LocalCardEdited.current != null) padding(end = 28.dp) else this

/** A thin x in [ink], fainter than the words beside it: a page full of cards stays a page of cards. */
@Composable
internal fun QuietCross(ink: Color, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.size(24.dp)) {
        val a = 7.5.dp.toPx()
        val b = size.width - a
        // One shape, so the strokes are not darker where they cross.
        val cross = androidx.compose.ui.graphics.Path().apply { moveTo(a, a); lineTo(b, b); moveTo(b, a); lineTo(a, b) }
        drawPath(cross, ink, alpha = 0.7f, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

/** A text action in a label row. */
@Composable
fun LabelAction(text: String, onClick: () -> Unit, selected: Boolean = true) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** [value] on one line, smaller only where it does not fit its place (a large font size in a narrow tile): never cut. */
@Composable
internal fun WholeNumber(value: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    var scale by remember(value, style, configuration, density) { mutableFloatStateOf(1f) }
    Text(value, style = if (scale == 1f) style else style.copy(fontSize = style.fontSize * scale), color = color, maxLines = 1, modifier = modifier, onTextLayout = { l ->
        val whole = l.getLineEnd(0, visibleEnd = true) >= value.trimEnd().length && l.getLineRight(0) <= l.size.width + 1f
        // Again when one step is not enough: a font size does not grow evenly at the largest settings.
        if (!whole && scale > MIN_NUMBER_SCALE) scale *= (l.layoutInput.constraints.maxWidth / l.multiParagraph.maxIntrinsicWidth).coerceIn(0.5f, 0.95f)
    })
}

private const val MIN_NUMBER_SCALE = 0.2f

/** A number with its unit: the number in the text ink ([color] only for a warning tone), the unit muted. */
@Composable
fun Metric(value: String, unit: String = "", color: Color = MaterialTheme.colorScheme.onSurface, style: TextStyle = SwType.big, modifier: Modifier = Modifier,
    /** The [StaleMark] beside a number kept from an earlier read; false where the card's main number carries it already. */
    mark: Boolean = true) {
    // The unit goes under the value where both do not fit on one line ("stappen" on a small phone), never cut.
    androidx.compose.foundation.layout.FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.Bottom) {
        WholeNumber(value, style, color)
        if (unit.isNotEmpty()) {
            Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                modifier = Modifier.padding(bottom = 3.dp))
        }
        // A number kept from an earlier read: the clock beside it.
        if (mark && LocalStale.current) StaleMark(Modifier.padding(bottom = 4.dp))
    }
}

/** One line: the label left (muted), the value right (mono). A dot in [dot] marks the measure. */
@Composable
fun StatRow(label: String, value: String, dot: Color? = null, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(8.dp))
        }
        NameAndValue(Modifier.weight(1f), name = { Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }) {
            Text(value, style = SwType.value, color = valueColor, maxLines = 1)
        }
    }
}

/**
 * A name at the left and its value at the right. The name takes more lines where it is long; where one word of it does not
 * fit beside the value (a large font), the value goes under it, so no word is cut.
 */
@Composable
fun NameAndValue(modifier: Modifier = Modifier, alignment: Alignment.Vertical = Alignment.CenterVertically, name: @Composable () -> Unit, value: @Composable () -> Unit) =
    androidx.compose.ui.layout.Layout(content = { Box { name() }; Box { value() } }, modifier = modifier) { (n, v), c ->
        val gap = 8.dp.roundToPx()
        val loose = c.copy(minWidth = 0, minHeight = 0)
        if (!c.hasBoundedWidth) {
            val a = n.measure(loose)
            val b = v.measure(loose)
            val h = maxOf(a.height, b.height)
            return@Layout layout(a.width + gap + b.width, h) { a.place(0, alignment.align(a.height, h)); b.place(a.width + gap, alignment.align(b.height, h)) }
        }
        val w = c.maxWidth
        val b = v.measure(loose.copy(maxWidth = (w - gap).coerceAtLeast(0)))
        val room = w - gap - b.width
        if (n.minIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) <= room) {
            val a = n.measure(loose.copy(maxWidth = room))
            val h = maxOf(a.height, b.height)
            layout(w, h) { a.place(0, alignment.align(a.height, h)); b.place(w - b.width, alignment.align(b.height, h)) }
        } else {
            val a = n.measure(loose)
            layout(w, a.height + b.height) { a.place(0, 0); b.place(w - b.width, a.height) }
        }
    }

/**
 * A list row: icon, title and one short line under it, then [trailing] (a value, a switch) or an arrow when it [opens]
 * another page in the app. A row that runs an action, opens a dialog, sheet or picker, or leaves the app has no arrow:
 * the arrow means "goes to another page". Texts stay on one line; the trailing part never runs over them.
 */
@Composable
fun SwListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    /** The icon's colour and its badge's tint: the accent, or the colour of the row's subject (a sport, a warning, delete). */
    iconTint: Color = MaterialTheme.colorScheme.primary,
    onClick: (() -> Unit)? = null,
    /** [onClick] goes to another page in the app: the row ends in an arrow (when it has no [trailing]). */
    opens: Boolean = false,
    /** Drawn in place of [icon] (a plugin's own icon). */
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** The subtitle's most lines (a card that says what it needs below what it does takes more). */
    subtitleLines: Int = 2,
    /** The most lines of a title that is a sentence (its last word is what it is about). */
    titleLines: Int = 2,
    /** A quiet word after the title ("Off"), in the subtitle's ink. */
    titleNote: String? = null,
    /** A long press (start choosing several); with [onClick] only. */
    onLongClick: (() -> Unit)? = null,
    /** Shown in place of [title] when that takes more than two lines at the row's own width (measured in layout). */
    shortTitle: String? = null,
    /** Something turned off: the title in the subtitle's ink and the icon faded. */
    muted: Boolean = false,
    /** Drawn under the subtitle (a workout's effort bar). */
    below: (@Composable () -> Unit)? = null,
    /** At the end of the title's line, over the text column's width (a workout's date). */
    titleEnd: (@Composable () -> Unit)? = null,
    /** Right after the title, on its line ([BetaMark]). */
    titleMark: (@Composable () -> Unit)? = null,
) {
    LocalGroupRow.current?.let { slot ->
        val start = if (leading != null || icon != null) ListRowTextStart else null
        androidx.compose.runtime.SideEffect { slot.textStart = start }
    }
    Row(
        modifier
            .fillMaxWidth()
            .then(
                if (onClick != null && onLongClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                else if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
            )
            .padding(horizontal = Space.inner, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(14.dp))
        } else if (icon != null) {
            IconBadge(iconTint, Modifier.alpha(if (muted) 0.5f else 1f)) { Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(14.dp))
        }
        val titleInk = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else androidx.compose.ui.graphics.Color.Unspecified
        Column(Modifier.weight(1f)) {
            val titleLine: @Composable () -> Unit = {
            if (titleMark != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = titleInk,
                    modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                titleMark()
            }
            else if (titleNote == null && shortTitle != null) FitTitle(title, shortTitle)
            else if (titleNote == null) Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = titleLines, overflow = TextOverflow.Ellipsis, color = titleInk)
            else Row {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = titleInk,
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                Text(titleNote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp).alignByBaseline())
            }
            }
            if (titleEnd == null) titleLine()
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { titleLine() }
                Spacer(Modifier.width(8.dp))
                titleEnd()
            }
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = subtitleLines, overflow = TextOverflow.Ellipsis)
            }
            below?.invoke()
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        } else if (onClick != null && opens) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The mark of a row: a 36 dp badge tinted with [tint] (the accent unless the row's subject has its own colour) and the
 * icon in [tint] on it, so each row has a clear mark in the light and the dark theme alike.
 */
@Composable
fun IconBadge(tint: Color, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 36.dp, content: @Composable () -> Unit) {
    Box(modifier.size(size).clip(MaterialTheme.shapes.small).background(badgeContainer(tint)), contentAlignment = Alignment.Center) { content() }
}

/** A badge's fill: [tint] faint over the card's surface (a little stronger in the dark theme, where the card is dark). */
@Composable
fun badgeContainer(tint: Color): Color {
    val card = MaterialTheme.colorScheme.surfaceContainer
    val dark = card.luminance() < 0.5f
    return tint.copy(alpha = if (dark) 0.20f else 0.12f).compositeOver(card)
}

/**
 * [title], or [short] when [title] takes more than two lines at the width this row really has. The width is the
 * layout's (BoxWithConstraints), never the screen's: the screen's width less a guessed inset is not what the row gets.
 */
@Composable
private fun FitTitle(title: String, short: String) {
    val style = MaterialTheme.typography.bodyLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = constraints.maxWidth
        val fits = w == androidx.compose.ui.unit.Constraints.Infinity ||
            (w > 0 && measurer.measure(title, style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = w)).lineCount <= 2)
        Text(if (fits) title else short, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

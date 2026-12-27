package io.github.excusemi.pulsesquared.ui.design

import io.github.excusemi.pulsesquared.R
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.theme.Sw
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Below this width (dp) the top bar's icon buttons sit closer ([SwTopBar]). */
const val NARROW_DP = 400

/** Below this height (dp) the window is short (a phone in landscape): a side rail for the tabs and a one-line top bar. */
val COMPACT_HEIGHT = 480.dp

/** True where the window is short ([COMPACT_HEIGHT]): the top bar puts its title on the action row. The tabs provide it. */
val LocalCompactHeight = androidx.compose.runtime.compositionLocalOf { false }

/** Spacing of every screen: one gutter, one gap between cards, one inside a card. */
object Space {
    val gutter = 16.dp
    val gap = 12.dp
    val inner = 16.dp
    val row = 8.dp
}

/**
 * The edge of a card: none. The fill is edge enough: white on the grey page in the light theme, dark grey on the
 * near-black page in the dark one (tokens bg and surface). Kept as the one place a card's edge is set.
 */
@Composable
fun swCardBorder(): BorderStroke? = null

/** Where the rows of a [GroupCard] tell it whether they start with an icon, so the hairline above can start at the text. */
internal class GroupRowSlot {
    var textStart by androidx.compose.runtime.mutableStateOf<Dp?>(null)
}

internal val LocalGroupRow = androidx.compose.runtime.staticCompositionLocalOf<GroupRowSlot?> { null }

/** Where the text of a [SwListRow] with an icon starts: padding, the 36 dp icon square, the gap. */
internal val ListRowTextStart = Space.inner + 36.dp + 14.dp

/**
 * A card: surface colour, no edge ([swCardBorder]), soft corners. Clickable when [onClick] is given.
 * [reading]: its data is read now, a thin moving line along its top and nothing else (the header names the read).
 * [stale]: the values are kept from an earlier read and not the watch's now: in the lighter stale inks ([StaleInk]).
 */
@Composable
fun SwCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = Space.inner,
    reading: Boolean = false,
    stale: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
            // Text in ink: surfaceContainer is surfaceVariant's color here, so Material's default would be the muted one.
            contentColor = MaterialTheme.colorScheme.onSurface,
        border = swCardBorder(),
    ) {
        Box {
            StaleInk(stale) {
                // A card that opens something is one node for a screen reader: the page's actions with it go there, else on its label.
                val actions = LocalCardActions.current
                androidx.compose.runtime.CompositionLocalProvider(LocalCardActions provides if (onClick != null) null else actions) {
                    Column(
                        Modifier
                            .then(if (onClick != null) (if (actions.isNullOrEmpty()) Modifier else Modifier.semantics { customActions = actions }).clickable(onClick = onClick) else Modifier)
                            .padding(padding),
                        verticalArrangement = Arrangement.spacedBy(Space.row),
                        content = content,
                    )
                }
            }
            if (reading) CardReadingLine()
        }
    }
}

/**
 * The inks of a [SwHeroCard]. Light theme: the card is filled with the accent, everything on it in onAccent (5:1).
 * Dark theme: a deep accent tint, the number and the progress in the accent (5:1), the words in the text ink.
 */
@androidx.compose.runtime.Immutable
data class HeroInks(val container: Color, val number: Color, val text: Color, val track: Color)

@Composable
fun heroInks(): HeroInks {
    val p = Sw.colors
    val card = MaterialTheme.colorScheme.surfaceContainer
    return if (card.luminance() < 0.5f) {
        val fill = p.accent.copy(alpha = 0.28f).compositeOver(card)
        HeroInks(fill, p.accent, p.fg, p.accent.copy(alpha = 0.25f).compositeOver(fill))
    } else {
        HeroInks(p.accent, p.onAccent, p.onAccent, p.onAccent.copy(alpha = 0.30f).compositeOver(p.accent))
    }
}

/**
 * The one hero card of a screen: filled with the accent ([heroInks]), larger corners, no edge. Holds the screen's one
 * big number. [reading]: its data is read now, the thin moving line along its top. Only for one card per screen.
 */
@Composable
fun SwHeroCard(
    modifier: Modifier = Modifier,
    reading: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.(HeroInks) -> Unit,
) {
    val inks = heroInks()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = inks.container,
        contentColor = inks.text,
    ) {
        Box {
            Column((if (onClick != null) Modifier.cardActions().clickable(onClick = onClick) else Modifier).padding(20.dp), verticalArrangement = Arrangement.spacedBy(Space.row)) { content(inks) }
            if (reading) CardReadingLine()
        }
    }
}

/** The line that names a [SwHeroCard]'s number ("Steps today"): its icon on a small round badge in the hero's inks, then the words. */
@Composable
fun HeroLabel(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, inks: HeroInks, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clip(androidx.compose.foundation.shape.CircleShape).background(inks.track), contentAlignment = androidx.compose.ui.Alignment.Center) {
            Icon(icon, contentDescription = null, tint = inks.number, modifier = Modifier.size(18.dp))
        }
        androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, color = inks.text)
    }
}

/** The parts of a goal's bar as shares of its width: up to the goal, and over it. Over the goal the whole bar is what was reached. Pure. */
internal fun goalParts(fraction: Float): Pair<Float, Float> = when {
    fraction.isNaN() || fraction <= 0f -> 0f to 0f
    fraction <= 1f -> fraction to 0f
    // The part over the goal is never too small to see, and the goal's part never either.
    else -> (1f / fraction).coerceIn(0.1f, 0.96f).let { it to 1f - it }
}

/**
 * Progress to a goal: [color] on a faint [track]. Over the goal the bar goes on: a gap marks the goal, the part after it
 * in [over] is what came on top (at 140 % the gap is at 100 of 140).
 */
@Composable
fun GoalBar(fraction: Float, color: Color, over: Color, track: Color, height: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val (reached, extra) = goalParts(fraction)
    val round = androidx.compose.foundation.shape.CircleShape
    if (extra > 0f) Row(modifier.fillMaxWidth().height(height).testTag("goal-bar-over"), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(Modifier.weight(reached).height(height).clip(round).background(color))
        Box(Modifier.weight(extra).height(height).clip(round).background(over))
    }
    else Box(modifier.fillMaxWidth().height(height).clip(round).background(track)) {
        if (reached > 0f) Box(Modifier.fillMaxWidth(reached).height(height).clip(round).background(color))
    }
}

/** [GoalBar] on a [SwHeroCard], in the hero's inks; the part over the goal in a light green. */
@Composable
fun HeroProgress(fraction: Float, inks: HeroInks, modifier: Modifier = Modifier) =
    GoalBar(fraction, inks.number, HERO_OVER, inks.track, 8.dp, modifier)

/** Over the goal on the accent card: light enough on the light and the dark theme's hero. */
private val HERO_OVER = Color(0xFF7BE495)

/** A thin rounded bar from 0 to [fraction] in the accent over a faint track: how far a short list of steps is. */
@Composable
fun SwProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val f = fraction.coerceIn(0f, 1f)
    val shape = androidx.compose.foundation.shape.CircleShape
    Box(modifier.fillMaxWidth().height(4.dp).clip(shape).background(MaterialTheme.colorScheme.outline)) {
        if (f > 0f) Box(Modifier.fillMaxWidth(f).height(4.dp).clip(shape).background(MaterialTheme.colorScheme.primary))
    }
}

/** How many cards of the screen show their reading line now; the pull's circle stays away while any does. */
internal val LocalCardReadingLines = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.MutableIntState?> { null }

/** The one sign on a card whose data is read now: a thin moving line along its top edge, over the content, no words. */
@Composable
internal fun CardReadingLine() {
    val lines = LocalCardReadingLines.current
    androidx.compose.runtime.DisposableEffect(lines) {
        lines?.let { it.intValue++ }
        onDispose { lines?.let { it.intValue-- } }
    }
    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).testTag("card-reading"))
}

/**
 * Text inside in the stale ink ([io.github.excusemi.pulsesquared.theme.SwPalette.stale]) while [stale]: values kept
 * from an earlier read. Marks (rings, bars, switches) keep their colours. The ink fades back to normal once fresh.
 * A [Metric] inside adds the [StaleMark] beside its number ([LocalStale]).
 */
@Composable
fun StaleInk(stale: Boolean, content: @Composable () -> Unit) {
    val p = Sw.colors
    val scheme = MaterialTheme.colorScheme
    val spec = androidx.compose.animation.core.tween<Color>(STALE_FADE_MS)
    val fg by androidx.compose.animation.animateColorAsState(if (stale) p.stale else scheme.onSurface, spec, label = "stale-fg")
    val muted by androidx.compose.animation.animateColorAsState(if (stale) p.stale else scheme.onSurfaceVariant, spec, label = "stale-muted")
    val contentColor = androidx.compose.material3.LocalContentColor.current
    MaterialTheme(colorScheme = scheme.copy(onSurface = fg, onSurfaceVariant = muted, onBackground = fg)) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides when (contentColor) { scheme.onSurface -> fg; scheme.onSurfaceVariant -> muted; else -> contentColor },
            LocalStale provides stale,
        ) {
            Box(if (stale) Modifier.testTag("stale") else Modifier) { content() }
        }
    }
}

/** True inside a [StaleInk] that is stale: a [Metric] there shows the [StaleMark]. */
val LocalStale = androidx.compose.runtime.compositionLocalOf { false }

/** The small clock beside a value kept from an earlier read (said so to a screen reader), in the stale ink. Fresh values have none. */
@Composable
fun StaleMark(modifier: Modifier = Modifier) {
    Icon(
        androidx.compose.material.icons.Icons.Outlined.Schedule,
        contentDescription = stringResource(R.string.stale_mark),
        tint = Sw.colors.stale,
        modifier = modifier.size(14.dp).testTag("stale-mark"),
    )
}

/** How long stale values take to turn back to the normal ink. */
internal const val STALE_FADE_MS = 300

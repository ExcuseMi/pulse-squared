package io.github.excusemi.pulsesquared.ui.design

import io.github.excusemi.pulsesquared.R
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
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
 * The edge of a card: a hairline in the dark theme only; in the light theme the white fill on the grey page is
 * edge enough.
 */
@Composable
fun swCardBorder(): BorderStroke? =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null

/** Where the rows of a [GroupCard] tell it whether they start with an icon, so the hairline above can start at the text. */
internal class GroupRowSlot {
    var textStart by androidx.compose.runtime.mutableStateOf<Dp?>(null)
}

internal val LocalGroupRow = androidx.compose.runtime.staticCompositionLocalOf<GroupRowSlot?> { null }

/** Where the text of a [SwListRow] with an icon starts: padding, the 36 dp icon square, the gap. */
internal val ListRowTextStart = Space.inner + 36.dp + 14.dp

/**
 * A card: surface colour, a hairline in dark ([swCardBorder]), squared corners. Clickable when [onClick] is given.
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
                Column(
                    Modifier
                        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                        .padding(padding),
                    verticalArrangement = Arrangement.spacedBy(Space.row),
                    content = content,
                )
            }
            if (reading) CardReadingLine()
        }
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

/** The small clock beside a value kept from an earlier read ("Not read yet"), in the stale ink. Fresh values have none. */
@Composable
fun StaleMark(modifier: Modifier = Modifier) {
    Icon(
        androidx.compose.material.icons.Icons.Outlined.Schedule,
        contentDescription = stringResource(R.string.stale_not_read_yet),
        tint = Sw.colors.stale,
        modifier = modifier.size(14.dp).testTag("stale-mark"),
    )
}

/** How long stale values take to turn back to the normal ink. */
internal const val STALE_FADE_MS = 300

package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.theme.SwType

/**
 * One tile of a [TileGrid]: a page or an action of its own, a peer of the tiles beside it. [opens]: the tap goes to
 * another page in the app (the small arrow, as a list row has it). [modifier] carries the test tag and search target.
 */
class ActionTile(
    val title: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val subtitle: String? = null,
    val modifier: Modifier = Modifier,
    val opens: Boolean = true,
    /** Right after the title, on its line (the new version dot, a count). */
    val mark: (@Composable () -> Unit)? = null,
)

/**
 * Pages of equal weight as tiles, two beside each other: the icon on its accent badge, the title and one short line.
 * The two tiles of a row are as tall as the taller one; an odd last tile takes the full width, its icon beside its
 * words, and so does a pair with a text of more than two lines. Texts wrap in full, never cut.
 */
@Composable
fun TileGrid(tiles: List<ActionTile>, modifier: Modifier = Modifier) {
    val titleStyle = tileTitleStyle()
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        // Two beside each other only where every title's longest word fits a tile (a narrow phone, a large font
        // size, "Meldingspatronen"): else one under the other at full width, so no word is ever broken or cut.
        val room = with(androidx.compose.ui.platform.LocalDensity.current) { ((maxWidth - Space.gap) / 2 - Space.inner * 2).toPx() }
        val pairs = remember(tiles.map { it.title }, room, titleStyle) {
            tiles.all { tile -> tile.title.split(' ').all { w -> measurer.measure(w, titleStyle, softWrap = false, maxLines = 1).size.width <= room } }
        }
        // A tile keeps to two lines of title and two of subtitle: a pair with a longer text is two rows instead, so
        // the tiles of the grid stay compact and alike.
        val subStyle = MaterialTheme.typography.bodySmall
        val roomPx = room.toInt().coerceAtLeast(0)
        fun lines(text: String?, style: androidx.compose.ui.text.TextStyle) = if (text.isNullOrEmpty()) 0
            else measurer.measure(text, style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = roomPx)).lineCount
        fun compact(t: ActionTile) = lines(t.title, titleStyle) <= 2 && lines(t.subtitle, subStyle) <= 2
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
            tiles.chunked(if (pairs) 2 else 1).forEach { pair ->
                if (pair.size == 2 && pair.all { compact(it) }) TilePair(pair[0], pair[1]) else pair.forEach { WideTile(it) }
            }
        }
    }
}

/** Two tiles beside each other, both as tall as the taller one. */
@Composable
private fun TilePair(a: ActionTile, b: ActionTile) {
    val pair = listOf(a, b)
    // The probe is measured without the tiles' tags and taps: only the real ones are found and tapped.
    EqualRow(2, Space.gap) { i, probe -> Tile(if (probe) ActionTile(pair[i].title, pair[i].icon, {}, pair[i].subtitle, opens = pair[i].opens, mark = pair[i].mark?.let { { Spacer(Modifier.width(20.dp)) } }) else pair[i], Modifier) }
}

/**
 * [n] items beside each other at the same width, all as tall as the tallest: each is measured once at its width to
 * learn its height ([item] with probe = true, never placed), then drawn at the tallest one's.
 */
@Composable
private fun EqualRow(n: Int, gap: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, item: @Composable (index: Int, probe: Boolean) -> Unit) {
    androidx.compose.ui.layout.SubcomposeLayout(modifier.fillMaxWidth()) { c ->
        val g = gap.roundToPx()
        val w = ((c.maxWidth - g * (n - 1)) / n).coerceAtLeast(0)
        val h = subcompose("probe") { repeat(n) { androidx.compose.foundation.layout.Box(Modifier.clearAndSetSemantics { }) { item(it, true) } } }.maxOf { it.measure(androidx.compose.ui.unit.Constraints.fixedWidth(w)).height }
        val placed = subcompose("items") { repeat(n) { item(it, false) } }.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(w, h)) }
        layout(c.maxWidth, h) { placed.forEachIndexed { i, p -> p.placeRelative(i * (w + g), 0) } }
    }
}

@Composable
private fun tileTitleStyle() = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp, fontWeight = FontWeight.Medium)

@Composable
private fun TileSurface(tile: ActionTile, modifier: Modifier, content: @Composable () -> Unit) {
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface, border = swCardBorder()) {
        // The tile's own tag and search target sit on the part that takes the tap, as on a list row.
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().then(tile.modifier).clickable(onClick = tile.onClick)) { content() }
    }
}

@Composable
private fun TileIcon(tile: ActionTile) {
    val tint = MaterialTheme.colorScheme.primary
    IconBadge(tint, size = 40.dp) { Icon(tile.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp)) }
}

@Composable
private fun TileArrow() {
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
}

@Composable
private fun TileWords(tile: ActionTile) {
    if (tile.mark == null) Text(tile.title, style = tileTitleStyle())
    else Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tile.title, style = tileTitleStyle(), modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        tile.mark.invoke()
    }
    tile.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp)) }
}

@Composable
private fun Tile(tile: ActionTile, modifier: Modifier) {
    TileSurface(tile, modifier) {
        Column(Modifier.fillMaxSize().padding(Space.inner)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                TileIcon(tile)
                Spacer(Modifier.weight(1f))
                if (tile.opens) TileArrow()
            }
            Spacer(Modifier.height(14.dp))
            TileWords(tile)
        }
    }
}

@Composable
private fun WideTile(tile: ActionTile) {
    TileSurface(tile, Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(Space.inner), verticalAlignment = Alignment.CenterVertically) {
            TileIcon(tile)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) { TileWords(tile) }
            if (tile.opens) { Spacer(Modifier.width(8.dp)); TileArrow() }
        }
    }
}

/** One value of a [StatTiles] row: "Distance", "2.8", "km". */
class StatTile(val label: String, val value: String, val unit: String = "")

/**
 * Two or three small values beside each other under a hero card (distance, energy, active time): each on its own
 * small card, the label muted above the number. The unit goes under the number where both do not fit on one line.
 */
@Composable
fun StatTiles(tiles: List<StatTile>, modifier: Modifier = Modifier, stale: Boolean = false) {
    EqualRow(tiles.size, Space.row, modifier) { i, probe ->
        val t = tiles[i]
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface, border = swCardBorder()) {
            StaleInk(stale && !probe) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Metric(t.value, t.unit, style = SwType.medium, mark = false)
                }
            }
        }
    }
}

/** An empty page's one card: the page's icon on its badge and the line that says what comes and when. */
@Composable
fun EmptyCard(icon: ImageVector, text: String, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.primary) {
    SwCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(tint, size = 40.dp) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(14.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        }
    }
}

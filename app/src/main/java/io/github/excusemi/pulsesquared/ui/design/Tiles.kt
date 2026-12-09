package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** What a tap on a [SwTile] does: switch it, open its choices under its row, or run one action. */
enum class TileKind { TOGGLE, OPTIONS, ACTION }

/**
 * A quick settings tile: a rounded square with the icon, a short label under it and at most one small state line.
 * [active]: filled with the accent and the icon in ink on it; else the neutral raised surface. [badge]: a small mark at
 * the square's corner (a routine keeps the setting). [expanded]: an [TileKind.OPTIONS] tile whose choices show; outlined.
 * TalkBack reads [label] and [state] (and [note]) as one item, a switch with its state or a button that expands.
 * Not [enabled]: faded, taps do nothing, a long press still opens [onLongClick] (its page).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SwTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    state: String? = null,
    kind: TileKind = TileKind.ACTION,
    active: Boolean = false,
    enabled: Boolean = true,
    expanded: Boolean = false,
    badge: Boolean = false,
    /** Read by TalkBack after the state (the routine that keeps it). */
    note: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    /** The lines [state] may take before it ends in an ellipsis (a face with its items: two). */
    stateLines: Int = 1,
) {
    val described = listOfNotNull(label, state.takeIf { kind != TileKind.TOGGLE }, note).joinToString(", ")
    val expandedWord = androidx.compose.ui.res.stringResource(if (expanded) io.github.excusemi.pulsesquared.R.string.tile_expanded else io.github.excusemi.pulsesquared.R.string.tile_collapsed)
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(
                role = if (kind == TileKind.TOGGLE) Role.Switch else Role.Button,
                onClick = { if (enabled) onClick() },
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel,
            )
            .semantics {
                contentDescription = described
                if (kind == TileKind.TOGGLE) toggleableState = ToggleableState(active)
                if (kind == TileKind.OPTIONS) {
                    stateDescription = expandedWord
                    if (enabled) { if (expanded) collapse { onClick(); true } else expand { onClick(); true } }
                }
                if (!enabled) disabled()
            }
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.alpha(if (enabled) 1f else 0.38f)) {
            val fill = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest
            val ink = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            Box(
                Modifier.size(56.dp).clip(TileShape).background(fill)
                    .then(if (expanded) Modifier.border(BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface), TileShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(26.dp)) }
            if (badge) Box(
                Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(20.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface).padding(2.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.AutoMode, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(12.dp)) }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp).semantics { hideFromAccessibility() })
        if (state != null) Text(state, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = stateLines,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.semantics { hideFromAccessibility() })
    }
}

private val TileShape = RoundedCornerShape(18.dp)

/** The choices of an open [SwTile], right under its row: a raised card with the chips and actions. */
@Composable
fun SwTilePanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface, border = swCardBorder()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

/** One choice in a [SwTilePanel]: a chip, filled with the accent while [selected]. */
@Composable
fun SwTileChoice(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, enabled: Boolean = true) {
    FilterChip(selected = selected, enabled = enabled, onClick = { if (enabled) onClick() }, colors = swChipColors(), modifier = modifier,
        label = { Text(text, maxLines = 1, style = MaterialTheme.typography.labelMedium) })
}

/** The line of a [SwTilePanel] for a setting a routine keeps: the routine mark, "By routine X", and its action. */
@Composable
fun SwTileRoutineLine(line: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.AutoMode, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
            modifier = Modifier.weight(1f).padding(start = 6.dp))
        action?.invoke()
    }
}

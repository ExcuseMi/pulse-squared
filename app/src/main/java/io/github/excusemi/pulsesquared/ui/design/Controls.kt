package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.animation.AnimatedVisibility
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.theme.Sw

/**
 * The buttons, dialogs and notes of every screen. Screens use these, never Material's Card,
 * Button or TopAppBar themselves (UiComponentsOnlyTest): one look everywhere.
 */
enum class ButtonKind { FILLED, OUTLINED, TEXT }

/** A button: filled for the one main action, outlined for others, text for actions inside a row or a dialog. */
@Composable
fun SwButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.OUTLINED,
    enabled: Boolean = true,
    color: Color? = null,
    /** The work the button started runs: a small turning ring in it, and no second tap until it ends. */
    busy: Boolean = false,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val label = @Composable {
        if (busy) {
            CircularProgressIndicator(Modifier.size(14.dp).testTag("button-busy"), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (color != null && enabled) color else androidx.compose.ui.graphics.Color.Unspecified)
    }
    val enabled = enabled && !busy
    when (kind) {
        ButtonKind.FILLED -> Button(onClick, modifier, enabled, shape = MaterialTheme.shapes.small) { label() }
        ButtonKind.OUTLINED -> OutlinedButton(
            onClick, modifier, enabled, shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
        ) { label() }
        ButtonKind.TEXT -> TextButton(onClick, modifier, enabled, shape = MaterialTheme.shapes.small,
            contentPadding = if (icon != null) ButtonDefaults.TextButtonWithIconContentPadding else ButtonDefaults.TextButtonContentPadding) { label() }
    }
}

/** A text button (dialogs, small row actions). [color] for a destructive one. */
@Composable
fun SwTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color? = null, busy: Boolean = false,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null) = SwButton(text, onClick, modifier, ButtonKind.TEXT, enabled, color, busy, icon)

/**
 * A dialog: title, [body], a confirm text button and an optional dismiss one. [destructive] colours the confirm
 * button as an error ("Remove").
 */
@Composable
fun SwDialog(
    title: String?,
    onDismiss: () -> Unit,
    confirm: String,
    onConfirm: () -> Unit,
    dismiss: String? = null,
    onDismissButton: () -> Unit = onDismiss,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    extra: (@Composable () -> Unit)? = null,
    body: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Row {
                extra?.invoke()
                SwTextButton(confirm, onConfirm, enabled = confirmEnabled, color = if (destructive) MaterialTheme.colorScheme.error else null)
            }
        },
        dismissButton = dismiss?.let { { SwTextButton(it, onDismissButton) } },
        title = title?.let { { Text(it, style = MaterialTheme.typography.titleMedium) } },
        text = body,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
    )
}

/** A short explanation under a group: info icon, muted text, no card. [signal] for a warning. */
@Composable
fun InfoNote(text: String, modifier: Modifier = Modifier, signal: Boolean = false) {
    val color = if (signal) Sw.colors.signal else MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.Top) {
        Icon(if (signal) Icons.Filled.ErrorOutline else Icons.Outlined.Info, contentDescription = null, tint = color,
            modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Spacer(Modifier.width(8.dp))
        // Colour only on the icon: a warning's words stay in ink.
        Text(text, style = MaterialTheme.typography.bodySmall, color = if (signal) MaterialTheme.colorScheme.onSurface else color)
    }
}

/** Where an auto-saved change is: nothing to say, on its way to the watch, saved, or refused with a reason. */
sealed interface SaveState {
    data object Idle : SaveState
    data object Saving : SaveState
    data object Saved : SaveState
    data class Failed(val reason: String) : SaveState
}

/**
 * Rows in one card, a hairline between them, with an optional [title] above (the section label) and a [note]
 * under it. The group of every list of settings or links.
 */
@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    note: String? = null,
    rows: List<@Composable () -> Unit>,
    /** The rows' values are being read: a thin moving line along the top, nothing else ([SwCard]'s reading). A row kept from an earlier read says so itself ([RowText.stale]). */
    reading: Boolean = false,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        if (title != null) SectionLabel(title, Modifier.padding(top = 4.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            // Text in ink: surfaceContainer is surfaceVariant's color here, so Material's default would be the muted one.
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = swCardBorder(),
        ) { Box { Column {
            // A hairline between rows: from the text on when the rows on both sides start with an icon, else with the
            // same inset on both ends.
            val slots = androidx.compose.runtime.remember(rows.size) { List(rows.size) { GroupRowSlot() } }
            Column {
                rows.forEachIndexed { i, row ->
                    if (i > 0) {
                        val a = slots[i - 1].textStart
                        val b = slots[i].textStart
                        val start = if (a != null && b != null) maxOf(a, b) else Space.inner
                        Box(Modifier.fillMaxWidth().padding(start = start, end = Space.inner).height(1.dp)
                            .background(MaterialTheme.colorScheme.outline))
                    }
                    androidx.compose.runtime.CompositionLocalProvider(LocalGroupRow provides slots[i]) { row() }
                }
            }
        }
            if (reading) CardReadingLine()
        } }
        if (note != null) InfoNote(note)
    }
}

/**
 * A [GroupCard] for a long list: the rows are composed only as they scroll in, inside the card (its own scroll). A
 * hairline between rows starts at [hairlineStart] (where the rows' text starts), up to the inner edge. Give it a
 * bounded height (a weight). [initialIndex]: the row shown first when the card opens.
 */
@Composable
fun <T> LazyGroupCard(items: List<T>, modifier: Modifier = Modifier, hairlineStart: androidx.compose.ui.unit.Dp = Space.inner, listTag: String? = null, initialIndex: Int = 0, row: @Composable (T) -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = swCardBorder(),
    ) {
        val state = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = initialIndex.coerceIn(0, maxOf(0, items.size - 1)))
        androidx.compose.foundation.lazy.LazyColumn(if (listTag != null) Modifier.testTag(listTag) else Modifier, state = state) {
            items(items.size) { i ->
                if (i > 0) Box(Modifier.fillMaxWidth().padding(start = hairlineStart, end = Space.inner).height(1.dp)
                    .background(MaterialTheme.colorScheme.outline))
                row(items[i])
            }
        }
    }
}

/** A selected chip is filled with the accent: the selected state is one of the few places for it. */
@Composable
fun swChipColors() = androidx.compose.material3.FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.primary,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
)

/** A filter chip above a list: [selected] when its filter is on. */
@Composable
fun SwChip(text: String, selected: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.FilterChip(selected = selected, onClick = onClick, colors = swChipColors(),
        label = { Text(text, maxLines = 1, style = MaterialTheme.typography.labelMedium) })
}

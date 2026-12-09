package io.github.excusemi.pulsesquared.plugin.jsruntime

import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The runtime's pages in the look of the app's own (its SwScreen, SwCard, GroupCard and SwListRow, same sizes and
 * colours): a plugin cannot use the app's kit, so these follow it. The app draws the frame around them (SwFrame).
 */
internal object PageSpace {
    val gutter = 16.dp
    val gap = 12.dp
    val inner = 16.dp
    val row = 8.dp
}

/** The test tag of a page's title, the same as the app's top bar. */
internal const val TOP_BAR_TITLE_TAG = "top_bar_title"

/**
 * A page: the slim row with the back arrow, the title on its own line, then the scrolling content. [beta]: a plugin
 * still being tried out, its "Beta" mark after the title and one plain line under it.
 */
@Composable
internal fun PageScreen(title: String, onBack: () -> Unit, beta: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.jsruntime_back)) }
        }
        if (!beta) Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.fillMaxWidth().padding(horizontal = PageSpace.gutter).padding(top = 4.dp, bottom = PageSpace.row).testTag(TOP_BAR_TITLE_TAG),
        )
        else Column(Modifier.fillMaxWidth().padding(horizontal = PageSpace.gutter).padding(top = 4.dp, bottom = PageSpace.row)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f, fill = false).testTag(TOP_BAR_TITLE_TAG))
                Spacer(Modifier.width(8.dp))
                BetaMark()
            }
            Text(stringResource(R.string.jsruntime_beta_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp).testTag("beta-line"))
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PageSpace.gutter)
                .padding(bottom = PageSpace.gutter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
            verticalArrangement = Arrangement.spacedBy(PageSpace.gap),
            content = content,
        )
    }
}

/** "Beta" by a plugin's name: a quiet outlined label in ink, no colour (the app's BetaMark). */
@Composable
internal fun BetaMark(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.jsruntime_beta), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        modifier = modifier.testTag("beta-mark").border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline), MaterialTheme.shapes.extraSmall).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** A card: surface colour, one hairline, the app's corners. */
@Composable
internal fun PageCard(modifier: Modifier = Modifier, padding: Dp = PageSpace.inner, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(PageSpace.row), content = content)
    }
}

/** Rows in one card with a hairline between them, an optional [title] above (the section label) and a [note] under it. */
@Composable
internal fun PageGroup(title: String? = null, note: String? = null, modifier: Modifier = Modifier, rows: List<@Composable () -> Unit>) {
    if (rows.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PageSpace.row)) {
        if (title != null) PageLabel(title, Modifier.padding(top = 4.dp))
        PageCard(modifier, padding = 0.dp) {
            Column {
                rows.forEachIndexed { i, row ->
                    if (i > 0) Box(Modifier.fillMaxWidth().padding(start = PageSpace.inner).height(1.dp).background(MaterialTheme.colorScheme.outline))
                    row()
                }
            }
        }
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The small label above a group: caps, muted. */
@Composable
internal fun PageLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.fillMaxWidth())
}

/** The padded part of a group (texts, fields) between its rows; [vertical] smaller where blocks follow each other. */
@Composable
internal fun PageBlock(modifier: Modifier = Modifier, vertical: Dp = PageSpace.inner, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = PageSpace.inner, vertical = vertical), verticalArrangement = Arrangement.spacedBy(PageSpace.row), content = content)
}

/**
 * A row tapped as a whole: icon, title and a line under it, then [trailing] or a chevron when it does something. No
 * [onClick]: shown, not tappable (busy, nothing to do).
 */
@Composable
internal fun TapRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val enabled = onClick != null
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = PageSpace.inner, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            val tint = MaterialTheme.colorScheme.onSurface
            Box(Modifier.size(36.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.tertiaryContainer), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (enabled || trailing != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        } else if (enabled) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * A setting's row (the app's SettingRowFrame): its title and a line under it on the left, its control ([trailing]: a
 * switch, the value picked) on the right; a tap anywhere on the row does what [onClick] says.
 */
@Composable
internal fun SettingLine(title: String, subtitle: String?, onClick: () -> Unit, modifier: Modifier = Modifier, trailing: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = PageSpace.inner, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

/** A problem in words: a warning icon in the error colour, the text in ink (text carries no colour). */
@androidx.compose.runtime.Composable
internal fun ProblemText(
    text: String,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    style: androidx.compose.ui.text.TextStyle = androidx.compose.material3.MaterialTheme.typography.bodySmall,
) {
    androidx.compose.foundation.layout.Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.Top) {
        androidx.compose.material3.Icon(
            androidx.compose.material.icons.Icons.Filled.Warning, contentDescription = null,
            tint = androidx.compose.material3.MaterialTheme.colorScheme.error,
            modifier = androidx.compose.ui.Modifier.size(16.dp),
        )
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(6.dp))
        androidx.compose.material3.Text(text, style = style, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface)
    }
}

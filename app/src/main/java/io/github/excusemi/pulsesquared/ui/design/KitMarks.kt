package io.github.excusemi.pulsesquared.ui.design

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.theme.Sw

/** "Beta" after a plugin's name: a quiet outlined label in ink, no colour. */
@Composable
fun BetaMark(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.plugin_beta), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        modifier = modifier.testTag("beta-mark").border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline), MaterialTheme.shapes.extraSmall).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** The quiet "something new here" mark: an 8dp dot in the accent (a new version waits, on App settings and its About row). */
@Composable
fun NewDot(modifier: Modifier = Modifier) {
    Box(modifier.testTag(NEW_DOT_TAG).size(8.dp).clip(CircleShape).background(Sw.colors.accent))
}

const val NEW_DOT_TAG = "new-dot"

/** A ring from 0 to [fraction] (capped at 1) in [color] over a faint track; [content] sits in the middle. */
@Composable
fun ProgressRing(fraction: Float, color: Color, modifier: Modifier = Modifier, size: Dp = 112.dp, stroke: Dp = 10.dp, content: @Composable () -> Unit = {}) {
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = stroke.toPx()
            val arc = Size(this.size.width - w, this.size.height - w)
            val tl = Offset(w / 2, w / 2)
            drawArc(track, 0f, 360f, false, tl, arc, style = Stroke(w))
            val sweep = 360f * fraction.coerceIn(0f, 1f)
            if (sweep > 0f) drawArc(color, -90f, sweep, false, tl, arc, style = Stroke(w, cap = StrokeCap.Butt))
        }
        content()
    }
}

/** A thin bar from 0 to [fraction] in [color]. */
@Composable
fun ProgressBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).clip(MaterialTheme.shapes.extraSmall).background(color.copy(alpha = 0.16f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).background(color))
    }
}

/** A status line for problems only (waiting, failed): a signal-coloured dot, the text in ink on as many lines as it needs. */
@Composable
fun SignalLine(text: String, modifier: Modifier = Modifier) {
    // The whole text, wrapped: a problem cut to one line cannot be read (a Dutch one never fits a phone's width).
    val style = MaterialTheme.typography.bodySmall
    val dotTop = with(androidx.compose.ui.platform.LocalDensity.current) { ((style.lineHeight.toDp() - 8.dp) / 2).coerceAtLeast(0.dp) }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = dotTop).size(8.dp).clip(CircleShape).background(Sw.colors.signal))
        Spacer(Modifier.width(8.dp))
        Text(text, style = style, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * A problem in words (a value not accepted, a permission off, the watch lost): an error icon in the status colour,
 * the text in ink on as many lines as it needs. Text carries no colour; the icon does.
 */
@Composable
fun ProblemText(
    text: String,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodySmall,
    tint: Color = MaterialTheme.colorScheme.error,
) {
    val icon = with(androidx.compose.ui.platform.LocalDensity.current) { (style.lineHeight.toDp()).coerceIn(14.dp, 20.dp) }
    Row(modifier, verticalAlignment = Alignment.Top) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = tint, modifier = Modifier.size(icon))
        Spacer(Modifier.width(6.dp))
        Text(text, style = style, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Muted short text for an empty card ("No workouts yet"), three lines at most. */
@Composable
fun EmptyLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
}

package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType

/**
 * The night's recovery as one of 16 steps from the lowest "Very poor" to the highest "Very good". The watch's level (0
 * to 100, [NightRow.rechargeLevel]) is the place inside its status, never a score of its own: OK and Good have four
 * steps each, the other statuses two. Pure.
 */
object RecoverySteps {
    /** The steps of status 1 (very poor) to 6 (very good). */
    private val PER_STATUS = listOf(2, 2, 2, 4, 4, 2)
    const val COUNT = 16

    /** The step 0 to 15 of [level] inside [status]; null without a valid status or level. */
    fun of(status: Int?, level: Int?): Int? {
        if (status == null || level == null || status !in 1..PER_STATUS.size || level !in 0..100) return null
        val n = PER_STATUS[status - 1]
        // The upper edge belongs to the lower step: 50 is still the first half.
        val inside = (1..n).first { level * n <= 100 * it } - 1
        return PER_STATUS.take(status - 1).sum() + inside
    }

    /** The step of the verdict shown for [n]: only when that is the watch's own, the level belongs to its status. */
    fun of(v: Verdict?, n: NightRow): Int? = if (v?.source == VerdictSource.WATCH) of(v.status, n.rechargeLevel) else null
}

/**
 * [step] of [RecoverySteps] as the watch's ring: from the top clockwise the part reached in the sleep colour, the rest a
 * pale tint of it, a gap at each quarter. [word]: the verdict in the middle, a line per word, as large as it fits; null
 * on a small mark.
 */
@Composable
fun RecoveryRing(step: Int, size: Dp, modifier: Modifier = Modifier, word: String? = null) {
    val color = Sw.colors.sleep
    val rest = lerp(MaterialTheme.colorScheme.surfaceContainer, color, 0.25f)
    val description = stringResource(R.string.recovery_step, step + 1, RecoverySteps.COUNT)
    val width = size * if (word == null) 0.2f else 0.11f
    Box(modifier.size(size).testTag("recovery-ring").semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { recoveryRing(step, color, rest, width.toPx()) }
        if (word != null) {
            val lines = word.trim().split(' ')
            BasicText(
                lines.joinToString("\n"), Modifier.width(size * 0.68f),
                style = SwType.medium.copy(color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center, lineHeight = 1.15.em),
                softWrap = false, maxLines = lines.size,
                autoSize = TextAutoSize.StepBased(minFontSize = with(LocalDensity.current) { 9.dp.toSp() }, maxFontSize = with(LocalDensity.current) { 24.dp.toSp() }, stepSize = 0.5.sp),
            )
        }
    }
}

/** The ring of [RecoveryRing] over the whole (square) drawing, [stroke] wide: the part reached in [color], what is left in [rest]. */
internal fun DrawScope.recoveryRing(step: Int, color: Color, rest: Color, stroke: Float) {
    val at = Offset(stroke / 2, stroke / 2)
    val arc = Size(this.size.width - stroke, this.size.height - stroke)
    // The gap as an angle, the same width at every size.
    val gap = Math.toDegrees((this.size.width * 0.03f / (arc.width / 2)).toDouble()).toFloat()
    val reached = 360f * (step + 1) / RecoverySteps.COUNT
    repeat(4) { q ->
        val from = q * 90f + gap / 2
        val to = (q + 1) * 90f - gap / 2
        drawArc(rest, from - 90f, to - from, false, at, arc, style = Stroke(stroke))
        val end = minOf(to, reached)
        if (end > from) drawArc(color, from - 90f, end - from, false, at, arc, style = Stroke(stroke))
    }
}

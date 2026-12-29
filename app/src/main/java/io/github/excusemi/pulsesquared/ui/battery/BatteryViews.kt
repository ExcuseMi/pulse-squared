package io.github.excusemi.pulsesquared.ui.battery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.battery.BatteryTone
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryTexts
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwPalette
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.health.history.ChartTone

/**
 * The fill colour of a battery tone, from the validated palette: the palette's green, the battery's own amber, the error rose.
 * On the glyph's fill and the Battery page's level line; the outline and every text stay ink.
 */
@Composable
fun batteryToneColor(tone: BatteryTone): Color = batteryToneColor(tone, Sw.colors)

/** [batteryToneColor] of a palette, for a drawing outside the app's screens. */
fun batteryToneColor(tone: BatteryTone, p: SwPalette): Color = when (tone) {
    BatteryTone.GOOD -> p.steps
    BatteryTone.WARNING -> p.batteryWarn
    BatteryTone.CRITICAL -> p.heart
}

/** The tones up the axis of a level chart ([BatteryTone.ranges]) in their colours. */
@Composable
fun batteryChartTones(steps: Boolean, watchLow: Int?): List<ChartTone> =
    BatteryTone.ranges(steps, watchLow).map { (upTo, tone) -> ChartTone(upTo, batteryToneColor(tone)) }

/** [BatteryGlyph] of a battery as the screens show it: the H5600's bars ([BatteryNow.steps]), else a continuous fill. */
@Composable
fun BatteryGlyph(now: BatteryNow, modifier: Modifier = Modifier, width: Dp = 22.dp, ink: Color = MaterialTheme.colorScheme.onSurface, description: String? = null) =
    BatteryGlyph(now.percent, now.steps, modifier, width, now.family?.low, ink, description)

/** What a screen reader says for a glyph shown without words: "Watch battery 3 bars", "Watch battery 60%". */
@Composable
fun batterySpoken(percent: Int, steps: Boolean): String {
    val res = LocalContext.current.resources
    return res.getString(io.github.excusemi.pulsesquared.R.string.battery_watch_line, BatteryScale.text(res, percent, steps))
}

/**
 * A small battery: the outline in [ink], the fill in its tone's colour ([BatteryTone]). An H5600 ([steps]) fills its
 * gauge as the watch does, bars with a gap between them so the count reads ([BatteryScale.gauge]); another watch a
 * continuous fill by percent. Edges sit on whole pixels so the gaps stay sharp at every size. Shown without words (the
 * H5600's level is the glyph alone), [description] gives a screen reader the level ([batterySpoken]).
 */
@Composable
fun BatteryGlyph(percent: Int, steps: Boolean, modifier: Modifier = Modifier, width: Dp = 22.dp, watchLow: Int? = null, ink: Color = MaterialTheme.colorScheme.onSurface, description: String? = null) {
    val fillColor = batteryToneColor(BatteryTone.of(percent, steps, watchLow))
    Canvas(modifier.then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier).size(width, width * 0.5f)) { batteryGlyph(percent, steps, ink, fillColor) }
}

/** The glyph of [BatteryGlyph] over the whole drawing (twice as wide as high): the outline in [ink], the level in [fill]. */
internal fun DrawScope.batteryGlyph(percent: Int, steps: Boolean, ink: Color, fill: Color) {
    val stroke = size.height * 0.13f
    val nub = size.width * 0.1f
    val body = Size(size.width - nub - stroke, size.height - stroke)
    val r = CornerRadius(size.height * 0.2f)
    drawRoundRect(ink, Offset(stroke / 2, stroke / 2), body, r, style = Stroke(stroke))
    drawRoundRect(ink, Offset(size.width - nub, size.height * 0.3f), Size(nub, size.height * 0.4f), CornerRadius(nub / 2))
    val inset = stroke * 1.6f
    val full = body.width - 2 * inset + stroke
    val h = size.height - 2 * inset
    val corner = CornerRadius(stroke / 3)
    if (!steps) {
        val width = full * (percent.coerceIn(0, 100) / 100f)
        if (width > 0f) drawRoundRect(fill, Offset(inset, inset), Size(width.coerceAtLeast(stroke), h), CornerRadius(stroke / 2))
        return
    }
    val gauge = BatteryScale.gauge(percent)
    val left = kotlin.math.round(inset)
    val right = kotlin.math.round(inset + full)
    val top = kotlin.math.round(inset)
    val bottom = kotlin.math.round(inset + h)
    when {
        gauge.full -> drawRoundRect(fill, Offset(left, top), Size(right - left, bottom - top), corner)
        gauge.sliver -> drawRoundRect(fill, Offset(left, top), Size(kotlin.math.round(stroke).coerceAtLeast(1f), bottom - top), corner)
        else -> {
            // About 1 dp at the default 22 dp, wider with the glyph; at least one pixel.
            val gap = kotlin.math.round(size.width * 0.045f).coerceAtLeast(1f)
            val n = BatteryScale.BARS
            val bar = (right - left - gap * (n - 1)) / n
            for (i in 0 until gauge.bars) {
                val x0 = kotlin.math.round(left + i * (bar + gap))
                val x1 = kotlin.math.round(left + i * (bar + gap) + bar)
                drawRoundRect(fill, Offset(x0, top), Size(x1 - x0, bottom - top), corner)
            }
        }
    }
}

/**
 * The card at the top of Today while the battery is at or below its line ([BatteryNow.chargeNow]: 1 bar on an H5600): "Charge your watch: 12 %, about 3 days
 * left" (a solar watch: put it in the light), and why. A tap opens the Device tab.
 */
@Composable
fun LowBatteryCard(now: BatteryNow, onOpen: () -> Unit) {
    val res = LocalContext.current.resources
    SwCard(Modifier.testTag("low_battery_card"), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The H5600's level is the glyph alone ("Charge your watch"), a screen reader gets its word.
            BatteryGlyph(now, width = 34.dp, description = if (now.steps) batterySpoken(now.percent, true) else null)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(BatteryTexts.lowTitle(res, now, level = !now.steps), style = MaterialTheme.typography.titleSmall)
                Text(BatteryTexts.lowNote(res, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

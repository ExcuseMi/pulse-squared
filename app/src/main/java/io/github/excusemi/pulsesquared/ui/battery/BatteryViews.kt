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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.battery.BatteryLevel
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.battery.BatteryTexts
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.SwCard

/** The colour of a battery level: neutral, amber when low, red when it must be charged. */
@Composable
fun batteryColor(level: BatteryLevel, neutral: Color = MaterialTheme.colorScheme.onSurface): Color = when (level) {
    BatteryLevel.NORMAL -> neutral
    BatteryLevel.LOW -> Sw.colors.signal
    BatteryLevel.CRITICAL -> MaterialTheme.colorScheme.error
}

/** A small battery drawn with its fill: the outline and the fill in [color]. */
@Composable
fun BatteryGlyph(percent: Int, color: Color, modifier: Modifier = Modifier, width: Dp = 22.dp) {
    Canvas(modifier.size(width, width * 0.5f)) {
        val stroke = size.height * 0.13f
        val nub = size.width * 0.1f
        val body = Size(size.width - nub - stroke, size.height - stroke)
        val r = CornerRadius(size.height * 0.2f)
        drawRoundRect(color, Offset(stroke / 2, stroke / 2), body, r, style = Stroke(stroke))
        drawRoundRect(color, Offset(size.width - nub, size.height * 0.3f), Size(nub, size.height * 0.4f), CornerRadius(nub / 2))
        val inset = stroke * 1.6f
        val full = body.width - 2 * inset + stroke
        val fill = full * (percent.coerceIn(0, 100) / 100f)
        if (fill > 0f) drawRoundRect(color, Offset(inset, inset), Size(fill.coerceAtLeast(stroke), size.height - 2 * inset), CornerRadius(stroke / 2))
    }
}

/**
 * The card at the top of Today while the battery is at or below its red line: "Charge your watch: 12 %, about 3 days
 * left" (a solar watch: put it in the light), and why. A tap opens the Device tab.
 */
@Composable
fun LowBatteryCard(now: BatteryNow, onOpen: () -> Unit) {
    val res = LocalContext.current.resources
    val red = MaterialTheme.colorScheme.error
    SwCard(Modifier.testTag("low_battery_card"), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BatteryGlyph(now.percent, red, width = 34.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(BatteryTexts.lowTitle(res, now), style = MaterialTheme.typography.titleSmall, color = red)
                Text(BatteryTexts.lowNote(res, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

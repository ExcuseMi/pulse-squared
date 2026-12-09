package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The Pulse Squared mark: a heartbeat running through a rounded square in [color], the launcher glyph
 * (res/drawable/ic_launcher_foreground.xml) cut to its own box: x 20 to 88, y 27 to 81 of the icon's 108.
 */
@Composable
fun PulseSquaredMark(color: Color, modifier: Modifier = Modifier, width: Dp = 72.dp) {
    Canvas(modifier.size(width, width * (54f / 68f))) {
        val u = size.width / 68f
        fun x(v: Float) = (v - 20f) * u
        fun y(v: Float) = (v - 27f) * u
        val stroke = Stroke(width = 4.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val face = Path().apply {
            addRoundRect(RoundRect(x(30f), y(30f), x(78f), y(78f), CornerRadius(10f * u)))
        }
        drawPath(face, color, style = stroke)
        val line = Path().apply {
            moveTo(x(23f), y(56f)); lineTo(x(39f), y(56f)); lineTo(x(43.5f), y(48f)); lineTo(x(49f), y(67f))
            lineTo(x(55f), y(37f)); lineTo(x(60.5f), y(56f)); lineTo(x(85f), y(56f))
        }
        drawPath(line, color, style = stroke)
    }
}

/**
 * The watch drawing with the lower-left button (C) marked in [accent] and an arrow pressing it: the drawing of the
 * pairing steps.
 */
@Composable
fun PairingDrawing(accent: Color, modifier: Modifier = Modifier, colors: WatchColors = WatchColors.Earth, form: WatchForm = WatchForms.H5600) {
    val lcd = rememberLcdTime(ticking = true)
    val info = rememberLcdInfo(lcd)
    Canvas(modifier.size(120.dp, 120.dp)) {
        val u = size.width / 120f
        // The watch fills 104 of the 120 units, right of the arrow.
        translate(left = 16 * u, top = 8 * u) {
            scale(104f / 120f, pivot = Offset.Zero) { drawWatch(colors, Detail.LARGE, WatchButton.C, accent, form = form, lcd = lcd, lcdInfo = info) }
        }
        // Press arrow towards the lower-left button (C).
        val y = 8 * u + 104 * u * (buttonHeight(form, WatchButton.C) ?: LOWER_BUTTON_Y) / 100f
        val tip = 22 * u
        drawLine(accent, Offset(2 * u, y), Offset(tip, y), 3 * u, StrokeCap.Square)
        drawLine(accent, Offset(tip - 5 * u, y - 5 * u), Offset(tip, y), 3 * u, StrokeCap.Square)
        drawLine(accent, Offset(tip - 5 * u, y + 5 * u), Offset(tip, y), 3 * u, StrokeCap.Square)
    }
}

package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform

/** The traced LCD window on the 100-unit grid, less a margin the dots keep from its edge. */
private val LCD_INNER: Rect = WatchShapes.SCREEN.let { pts ->
    val xs = pts.filterIndexed { i, _ -> i % 2 == 0 }
    val ys = pts.filterIndexed { i, _ -> i % 2 == 1 }
    Rect(xs.min() + 1.5f, ys.min() + 1.4f, xs.max() - 1.5f, ys.max() - 1.4f)
}

/** Where a screen of [w] by [h] dots goes in the LCD window (100-unit grid): as large as fits, centred. */
internal fun lcdFit(w: Int, h: Int): Rect {
    val cell = minOf(LCD_INNER.width / w, LCD_INNER.height / h)
    val left = LCD_INNER.center.x - w * cell / 2
    val top = LCD_INNER.center.y - h * cell / 2
    return Rect(left, top, left + w * cell, top + h * cell)
}

/** Dots apart from this many pixels a dot; smaller, a run of lit dots is one bar (a gap would only grey it). */
private const val DOTS_FROM_PX = 2.5f
private const val GAP = 0.14f

/** The lit dots in dot units: one rectangle per run of a row, or per dot with a gap round it. */
internal fun DotFrame.toPath(apart: Boolean): Path = Path().apply {
    for (y in 0 until h) {
        var x = 0
        while (x < w) {
            if (!this@toPath[x, y]) { x++; continue }
            if (apart) {
                addRect(Rect(x + GAP, y + GAP, x + 1 - GAP, y + 1 - GAP)); x++
            } else {
                var e = x
                while (e < w && this@toPath[e, y]) e++
                addRect(Rect(x.toFloat(), y.toFloat(), e.toFloat(), y + 1f)); x = e
            }
        }
    }
}

/** [path] (in dot units) of a screen [w] dots wide, in [ink] where [lcdFit] puts it; [u] is one grid unit. */
private fun DrawScope.drawDotPath(path: Path, w: Int, h: Int, u: Float, ink: Color) {
    val r = lcdFit(w, h)
    val cell = r.width / w * u
    withTransform({ translate(r.left * u, r.top * u); scale(cell, cell, Offset.Zero) }) { drawPath(path, ink) }
}

private fun cellPx(w: Int, h: Int, u: Float): Float = lcdFit(w, h).width / w * u

/** One frame drawn now, uncached (drawings that draw the whole watch in one go, the pairing steps). */
internal fun DrawScope.drawDots(frame: DotFrame, u: Float, ink: Color) =
    drawDotPath(frame.toPath(cellPx(frame.w, frame.h, u) >= DOTS_FROM_PX), frame.w, frame.h, u, ink)

/** The LCD content of the illustration in one go: the full screen ([full]) or the big time. */
internal fun DrawScope.drawLcdScreen(ink: Color, u: Float, family: String?, t: LcdTime, info: LcdInfo, full: Boolean) {
    if (!full) { drawDots(LcdScreens.time(t), u, ink); return }
    val layout = LcdLayout.of(family)
    drawDots(LcdScreens.full(layout, t, info), u, ink)
    LcdScreens.seconds(layout, t)?.let { drawDots(it, u, ink) }
}

/**
 * The LCD over a drawing of the illustration's size, on layers of its own: the screen without seconds is built once a
 * minute (or when the data changes), the seconds each second, and the watch under them is never redrawn for either.
 * [lcdTime] and [lcdInfo] fixed (screenshots) or null for the phone's clock and the app's data.
 */
@Composable
internal fun LcdLayers(family: String?, ink: Color, full: Boolean, lcdTime: LcdTime?, lcdInfo: LcdInfo?) {
    val t = lcdTime ?: rememberLcdTime(ticking = true)
    val layout = LcdLayout.of(family)
    if (!full) {
        val minute = t.minuteOnly()
        val frame = remember(minute) { LcdScreens.time(minute) }
        DotLayer(frame, ink)
        return
    }
    val info = lcdInfo ?: rememberLcdInfo(t)
    val minute = t.minuteOnly()
    val frame = remember(layout, minute, info) { LcdScreens.full(layout, minute, info) }
    DotLayer(frame, ink)
    if (layout.seconds) {
        val second = t.second
        val secs = remember(layout, second) { LcdScreens.seconds(layout, t) }
        secs?.let { DotLayer(it, ink) }
    }
}

/** One frame on its own layer; its path is built once per frame and size. */
@Composable
private fun DotLayer(frame: DotFrame, ink: Color) {
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val u = size.width / 100f
        val path = frame.toPath(cellPx(frame.w, frame.h, u) >= DOTS_FROM_PX)
        onDrawBehind { drawDotPath(path, frame.w, frame.h, u, ink) }
    })
}

package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The four side buttons of a square watch: A upper-left, B upper-right, C lower-left, D lower-right. */
enum class WatchButton { A, B, C, D }

/**
 * The colours of one watch variant. [outline] separates the drawing from the page in both themes; [digits] are the
 * LCD's ink; [button] the side buttons; [accent] the bezel's lettering, shown as a plain bar; [frame] the line round the display.
 */
@Immutable
data class WatchColors(
    val case: Color,
    val bezel: Color,
    val band: Color,
    val dial: Color,
    val accent: Color,
    val button: Color,
    val digits: Color,
    val outline: Color,
    /** A metal bezel (GM-H5600, a metal-bezel variant): drawn brushed, with a sheen across it. */
    val metalBezel: Boolean = false,
    val frame: Color = accent,
    /** The frame line's bends are round ([FrameLine.BEND_ROUND]) rather than just softened. */
    val roundFrame: Boolean = false,
) {
    companion object {
        /** Earth two-tone: sand bezel, darker clay band, lavender accents on the face. The default. */
        val Earth = WatchColors(
            case = Color(0xFF3B332E), bezel = Color(0xFFB59E80), band = Color(0xFF7A6250),
            dial = Color(0xFF17181A), accent = Color(0xFFB9A3F0), button = Color(0xFF9B968F),
            digits = Color(0xFFE3E4E0), outline = Color(0xFF4A3D33),
        )

        /** Plain black resin with the family's inverted LCD. */
        val Black = WatchColors(
            case = Color(0xFF141416), bezel = Color(0xFF2B2B2F), band = Color(0xFF222225),
            dial = Color(0xFF17181A), accent = Color(0xFF8C8C94), button = Color(0xFF8E8E92),
            digits = Color(0xFFE3E4E0), outline = Color(0xFF5A5A62),
        )
    }
}

/**
 * How much a size can show: the flat icon below 60 dp (SMALL below 36 dp draws a heavier edge), the illustration from
 * 60 dp, so the Watch tab's 64 dp header shows the colour version (lit bezel, accent ring) as the Model page does.
 */
internal enum class Detail { SMALL, MEDIUM, LARGE }

internal fun detailFor(width: Dp): Detail = when {
    width < 36.dp -> Detail.SMALL
    width < 60.dp -> Detail.MEDIUM
    else -> Detail.LARGE
}

/**
 * A watch from the front in the shape of its [form] ([WatchForms]): the H5600 from shapes traced off a photo
 * ([WatchShapes], made by tools/watch-trace/trace_watch.py), every other family from its numbers ([drawForm]); no
 * lettering or logos. Below 60 dp a flat icon (outline, dark face, screen window); from 60 dp the illustration in the
 * variant's colours, lit from the top left. The H5600's LCD is a dot matrix: the big time from 60 dp, from 90 dp the
 * whole screen of [family]'s module ([LcdLayout]: the GBX-H5600's tide face, the plain face of the others) with the
 * app's data ([rememberLcdInfo]); it moves while on screen. [highlight] paints one button in [highlightColor].
 */
@Composable
fun WatchDrawing(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    colors: WatchColors = WatchColors.Earth,
    highlight: WatchButton? = null,
    highlightColor: Color = colors.accent,
    form: WatchForm = WatchForms.H5600,
    /** A fixed LCD content (screenshots); null reads [LocalLcdClock]. */
    lcdTime: LcdTime? = null,
    /** The H5600 family ([H5600Looks.family]) whose screen the LCD shows; null: the GBX-H5600's. */
    family: String? = null,
    /** Fixed LCD data (screenshots); null reads the app's ([rememberLcdInfo]). */
    lcdInfo: LcdInfo? = null,
) {
    val edge = MaterialTheme.colorScheme.onSurface
    val detail = detailFor(size)
    if (form.outline == CaseOutline.TRACED && detail == Detail.LARGE) {
        // The watch on one layer, the LCD's dots on their own: a tick redraws the dots only.
        Box(modifier.size(size)) {
            Canvas(Modifier.matchParentSize()) {
                drawWatch(colors, detailFor(this.size.width.toDp()), highlight, highlightColor, edge, form, lcdContent = false)
            }
            LcdLayers(family, colors.digits, full = lcdFull(size), lcdTime, lcdInfo)
        }
        return
    }
    val lcd = lcdTime ?: rememberLcdTime(ticking = detail == Detail.LARGE)
    Canvas(modifier.size(size)) {
        drawWatch(colors, detailFor(this.size.width.toDp()), highlight, highlightColor, edge, form, lcd)
    }
}

/** The whole LCD screen from this size; smaller illustrations show the big time only. */
internal fun lcdFull(width: Dp): Boolean = width >= 90.dp

/** Height of the lower buttons (C, D) on the 100-unit grid, for drawings that point at them. */
internal const val LOWER_BUTTON_Y = WatchShapes.LOWER_BUTTON_Y

/**
 * The line round the display: the box of the face recess drawn in by [INSET] on all four sides, its corners cut and
 * the bends rounded, so it is the same distance from the bezel everywhere and the same left and right. Measured on the
 * official pictures: the cut is a fifth of the line's height and the bends are soft ([CUT], [BEND]); on two metal
 * bezel versions the cut is a little larger and the bends clearly round ([CUT_ROUND], [BEND_ROUND]). [points] puts the
 * straight sides on whole pixels (an even stroke at every size and density).
 */
internal object FrameLine {
    const val INSET = 3.4f
    const val WIDTH = 1f

    /** The corner cut and the radius of a bend, as shares of the line's height. */
    const val CUT = 0.20f
    const val BEND = 0.05f
    const val CUT_ROUND = 0.22f
    const val BEND_ROUND = 0.13f

    /** The box of the face recess ([WatchShapes.BEZEL_INNER]) on the 100-unit grid. */
    val recess: Rect = box(WatchShapes.BEZEL_INNER)

    /** The box of the LCD window ([WatchShapes.SCREEN]); drawn with round corners of [LCD_CORNER] units, as the pictures show it. */
    val lcd: Rect = box(WatchShapes.SCREEN)
    const val LCD_CORNER = 1.8f

    private fun box(pts: FloatArray): Rect {
        val xs = pts.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = pts.filterIndexed { i, _ -> i % 2 == 1 }
        return Rect(xs.min(), ys.min(), xs.max(), ys.max())
    }

    /** The stroke in pixels at [u] pixels a unit: whole pixels, at least one. */
    fun stroke(u: Float): Float = maxOf(1f, Math.round(WIDTH * u).toFloat())

    /** The eight corners in pixels (x, y pairs, clockwise from the top left) in a drawing [width] pixels wide. */
    fun points(u: Float, width: Float, round: Boolean = false): FloatArray {
        val sw = stroke(u)
        // The middle of the stroke on a pixel centre (odd width) or a pixel edge (even), so its edges are sharp.
        fun snap(v: Float) = Math.round(v - sw / 2) + sw / 2
        val l = snap((recess.left + INSET) * u)
        val r = width - l
        val t = snap((recess.top + INSET) * u)
        val b = snap((recess.bottom - INSET) * u)
        val c = Math.round((if (round) CUT_ROUND else CUT) * (b - t)).toFloat()
        return floatArrayOf(l + c, t, r - c, t, r, t + c, r, b - c, r - c, b, l + c, b, l, b - c, l, t + c)
    }

    /** How far from a corner its bend starts, in pixels: the tangent of a circle of the bend's radius in a 135 degree corner. */
    fun bend(p: FloatArray, round: Boolean): Float = (if (round) BEND_ROUND else BEND) * (p[9] - p[1]) * 0.4142f

    /** The line as a path in pixels: [points] with each corner rounded over [bend] on both sides. */
    fun path(u: Float, width: Float, round: Boolean): Path = Path().apply {
        val p = points(u, width, round)
        val d = bend(p, round)
        val n = p.size / 2
        for (i in 0 until n) {
            val x = p[2 * i]; val y = p[2 * i + 1]
            val px = p[2 * ((i + n - 1) % n)]; val py = p[2 * ((i + n - 1) % n) + 1]
            val nx = p[2 * ((i + 1) % n)]; val ny = p[2 * ((i + 1) % n) + 1]
            val lp = kotlin.math.hypot(px - x, py - y); val ln = kotlin.math.hypot(nx - x, ny - y)
            val ix = x + (px - x) / lp * d; val iy = y + (py - y) / lp * d
            if (i == 0) moveTo(ix, iy) else lineTo(ix, iy)
            quadraticTo(x, y, x + (nx - x) / ln * d, y + (ny - y) / ln * d)
        }
        close()
    }
}

/** A closed path through [pts] (x, y pairs on the 100-unit grid). */
private fun shape(u: Float, pts: FloatArray) = Path().apply {
    moveTo(pts[0] * u, pts[1] * u)
    var i = 2
    while (i < pts.size) { lineTo(pts[i] * u, pts[i + 1] * u); i += 2 }
    close()
}

/** [p] moved by ([dx], [dy]) grid units. */
internal fun Path.moved(u: Float, dx: Float, dy: Float) = Path().apply { addPath(this@moved, Offset(dx * u, dy * u)) }

/**
 * Fills [shape] lit from the top left: a light rim on its upper-left edges [rim] units wide, a dark band [band] units
 * wide on its lower-right edges, [base] in between. [inverted] swaps light and dark, for a recess.
 */
internal fun DrawScope.litFill(shape: Path, u: Float, base: Color, light: Color, dark: Color, rim: Float, band: Float, inverted: Boolean = false) {
    val (upperLeft, lowerRight) = if (inverted) dark to light else light to dark
    clipPath(shape) {
        drawPath(shape, upperLeft)
        drawPath(shape.moved(u, rim, rim), lowerRight)
        clipPath(shape.moved(u, rim, rim)) { drawPath(shape.moved(u, -band, -band), base) }
    }
}

/**
 * Draws the watch in a square of [DrawScope.size] on a 100-unit grid: [form]'s numbers, or the traced [WatchShapes]. [edge] outlines
 * the icon so it stands off the page in both themes (the app passes the theme's text colour).
 */
internal fun DrawScope.drawWatch(
    c: WatchColors, detail: Detail, highlight: WatchButton?, highlightColor: Color, edge: Color = c.outline, form: WatchForm = WatchForms.H5600,
    lcd: LcdTime = LcdTime.Sample,
    /** The H5600's LCD: its family, data and whether the whole screen shows ([lcdFull]); [lcdContent] false leaves it empty. */
    lcdFamily: String? = null,
    lcdInfo: LcdInfo = LcdInfo.Sample,
    lcdFullScreen: Boolean = true,
    lcdContent: Boolean = true,
) {
    if (form.outline != CaseOutline.TRACED) { drawForm(form, c, detail, highlight, highlightColor, edge, lcd); return }
    if (detail == Detail.LARGE) {
        drawIllustration(c, highlight, highlightColor)
        if (lcdContent) drawLcdScreen(c.digits, size.width / 100f, lcdFamily, lcd, lcdInfo, lcdFullScreen)
    } else drawIcon(c, detail, highlight, highlightColor, edge)
}

/** The side buttons: metal stubs out of the guards at the traced heights, [highlight] larger in [highlightColor]. */
private fun DrawScope.drawButtons(c: WatchColors, u: Float, highlight: WatchButton?, highlightColor: Color, small: Boolean) {
    val at = mapOf(
        WatchButton.A to (true to WatchShapes.UPPER_BUTTON_Y), WatchButton.B to (false to WatchShapes.UPPER_BUTTON_Y),
        WatchButton.C to (true to WatchShapes.LOWER_BUTTON_Y), WatchButton.D to (false to WatchShapes.LOWER_BUTTON_Y),
    )
    at.forEach { (b, side) ->
        val (left, y) = side
        val hot = b == highlight
        if (small && !hot) return@forEach
        val reach = if (hot) 2.6f else 1.6f
        val h = if (hot) 6.4f else 4.4f
        val w = reach + 3f
        val l = if (left) WatchShapes.BUTTON_EDGE_X - reach else 100f - WatchShapes.BUTTON_EDGE_X + reach - w
        val r = CornerRadius(1.2f * u)
        drawRoundRect(if (hot) highlightColor else c.button, Offset(l * u, (y - h / 2) * u), Size(w * u, h * u), r)
        if (!hot) drawRect(lerp(c.button, Color.White, 0.45f), Offset((l + 0.4f) * u, (y - h / 2 + 0.6f) * u), Size((w - 0.8f) * u, 0.9f * u))
        drawRoundRect(c.outline, Offset(l * u, (y - h / 2) * u), Size(w * u, h * u), r, style = Stroke(0.8f * u))
    }
}

/**
 * The flat icon: the traced outline, the band stubs in the band colour and the case in the bezel colour, each with an
 * [edge] line, then the dark face and the screen window.
 */
private fun DrawScope.drawIcon(c: WatchColors, detail: Detail, highlight: WatchButton?, highlightColor: Color, edge: Color) {
    val u = size.width / 100f
    val heavy = detail == Detail.SMALL
    val outline = shape(u, WatchShapes.SILHOUETTE)
    val case = shape(u, WatchShapes.CASE)
    drawButtons(c, u, highlight, highlightColor, small = true)
    drawPath(outline, c.band)
    drawPath(case, c.bezel)
    drawPath(case, edge, style = Stroke((if (heavy) 3f else 2.2f) * u, join = StrokeJoin.Round))
    drawPath(outline, edge, style = Stroke((if (heavy) 4.5f else 3f) * u, join = StrokeJoin.Round))
    drawPath(shape(u, WatchShapes.BEZEL_INNER), c.case)
    val screen = shape(u, WatchShapes.SCREEN)
    drawPath(screen, c.dial)
    // An inverted display is as dark as the face round it: a light edge keeps the window readable.
    if (c.dial.luminance() < 0.3f) drawPath(screen, lerp(c.dial, c.digits, 0.6f), style = Stroke((if (heavy) 3f else 2.2f) * u, join = StrokeJoin.Round))
}

/** The illustration: band, case and guards, buttons, plates, face recess with its ring, the empty LCD. */
private fun DrawScope.drawIllustration(c: WatchColors, highlight: WatchButton?, highlightColor: Color) {
    val u = size.width / 100f
    val outline = Stroke(1.1f * u, join = StrokeJoin.Round)
    fun lighter(col: Color, f: Float) = lerp(col, Color.White, f)
    fun darker(col: Color, f: Float) = lerp(col, Color.Black, f)

    // Band stubs: the whole outline in the band colour (the case covers its middle), with the round marks on the ends.
    val silhouette = shape(u, WatchShapes.SILHOUETTE)
    litFill(silhouette, u, c.band, lighter(c.band, 0.18f), darker(c.band, 0.32f), 1.2f, 2f)
    val screws = WatchShapes.SCREWS
    for (i in screws.indices step 2) {
        val at = Offset(screws[i] * u, screws[i + 1] * u)
        drawCircle(darker(c.band, 0.45f), 2.1f * u, at)
        drawCircle(lighter(c.band, 0.12f), 1.3f * u, at + Offset(0.3f * u, 0.3f * u))
    }
    drawPath(silhouette, c.outline, style = outline)

    // Buttons under the guards, then the case: the guards a step below the bezel, the bezel lit with a crease round it.
    drawButtons(c, u, highlight, highlightColor, small = false)
    val case = shape(u, WatchShapes.CASE)
    val bezel = shape(u, WatchShapes.BEZEL)
    val shade = darker(c.bezel, 0.30f)
    val light = lighter(c.bezel, 0.30f)
    // A shadow of the case on the band below it.
    clipPath(silhouette) { clipPath(case, ClipOp.Difference) { drawPath(case.moved(u, 0.8f, 2.2f), darker(c.band, 0.4f)) } }
    litFill(case, u, darker(c.bezel, 0.1f), light, shade, 1.4f, 2.2f)
    litFill(bezel, u, c.bezel, light, shade, 1.2f, 2f)
    if (c.metalBezel) drawMetal(bezel, u, c.bezel)
    drawPath(bezel, darker(c.bezel, 0.45f), style = Stroke(0.6f * u, join = StrokeJoin.Round))
    drawPath(case, c.outline, style = outline)

    // The raised plates above and below the face, plain (no lettering).
    for (plate in listOf(WatchShapes.PLATE_TOP, WatchShapes.PLATE_BOTTOM)) {
        val p = shape(u, plate)
        litFill(p, u, lighter(c.bezel, 0.08f), lighter(c.bezel, 0.4f), darker(c.bezel, 0.25f), 0.8f, 1f)
        drawPath(p, darker(c.bezel, 0.4f), style = Stroke(0.5f * u))
    }
    // Where the lettering is, a plain bar in its colour.
    drawRoundRect(c.accent, Offset(37f * u, 17.6f * u), Size(26f * u, 2.2f * u), CornerRadius(0.6f * u))
    drawRoundRect(c.accent, Offset(35f * u, 78.8f * u), Size(30f * u, 3f * u), CornerRadius(0.6f * u))

    // The face: a recess in the bezel (shaded upper-left wall), the face plate with its coloured ring, then the LCD.
    val recess = shape(u, WatchShapes.BEZEL_INNER)
    litFill(recess, u, c.case, lighter(c.case, 0.12f), darker(c.case, 0.5f), 1.2f, 1.6f, inverted = true)
    val ring = FrameLine.path(u, size.width, c.roundFrame)
    drawPath(ring, lighter(c.case, 0.05f))
    drawPath(ring, c.frame, style = Stroke(FrameLine.stroke(u), join = StrokeJoin.Round))
    val screen = Path().apply {
        val r = FrameLine.lcd
        addRoundRect(androidx.compose.ui.geometry.RoundRect(r.left * u, r.top * u, r.right * u, r.bottom * u, CornerRadius(FrameLine.LCD_CORNER * u)))
    }
    drawPath(screen, darker(c.dial, 0.12f))
    clipPath(screen) { drawPath(screen.moved(u, 0.7f, 0.7f), c.dial) }
    drawPath(screen, lighter(c.dial, 0.25f), style = Stroke(0.7f * u, join = StrokeJoin.Round))
}

/**
 * Brushed metal over [shape] in [base]: a sheen running from the top left (light, base, dark, base, light) and fine
 * horizontal lines, so a steel bezel reads as metal next to resin of the same grey.
 */
private fun DrawScope.drawMetal(shape: Path, u: Float, base: Color) {
    clipPath(shape) {
        drawRect(androidx.compose.ui.graphics.Brush.linearGradient(
            0f to lerp(base, Color.White, 0.55f), 0.3f to base, 0.55f to lerp(base, Color.Black, 0.35f), 0.8f to base, 1f to lerp(base, Color.White, 0.4f),
            start = Offset(0f, 0f), end = Offset(size.width, size.height),
        ))
        var y = 0f
        while (y < 100f) {
            drawLine(lerp(base, Color.White, 0.25f).copy(alpha = 0.35f), Offset(0f, y * u), Offset(size.width, y * u), strokeWidth = 0.25f * u)
            y += 1.6f
        }
    }
}

/** The width of "10:58" drawn by [time] with digits [w] wide: four digits, two gaps and the colon's 1.6 gaps. */
internal fun timeWidth(w: Float): Float = 4 * w + 3.6f * (w * TIME_GAP)

private const val TIME_GAP = 0.45f

/**
 * The time [digits] ("10:58"; -1 a blank) in four segment digits from ([x], [y]), each [w] by [h] units, segments [t]
 * thick; returns where it ends.
 */
internal fun DrawScope.time(x: Float, y: Float, w: Float, h: Float, t: Float, color: Color, u: Float, digits: IntArray = LcdTime.Sample.timeDigits()): Float {
    val gap = w * TIME_GAP
    var cx = x
    listOf(digits[0], digits[1]).forEach { digit(it, cx, y, w, h, t, color, u); cx += w + gap }
    drawRect(color, Offset((cx - gap / 2 - t / 2) * u, (y + h * 0.3f) * u), Size(t * u, t * u))
    drawRect(color, Offset((cx - gap / 2 - t / 2) * u, (y + h * 0.65f) * u), Size(t * u, t * u))
    cx += gap * 0.6f
    listOf(digits[2], digits[3]).forEach { digit(it, cx, y, w, h, t, color, u); cx += w + gap }
    return cx - gap
}
/** Segments a..g of each digit: top, upper right, lower right, bottom, lower left, upper left, middle. */
private val SEGMENTS = listOf("abcdef", "bc", "abged", "abgcd", "fgbc", "afgcd", "afgedc", "abc", "abcdefg", "abcdfg", "abcefg") // 0-9, then 10 = A

/** Digit [n] (0 to 9, 10 an A; below 0 a blank) in segments. */
internal fun DrawScope.digit(n: Int, x: Float, y: Float, w: Float, h: Float, t: Float, color: Color, u: Float) {
    if (n >= 0) segments(SEGMENTS[n], x, y, w, h, t, color, u)
}

private fun DrawScope.segments(on: String, x: Float, y: Float, w: Float, h: Float, t: Float, color: Color, u: Float) {
    val half = h / 2
    fun bar(px: Float, py: Float, bw: Float, bh: Float) = drawRect(color, Offset(px * u, py * u), Size(bw * u, bh * u))
    on.forEach { seg ->
        when (seg) {
            'a' -> bar(x, y, w, t)
            'b' -> bar(x + w - t, y, t, half)
            'c' -> bar(x + w - t, y + half, t, half)
            'd' -> bar(x, y + h - t, w, t)
            'e' -> bar(x, y + half, t, half)
            'f' -> bar(x, y, t, half)
            'g' -> bar(x, y + half - t / 2, w, t)
            'h' -> bar(x + w / 2 - t / 2, y, t, half)
            'i' -> bar(x + w / 2 - t / 2, y + half, t, half)
        }
    }
}

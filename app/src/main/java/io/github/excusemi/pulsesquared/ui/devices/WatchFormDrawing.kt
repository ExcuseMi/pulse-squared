package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Where the parts of a [WatchForm] sit on the 100-unit square: the case as large as fits with room for the buttons, the
 * band through the middle from top to bottom, the face inside the bezel, the dial window.
 */
internal class FormLayout(val form: WatchForm) {
    val caseH = min(80f, 86f / form.ratio)
    val caseW = caseH * form.ratio
    val case = Rect(50f - caseW / 2, 50f - caseH / 2, 50f + caseW / 2, 50f + caseH / 2)
    val corner = form.corner * min(caseW, caseH)
    val bezelW = form.bezel * caseW
    val inner = case.deflate(bezelW)
    val innerCorner = if (form.outline == CaseOutline.OCTAGON) (corner - bezelW * 0.6f).coerceAtLeast(0f)
        else (corner - bezelW * 0.7f).coerceAtLeast(corner * 0.3f)
    val bandW = form.bandWidth * caseW
    val band = Rect(50f - bandW / 2, 0f, 50f + bandW / 2, 100f)
    val dial = form.dial.let { (x, y, w, h) -> Rect(case.left + x * caseW, case.top + y * caseH, case.left + (x + w) * caseW, case.top + (y + h) * caseH) }

    fun buttonY(b: FormButton) = case.top + b.at * caseH

    /** How far in from the case box the case edge is at height [y] (rounded and chamfered sides). */
    fun edgeInset(y: Float): Float = when (form.outline) {
        CaseOutline.ROUND -> {
            val dy = (y - case.center.y) / (caseH / 2)
            caseW / 2 * (1f - sqrt((1f - dy * dy).coerceAtLeast(0f)))
        }
        CaseOutline.OCTAGON -> {
            val fromEnd = min(y - case.top, case.bottom - y)
            (corner - fromEnd).coerceAtLeast(0f)
        }
        else -> 0f
    }
}

/** The height on the 100-unit grid of button [b] of [form], for drawings that point at it; null when it has none. */
internal fun buttonHeight(form: WatchForm, b: WatchButton): Float? =
    if (form.outline == CaseOutline.TRACED) (if (b == WatchButton.A || b == WatchButton.B) WatchShapes.UPPER_BUTTON_Y else WatchShapes.LOWER_BUTTON_Y)
    else FormLayout(form).let { l -> form.buttons.firstOrNull { it.name == b }?.let { l.buttonY(it) } }

/** The outline [o] in [r] (grid units) with corner or chamfer [corner], scaled by [u]. */
internal fun outlinePath(o: CaseOutline, r: Rect, corner: Float, u: Float): Path = Path().apply {
    val l = r.left * u; val t = r.top * u; val rt = r.right * u; val b = r.bottom * u; val c = corner * u
    when (o) {
        CaseOutline.ROUND -> addOval(Rect(l, t, rt, b))
        CaseOutline.OCTAGON -> {
            moveTo(l + c, t); lineTo(rt - c, t); lineTo(rt, t + c); lineTo(rt, b - c)
            lineTo(rt - c, b); lineTo(l + c, b); lineTo(l, b - c); lineTo(l, t + c); close()
        }
        CaseOutline.CUSHION -> {
            val bulge = min(rt - l, b - t) * 0.035f
            val cx = (l + rt) / 2; val cy = (t + b) / 2
            moveTo(l + c, t)
            quadraticTo(cx, t - bulge, rt - c, t); quadraticTo(rt, t, rt, t + c)
            quadraticTo(rt + bulge, cy, rt, b - c); quadraticTo(rt, b, rt - c, b)
            quadraticTo(cx, b + bulge, l + c, b); quadraticTo(l, b, l, b - c)
            quadraticTo(l - bulge, cy, l, t + c); quadraticTo(l, t, l + c, t); close()
        }
        else -> addRoundRect(RoundRect(Rect(l, t, rt, b), CornerRadius(c)))
    }
}

private fun lighter(col: Color, f: Float) = lerp(col, Color.White, f)
private fun darker(col: Color, f: Float) = lerp(col, Color.Black, f)

/** The hands and digits on [dial]: dark on a light dial, light on a dark one. */
internal fun ink(dial: Color): Color =
    if (dial.luminance() < 0.3f) lerp(dial, Color.White, 0.88f) else lerp(dial, Color(0xFF141414), 0.85f)

/** Any [WatchForm] but the traced one: the flat icon below 60 dp, the lit illustration from 60 dp with [lcd] on a digital dial. */
internal fun DrawScope.drawForm(form: WatchForm, c: WatchColors, detail: Detail, highlight: WatchButton?, highlightColor: Color, edge: Color, lcd: LcdTime = LcdTime.Sample) {
    val u = size.width / 100f
    val l = FormLayout(form)
    val case = outlinePath(form.outline, l.case, l.corner, u)
    val inner = outlinePath(form.outline, l.inner, l.innerCorner, u)
    val band = Path().apply { addRoundRect(RoundRect(Rect(l.band.left * u, l.band.top * u, l.band.right * u, l.band.bottom * u), CornerRadius(3f * u))) }
    val large = detail == Detail.LARGE
    if (!large) {
        val heavy = detail == Detail.SMALL
        val silhouette = Path.combine(PathOperation.Union, band, case)
        drawFormButtons(l, c, u, highlight, highlightColor, small = true)
        drawPath(silhouette, c.band)
        drawPath(case, c.bezel)
        drawPath(case, edge, style = Stroke((if (heavy) 3f else 2.2f) * u, join = StrokeJoin.Round))
        drawPath(silhouette, edge, style = Stroke((if (heavy) 4.5f else 3f) * u, join = StrokeJoin.Round))
        drawPath(inner, c.case)
        drawDialWindow(l, c, u, large = false)
        if (form.dialType != DialType.DIGITAL) drawHands(l, c, u, large = false)
        return
    }

    // Band, with links on metal, its outline.
    litFill(band, u, c.band, lighter(c.band, 0.18f), darker(c.band, 0.32f), 1.2f, 2f)
    if (form.bandLinks) {
        var y = 3f
        while (y < 100f) {
            if (y < l.case.top || y > l.case.bottom) drawLine(darker(c.band, 0.3f), Offset(l.band.left * u, y * u), Offset(l.band.right * u, y * u), 0.6f * u)
            y += 5.5f
        }
    }
    drawPath(band, c.outline, style = Stroke(1.1f * u, join = StrokeJoin.Round))

    // Buttons under the case, the case's shadow on the band, the case lit from the top left, a crease inside its edge.
    drawFormButtons(l, c, u, highlight, highlightColor, small = false)
    clipPath(band) { clipPath(case, ClipOp.Difference) { drawPath(case.moved(u, 0.8f, 2.2f), darker(c.band, 0.4f)) } }
    val shine = if (form.metal) 0.5f else 0.3f
    val shade = if (form.metal) 0.42f else 0.3f
    litFill(case, u, c.bezel, lighter(c.bezel, shine), darker(c.bezel, shade), 1.4f, 2.2f)
    val crease = outlinePath(form.outline, l.case.deflate(1.8f), (l.corner - 1.2f).coerceAtLeast(0f), u)
    drawPath(crease, darker(c.bezel, 0.4f), style = Stroke(0.5f * u, join = StrokeJoin.Round))
    drawPath(case, c.outline, style = Stroke(1.1f * u, join = StrokeJoin.Round))
    if (form.screws > 0) drawScrews(l, c, u)

    // The face in the bezel: a recess with its accent ring, then the dial and what it shows.
    litFill(inner, u, c.case, lighter(c.case, 0.12f), darker(c.case, 0.5f), 1.2f, 1.6f, inverted = true)
    if (form.dialType == DialType.DIGITAL) {
        val ring = outlinePath(form.outline, l.inner.deflate(1.6f), (l.innerCorner - 1f).coerceAtLeast(0f), u)
        drawPath(ring, c.accent, style = Stroke(0.9f * u, join = StrokeJoin.Round))
    }
    drawDialWindow(l, c, u, large = true)
    when (form.dialType) {
        DialType.DIGITAL -> drawTime(l.dial, ink(c.dial), u, lcd)
        DialType.ANALOG -> { drawTicks(l, c, u); drawHands(l, c, u, large = true) }
        DialType.COMBI -> {
            drawTicks(l, c, u)
            val d = l.dial
            val win = Rect(d.center.x - d.width * 0.24f, d.center.y + d.height * 0.12f, d.center.x + d.width * 0.24f, d.center.y + d.height * 0.32f)
            drawRect(darker(c.dial, 0.35f), Offset(win.left * u, win.top * u), Size(win.width * u, win.height * u))
            drawRect(lighter(c.dial, 0.3f), Offset(win.left * u, win.top * u), Size(win.width * u, win.height * u), style = Stroke(0.4f * u))
            drawTime(win, ink(c.dial), u, lcd, seconds = false)
            drawHands(l, c, u, large = true)
        }
    }
}

/** The dial: a rectangle or a circle in the dial colour, lit like the H5600's LCD in the illustration. */
private fun DrawScope.drawDialWindow(l: FormLayout, c: WatchColors, u: Float, large: Boolean) {
    val d = l.dial
    val p = Path().apply {
        val r = Rect(d.left * u, d.top * u, d.right * u, d.bottom * u)
        if (l.form.dialRound) addOval(r) else addRoundRect(RoundRect(r, CornerRadius(1f * u)))
    }
    if (!large) { drawPath(p, c.dial); return }
    drawPath(p, darker(c.dial, 0.12f))
    clipPath(p) { drawPath(p.moved(u, 0.7f, 0.7f), c.dial) }
    drawPath(p, lighter(c.dial, 0.25f), style = Stroke(0.7f * u, join = StrokeJoin.Round))
}

/** Twelve marks round a round dial, the four quarters longer. */
private fun DrawScope.drawTicks(l: FormLayout, c: WatchColors, u: Float) {
    val d = l.dial
    val r = d.width / 2
    val col = ink(c.dial)
    for (i in 0 until 12) {
        val a = Math.toRadians(i * 30.0)
        val major = i % 3 == 0
        val r0 = r * (if (major) 0.74f else 0.82f)
        val r1 = r * 0.93f
        fun at(rr: Float) = Offset((d.center.x + rr * sin(a).toFloat()) * u, (d.center.y - rr * cos(a).toFloat()) * u)
        drawLine(col, at(r0), at(r1), (if (major) 1.6f else 0.8f) * u)
    }
}

/** Hands at 10:08 (seconds in the accent colour in the illustration); thick and short in the icon. */
private fun DrawScope.drawHands(l: FormLayout, c: WatchColors, u: Float, large: Boolean) {
    val d = l.dial
    val r = d.width / 2
    val col = ink(c.dial)
    val centre = Offset(d.center.x * u, d.center.y * u)
    fun hand(deg: Double, len: Float, w: Float, color: Color) {
        val a = Math.toRadians(deg)
        drawLine(color, centre, Offset((d.center.x + len * sin(a).toFloat()) * u, (d.center.y - len * cos(a).toFloat()) * u), w * u, StrokeCap.Round)
    }
    if (large) {
        hand(304.0, r * 0.52f, 2.2f, col)
        hand(48.0, r * 0.78f, 1.5f, col)
        hand(200.0, r * 0.84f, 0.6f, c.accent)
        drawCircle(col, 1.6f * u, centre)
    } else {
        hand(304.0, r * 0.5f, r * 0.16f, col)
        hand(48.0, r * 0.72f, r * 0.12f, col)
    }
}

/** Four screws on the bezel's corners (diagonals of the case). */
private fun DrawScope.drawScrews(l: FormLayout, c: WatchColors, u: Float) {
    val inset = l.bezelW * 0.5f + l.corner * 0.3f
    val rr = l.bezelW * 0.26f
    listOf(l.case.left + inset to l.case.top + inset, l.case.right - inset to l.case.top + inset,
        l.case.left + inset to l.case.bottom - inset, l.case.right - inset to l.case.bottom - inset).forEach { (x, y) ->
        val at = Offset(x * u, y * u)
        drawCircle(darker(c.bezel, 0.35f), rr * u, at)
        drawCircle(lighter(c.bezel, 0.25f), rr * 0.7f * u, at + Offset(-0.2f * u, -0.2f * u))
        drawLine(darker(c.bezel, 0.45f), at + Offset(-rr * 0.6f * u, 0f), at + Offset(rr * 0.6f * u, 0f), 0.35f * u)
    }
}

/** The side buttons and crown, from the case edge outward; [highlight] larger in [highlightColor]. */
private fun DrawScope.drawFormButtons(l: FormLayout, c: WatchColors, u: Float, highlight: WatchButton?, highlightColor: Color, small: Boolean) {
    for (b in l.form.buttons) {
        val hot = b.name != null && b.name == highlight
        if (small && !hot && !b.crown) continue
        val y = l.buttonY(b)
        val inset = l.edgeInset(y)
        val reach = (if (b.crown) 3.4f else 1.8f) + if (hot) 1f else 0f
        val h = b.size * l.caseH * (if (hot) 1.4f else 1f)
        val w = reach + 3f + inset
        val left = if (b.left) l.case.left + inset - reach else l.case.right - inset + reach - w
        val r = CornerRadius((if (b.crown) 1.6f else 1.2f) * u)
        drawRoundRect(if (hot) highlightColor else c.button, Offset(left * u, (y - h / 2) * u), Size(w * u, h * u), r)
        if (!hot && !small) drawRect(lerp(c.button, Color.White, 0.45f), Offset((left + 0.4f) * u, (y - h / 2 + 0.6f) * u), Size((w - 0.8f) * u, 0.9f * u))
        drawRoundRect(c.outline, Offset(left * u, (y - h / 2) * u), Size(w * u, h * u), r, style = Stroke(0.8f * u))
    }
}

/** The time of [lcd] ("10:58", and the seconds "28" with the date above when [seconds]) in segment digits, as large as fits [r]. */
private fun DrawScope.drawTime(r: Rect, color: Color, u: Float, lcd: LcdTime, seconds: Boolean = true) {
    val th = r.height * (if (seconds) 0.5f else 0.66f)
    val extra = if (seconds) 0.35f + 2 * 0.5f + 0.2f else 0f
    val w = min(th * 0.55f, r.width * 0.86f / (timeWidth(1f) + extra))
    val total = timeWidth(w) + extra * w
    val x = r.center.x - total / 2
    val y = if (seconds) r.top + r.height * 0.36f else r.center.y - th / 2
    if (seconds) {
        // The date ("25-2") on a short top line, right-aligned over the seconds.
        val sw = w * 0.5f
        val sh = r.height * 0.16f
        val date = lcd.dateDigits()
        var dx = r.center.x + total / 2 - sw * (date.sumOf { if (it < 0) 1.0 else 1.4 }.toFloat() - 0.6f)
        date.forEach { n ->
            if (n < 0) drawRect(color, Offset(dx * u, (r.top + r.height * 0.1f + sh / 2 - sw * 0.15f) * u), Size(sw * 0.7f * u, sw * 0.3f * u))
            else digit(n, dx, r.top + r.height * 0.1f, sw, sh, sw * 0.3f, color, u)
            dx += if (n < 0) sw else sw * 1.4f
        }
    }
    val end = time(x, y, w, th, w * 0.3f, color, u, lcd.timeDigits())
    if (seconds) {
        val sec = w * 0.5f
        val sy = y + th * 0.35f
        val (s1, s2) = lcd.secondDigits()
        digit(s1, end + w * 0.35f, sy, sec, th * 0.65f, sec * 0.32f, color, u)
        digit(s2, end + w * 0.35f + sec + w * 0.2f, sy, sec, th * 0.65f, sec * 0.32f, color, u)
    }
}

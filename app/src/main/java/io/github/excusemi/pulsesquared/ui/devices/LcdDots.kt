package io.github.excusemi.pulsesquared.ui.devices

/**
 * A dot glyph: [w] by [h] dots, row by row, packed six dots to a base64 character (the TRMNL LCD Watch plugin's
 * encoding, where these come from).
 */
class Glyph(val w: Int, val h: Int, private val packed: String) {
    /** Lit dots, row by row; decoded once. */
    val dots: BooleanArray by lazy {
        val out = BooleanArray(w * h)
        var i = 0
        for (c in packed) {
            val v = B64.indexOf(c)
            for (b in 5 downTo 0) { if (i < out.size) out[i] = (v shr b) and 1 == 1; i++ }
        }
        out
    }

    fun lit(x: Int, y: Int): Boolean = dots[y * w + x]

    private companion object {
        const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    }
}

/** A glyph at its own place on the 144 x 91 screen of module 3586. */
class Mark(val x: Int, val y: Int, val g: Glyph)

/**
 * The dot matrix fonts and marks of module 3586 (GBX-H5600), from the operation guide's screen images: big time digits,
 * date digits, the small digits of the sunrise and sunset times, bold capitals for the weekday, and the marks.
 */
object LcdFont {
    val BIG: Map<Char, Glyph> = mapOf(
        '1' to Glyph(7, 22, "Pv//8ePHjx48ePHjx48ePHjx48"),
        '0' to Glyph(14, 22, "P/H/7/////A/wP8D/A/wP8D/A/wP8D/A/wP8D/A/wP////9/+P/A"),
        '5' to Glyph(14, 22, "//////////ADwA8APAD/4//H/4//ADwA8AP8D/A/wP////9/+P/A"),
        '8' to Glyph(14, 22, "P/H/7/////A/wP8D/A/wP//3/4/8f/vA/wP8D/A/wP////9/+P/A"),
        '6' to Glyph(14, 22, "P/H/7/////A/wP8APAD/4//P/7//8D/A/wP8D/A/wP////9/+P/A"),
        '7' to Glyph(14, 22, "//////////B/wf8H/D4A+APgHwB8AfAPgD4A+AfAHwB8A+APgD4A"),
        '9' to Glyph(14, 22, "P/H/7/////A/wP8D/A/wP8D//9//P/x/8APAD/A/wP////9/+P/A"),
        '3' to Glyph(14, 22, "P/H/7/////A/wPADwA8P/D/g/4P/ADwA8AP8D/A/wP////9/+P/A"),
        '2' to Glyph(14, 22, "P/H/7/////A/wPADwA8f/P/3/7/88APADwA8APADwA/////////w"),
        '4' to Glyph(14, 22, "8D/A/wP8D/A/wP8D/A/wP/////////wA8APADwA8APADwA8APADw"),
    )
    val DATE: Map<Char, Glyph> = mapOf(
        '6' to Glyph(10, 15, "f7/+H4fgOA/7/+H4fh+H4f/3+"),
        '3' to Glyph(10, 15, "f7/+H4cBwHH4fwHAcB+H4f/3+"),
        '0' to Glyph(10, 15, "f7/+H4fh+H4fh+H4fh+H4f/3+"),
        '5' to Glyph(10, 15, "///+A4DgOA/5/wHAcB+H4f/3+"),
        '/' to Glyph(11, 15, "AGAcAwDAOAYBgHAMAwDgGAYBwDAA"),
        '1' to Glyph(5, 15, "f/5znOc5znOc4"),
        '2' to Glyph(10, 15, "f7/+H4cBwHf//uA4DgOA4D///"),
        '4' to Glyph(10, 15, "4fh+H4fh+H/////AcBwHAcBwH"),
        '7' to Glyph(10, 15, "/////4/j+OA4HgeDwPB4HgeB4"),
        '8' to Glyph(10, 15, "f7///4fh+H/9/n+4fh+H///3+"),
        '9' to Glyph(10, 15, "f7///4fh+H4f/3/P8B+H///3+"),
    )
    val SUN: Map<Char, Glyph> = mapOf(
        '0' to Glyph(7, 9, "ff8ePHjx/3w"),
        '2' to Glyph(7, 9, "//8YP/gwf/4"),
        '3' to Glyph(7, 9, "//8YM+Dx//4"),
        '4' to Glyph(7, 9, "PHm2bNm//ww"),
        '5' to Glyph(7, 9, "//8GD+Dx//4"),
        '8' to Glyph(7, 9, "//8eP/jx//4"),
        '9' to Glyph(7, 9, "//8eP+DBv34"),
        '1' to Glyph(4, 9, "/zMzMz"),
        '6' to Glyph(7, 9, "/fsGD/jx//4"),
        '7' to Glyph(7, 9, "//8YMMGGDBg"),
        ':' to Glyph(2, 11, "A8PA"),
    )
    val BOLD: Map<Char, Glyph> = mapOf(
        'R' to Glyph(8, 9, "/v/Dw/7YzMbD"),
        'U' to Glyph(8, 9, "w8PDw8PDw/9+"),
        'N' to Glyph(8, 9, "w+Pj89vPx8fD"),
        'S' to Glyph(8, 9, "f//AwH4DA//+"),
        'O' to Glyph(8, 9, "fv/Dw8PDw/9+"),
        'T' to Glyph(8, 9, "//8YGBgYGBgY"),
        'E' to Glyph(8, 9, "///AwP7AwP//"),
        'D' to Glyph(8, 9, "/v/Dw8PDw//+"),
        'H' to Glyph(8, 9, "w8PD///Dw8PD"),
        'F' to Glyph(8, 9, "///AwP7+wMDA"),
        'A' to Glyph(8, 9, "PH5mw8P//8PD"),
        'I' to Glyph(4, 9, "/2Zmb/"),
        'M' to Glyph(10, 9, "4fz97zPM8zwPA8D"),
        'W' to Glyph(10, 9, "zPM8zzPM8zzP/3O"),
        // Drawn in the same style for the weekdays in Spanish, French and Italian.
        'L' to Glyph(8, 9, "wMDAwMDAwP//"),
        'J' to Glyph(8, 9, "AwMDAwMDw/9+"),
        'V' to Glyph(8, 9, "w8PDw2ZmPDwY"),
        'B' to Glyph(8, 9, "/v/Dw/7Dw//+"),
        'G' to Glyph(8, 9, "f//AwM/Dw/9+"),
    )
    val RISE = Mark(10, 1, Glyph(7, 11, "fd8cm73xybv98"))
    val SET = Mark(74, 1, Glyph(7, 11, "ff7snH3uycfd8"))
    val PS = Mark(20, 6, Glyph(4, 5, "6eiA"))
    val PB = Mark(2, 55, Glyph(6, 7, "+zz+www"))
    val COLON = Mark(38, 54, Glyph(4, 13, "b/9gAG//Y"))
    val SNZ = Mark(41, 75, Glyph(15, 5, "dF8MhZUQpk5F4"))
    val ALM = Mark(41, 81, Glyph(15, 5, "ZCMob9CsoVl6I"))
    val BT = Mark(65, 77, Glyph(5, 9, "IariOqYg"))
    val MSG = Mark(81, 77, Glyph(13, 9, "f/f//////////f/DABAA"))
    val BAT = Mark(9, 75, Glyph(27, 12, "f///EAAAEgAAAkAAAGgAAA8AAAHgAAA8AAAHgAAA0AAAEgAAAj///4"))
    /** The battery gauge by level: HIGH, 4, 3, 2, 1, LOW. */
    val BATTERY: List<Mark> = listOf(
        Mark(9, 75, Glyph(27, 12, "f///EAAAEgAAAlFzkWokii9EkEXvku+9EkUXokii1Fz0UgAAAj///4")),
        Mark(9, 75, Glyph(27, 12, "f///EAAAEgAAAk973mnve88973nnve88973nnve80AAAEgAAAj///4")),
        Mark(9, 75, Glyph(27, 12, "f///EAAAEgAAAk97ymnveo897ynnveo897ynnveo0AAAEgAAAj///4")),
        Mark(9, 75, Glyph(27, 12, "f///EAAAEgAAAk96imnvKo896innvKo896innvKo0AAAEgAAAj///4")),
        Mark(9, 75, Glyph(27, 12, "f///EAAAEgAAAk8qimnqKo88qinnqKo88qinnqKo0AAAEgAAAj///4")),
        Mark(9, 75, Glyph(27, 12, "f///EAAAEgAAAkQORGiCKI8QRVHiCKo8QRVHiCJQ0fOKEgAAAj///4")),
    )

    /** The slash of a date in the small digits ("6/30" on the top row of module 3516), one dot per row: 5 by 9 dots. */
    val SLASH = Glyph(5, 9, "CIRCIRCA")
}

/**
 * A screen of [w] by [h] dots. [dropped] counts dots set outside it, so a layout test can tell a mark ran off the
 * screen.
 */
class DotFrame(val w: Int, val h: Int) {
    val dots = BooleanArray(w * h)
    var dropped = 0
        private set

    operator fun get(x: Int, y: Int): Boolean = x in 0 until w && y in 0 until h && dots[y * w + x]

    fun set(x: Int, y: Int) {
        if (x in 0 until w && y in 0 until h) dots[y * w + x] = true else dropped++
    }

    /** [g] with its top left at ([x], [y]), each dot [scale] by [scale] dots. */
    fun glyph(g: Glyph, x: Int, y: Int, scale: Int = 1) {
        for (r in 0 until g.h) for (c in 0 until g.w) if (g.lit(c, r)) block(x + c * scale, y + r * scale, scale)
    }

    fun mark(m: Mark) = glyph(m.g, m.x, m.y)

    private fun block(x: Int, y: Int, scale: Int) {
        for (dy in 0 until scale) for (dx in 0 until scale) set(x + dx, y + dy)
    }

    /** Lit dots in the box [x0]..[x1] by [y0]..[y1], ends included. */
    fun litIn(x0: Int, y0: Int, x1: Int, y1: Int): Int {
        var n = 0
        for (y in y0..y1) for (x in x0..x1) if (this[x, y]) n++
        return n
    }

    fun lit(): Int = dots.count { it }
}

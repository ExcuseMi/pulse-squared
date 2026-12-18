package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.runtime.Immutable
import io.github.excusemi.pulsesquared.autolight.Sun
import io.github.excusemi.pulsesquared.tide.Level
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Today's tide for the LCD: sea levels 0 (the lowest) to 1 (the highest) every [stepSec] from [startSec], about 13
 * hours either side of now, as the 3586's graph spans them.
 */
@Immutable
data class LcdTide(val startSec: Long, val stepSec: Long, val levels: List<Float>) {
    /** The level at [sec], straight between two points, held at the ends. */
    fun at(sec: Double): Float {
        val f = (sec - startSec) / stepSec
        val i = f.toInt().coerceIn(0, levels.size - 2)
        val u = (f - i).coerceIn(0.0, 1.0).toFloat()
        return levels[i] * (1 - u) + levels[i + 1] * u
    }

    companion object {
        private const val HOUR = 3600L
        private const val REACH = 13 * HOUR

        /**
         * The hours of [levels] from 13 before to 13 after the hour of [nowSec], scaled between their own low and high;
         * null with too few hours there (an old curve, none at all).
         */
        fun window(levels: List<Level>, nowSec: Long): LcdTide? {
            val first = nowSec - nowSec.mod(HOUR) - REACH
            val w = levels.filter { it.atSec in first..first + 2 * REACH + HOUR }.sortedBy { it.atSec }
            if (w.size <= 20) return null
            val lo = w.minOf { it.m }
            val hi = w.maxOf { it.m }
            return LcdTide(w.first().atSec, HOUR, w.map { if (hi > lo) ((it.m - lo) / (hi - lo)).toFloat() else 0.5f })
        }
    }
}

/**
 * What the LCD shows besides the time, as plain values so a screenshot is the same every run: sunrise and sunset at
 * the watch's place, the tide, the watch's battery, the alarm and snooze marks, the Bluetooth mark, and whether the
 * date is written day first.
 */
@Immutable
data class LcdInfo(
    val sunrise: LocalTime? = null,
    val sunset: LocalTime? = null,
    val tide: LcdTide? = null,
    /** 0 to 100; null shows a full gauge. */
    val battery: Int? = null,
    val alarm: Boolean = false,
    val snooze: Boolean = false,
    val bluetooth: Boolean = false,
    val dayFirst: Boolean = false,
) {
    companion object {
        /** Previews and screenshots: the operation guide's look, a tide that was high three hours before [LcdTime.Sample]. */
        val Sample = LcdInfo(
            sunrise = LocalTime.of(5, 28), sunset = LocalTime.of(20, 30),
            tide = sampleTide(LcdTime.Sample.epochSec, highHoursAgo = 3.0),
            battery = 80, alarm = true, snooze = true, bluetooth = true,
        )

        /** A regular tide around [nowSec], high [highHoursAgo] hours before it. */
        fun sampleTide(nowSec: Long, highHoursAgo: Double): LcdTide {
            val start = nowSec - nowSec.mod(3600L) - 13 * 3600L
            val levels = (0..27).map { h ->
                val hours = (start + h * 3600L - nowSec) / 3600.0 + highHoursAgo
                ((cos(2 * PI * hours / 12.42) + 1) / 2).toFloat()
            }
            return LcdTide(start, 3600L, levels)
        }
    }
}

/** Sunrise and sunset from the app's sun height ([Sun]). */
object LcdSun {
    /**
     * Sunrise and sunset on [date] at [lat] / [lon] in [zone], to the minute; null when the sun does not cross the
     * horizon that day (polar day or night).
     */
    fun times(date: LocalDate, lat: Double, lon: Double, zone: ZoneId): Pair<LocalTime, LocalTime>? {
        val start = date.atStartOfDay(zone).toEpochSecond() * 1000L
        fun up(ms: Long) = Sun.height(ms, lat, lon) >= Sun.HORIZON
        val step = 10 * 60_000L
        var rise: Long? = null
        var set: Long? = null
        var t = start
        while (t < start + 86_400_000L) {
            val a = up(t)
            val b = up(t + step)
            if (a != b) {
                // To the minute between the two steps.
                var lo = t
                var hi = t + step
                while (hi - lo > 30_000L) { val mid = (lo + hi) / 2; if (up(mid) == a) lo = mid else hi = mid }
                if (b && rise == null) rise = hi
                if (!b && set == null) set = hi
            }
            t += step
        }
        if (rise == null || set == null) return null
        fun local(ms: Long) = java.time.Instant.ofEpochMilli(ms + 30_000L).atZone(zone).toLocalTime().withSecond(0).withNano(0)
        return local(rise) to local(set)
    }
}

/**
 * Which screen a watch family's LCD shows: the 3586's tide graph face (GBX-H5600), or the plain time screen of the
 * 3516 (DW-H5600; the DW-GH5600 and GM-H5600 have no guide here and show the same).
 */
enum class LcdLayout {
    TIDE, PLAIN;

    /** The seconds are on screen (the plain face): the only part that changes each second. */
    val seconds: Boolean get() = this == PLAIN

    companion object {
        /** By [H5600Looks.family]; null (no model known) shows the tide face. */
        fun of(family: String?): LcdLayout = when (family) {
            "DW-H5600", "DW-GH5600", "GM-H5600" -> PLAIN
            else -> TIDE
        }
    }
}

/**
 * The dot matrix screens, Android-free. The full screen is 144 by 91 dots, placed as on module 3586 (the plugin's
 * coordinates); [time] is the big time only, for a drawing too small for the rest.
 */
object LcdScreens {
    const val W = 144
    const val H = 91
    const val TIME_W = 80
    const val TIME_H = 24

    /** The tide graph: its rows, the curve between [GRAPH_HIGH] and [GRAPH_LOW], "now" at column [GRAPH_NOW], 6 columns an hour. */
    const val GRAPH_TOP = 16
    const val GRAPH_BOTTOM = 45
    private const val GRAPH_HIGH = 16
    private const val GRAPH_LOW = 40
    const val GRAPH_NOW = 67
    private const val PER_HOUR = 6

    /** The 3586's six battery levels (the guide's charge table): HIGH, 4 to 1 bars, LOW (CHG shows as LOW), by the watch's own step. */
    fun batteryLevel(percent: Int?): Int = (io.github.excusemi.pulsesquared.battery.BatteryScale.HIGH - io.github.excusemi.pulsesquared.battery.BatteryScale.step(percent ?: 100)).coerceIn(0, 5)

    /** The battery gauge for [percent]; a level never read is the empty frame, not a full gauge. */
    fun batteryMark(percent: Int?): Mark = if (percent == null) LcdFont.BAT else LcdFont.BATTERY[batteryLevel(percent)]

    /** A sun time as the top row writes it: "5:28" (12 hour, with the P mark after noon) or "20:30". */
    fun sunText(t: LocalTime, twelveHour: Boolean): Pair<String, Boolean> {
        val h = if (twelveHour) (t.hour % 12).let { if (it == 0) 12 else it } else t.hour
        return "${if (h < 10) " " else ""}$h:${t.minute.toString().padStart(2, '0')}" to (twelveHour && t.hour >= 12)
    }

    /** Everything but the seconds. */
    fun full(layout: LcdLayout, t: LcdTime, info: LcdInfo): DotFrame = when (layout) {
        LcdLayout.TIDE -> tide(t, info)
        LcdLayout.PLAIN -> plain(t, info)
    }

    /** The seconds of the plain face, on a screen of their own; null for a face without seconds. */
    fun seconds(layout: LcdLayout, t: LcdTime): DotFrame? {
        if (!layout.seconds) return null
        return DotFrame(W, H).apply { digitsRight(LcdFont.DATE, pad2(t.second), intArrayOf(127, 140), 71) }
    }

    /** The big time alone: the P mark and "10:58" on [TIME_W] by [TIME_H] dots. */
    fun time(t: LcdTime): DotFrame = DotFrame(TIME_W, TIME_H).apply { bigTime(t, dy = -48) }

    private fun tide(t: LcdTime, info: LcdInfo) = DotFrame(W, H).apply {
        // Sunrise and sunset, the P mark before afternoon times in the 12 hour clock.
        mark(LcdFont.RISE)
        mark(LcdFont.SET)
        listOf(info.sunrise to intArrayOf(28, 38, 43, 54, 64, 20), info.sunset to intArrayOf(92, 102, 107, 118, 129, 84)).forEach { (at, xs) ->
            if (at == null) return@forEach
            val (text, p) = sunText(at, t.twelveHour)
            if (p) glyph(LcdFont.PS.g, xs[5], 6)
            digitsRight(LcdFont.SUN, text, xs, 2)
        }
        // The tide graph: a lattice of dots under the curve, "now" a solid line; empty without tide data.
        info.tide?.let { tide ->
            for (x in 0 until W) {
                val level = tide.at(t.epochSec + (x - GRAPH_NOW - 0.5) / PER_HOUR * 3600.0)
                val top = (GRAPH_LOW - level * (GRAPH_LOW - GRAPH_HIGH)).roundToInt()
                for (y in top..GRAPH_BOTTOM) {
                    val m = x % 6
                    if (x == GRAPH_NOW || x == GRAPH_NOW + 1 || (if (y % 2 == 0) m == 1 || m == 5 else m == 2 || m == 4)) set(x, y)
                }
            }
        }
        // Date and weekday.
        val (a, b) = if (info.dayFirst) t.day to t.month else t.month to t.day
        digitsRight(LcdFont.DATE, blank2(a) + blank2(b), intArrayOf(89, 102, 129, 142), 48)
        glyph(LcdFont.DATE.getValue('/'), 106, 48)
        lettersRight(t.weekday3, 139, 65)
        mark(batteryMark(info.battery))
        if (info.snooze) mark(LcdFont.SNZ)
        if (info.alarm) mark(LcdFont.ALM)
        if (info.bluetooth) mark(LcdFont.BT)
        bigTime(t, dy = 0)
    }

    /**
     * The 3516's time screen as its guide draws it: date and weekday on the top row, the time in large digits (the big
     * font at twice its size) with the P mark, then battery, snooze and alarm, Bluetooth and the seconds.
     */
    private fun plain(t: LcdTime, info: LcdInfo) = DotFrame(W, H).apply {
        val (a, b) = if (info.dayFirst) t.day to t.month else t.month to t.day
        val date = "$a/$b"
        var x = 104 - textWidth(LcdFont.SUN, date, 2)
        date.forEach { ch ->
            val g = if (ch == '/') LcdFont.SLASH else LcdFont.SUN.getValue(ch)
            glyph(g, x, 3)
            x += g.w + 2
        }
        lettersRight(t.weekday3, 139, 3)
        if (t.pm) mark(Mark(2, 34, LcdFont.PB.g))
        val d = t.timeDigits()
        val y = 15
        listOf(d[0] to 39, d[1] to 69).forEach { (n, right) -> if (n >= 0) LcdFont.BIG.getValue('0' + n).let { glyph(it, right - 2 * it.w + 1, y, 2) } }
        glyph(LcdFont.COLON.g, 72, y + 10, 2)
        listOf(d[2] to 82, d[3] to 112).forEach { (n, left) -> glyph(LcdFont.BIG.getValue('0' + n), left, y, 2) }
        glyph(batteryMark(info.battery).g, 3, 72)
        if (info.snooze) glyph(LcdFont.SNZ.g, 34, 72)
        if (info.alarm) glyph(LcdFont.ALM.g, 34, 78)
        if (info.bluetooth) glyph(LcdFont.BT.g, 55, 73)
    }

    /** The 3586's big time at its place, moved [dy] rows: hours right-aligned (a blank leading digit), the colon, minutes. */
    private fun DotFrame.bigTime(t: LcdTime, dy: Int) {
        val y = 49 + dy
        if (t.pm) glyph(LcdFont.PB.g, LcdFont.PB.x, LcdFont.PB.y + dy)
        val d = t.timeDigits()
        listOf(d[0] to 15, d[1] to 33).forEach { (n, right) -> if (n >= 0) LcdFont.BIG.getValue('0' + n).let { glyph(it, right - it.w + 1, y) } }
        glyph(LcdFont.COLON.g, LcdFont.COLON.x, LcdFont.COLON.y + dy)
        glyph(LcdFont.BIG.getValue('0' + d[2]), 46, y)
        glyph(LcdFont.BIG.getValue('0' + d[3]), 64, y)
    }

    /** [text]'s glyphs right-aligned on [rights] (one per character); a blank or unknown character draws nothing. */
    private fun DotFrame.digitsRight(font: Map<Char, Glyph>, text: String, rights: IntArray, y: Int) {
        text.forEachIndexed { i, ch -> font[ch]?.let { glyph(it, rights[i] - it.w + 1, y) } }
    }

    /** Bold capitals ending at [right], three dots apart. */
    private fun DotFrame.lettersRight(text: String, right: Int, y: Int) {
        var r = right
        text.reversed().forEach { ch ->
            val g = LcdFont.BOLD[ch] ?: return@forEach
            glyph(g, r - g.w + 1, y)
            r -= g.w + 3
        }
    }

    private fun textWidth(font: Map<Char, Glyph>, text: String, gap: Int): Int =
        text.sumOf { (if (it == '/') LcdFont.SLASH else font.getValue(it)).w } + gap * (text.length - 1)

    private fun blank2(n: Int) = (if (n < 10) " " else "") + n
    private fun pad2(n: Int) = n.toString().padStart(2, '0')
}

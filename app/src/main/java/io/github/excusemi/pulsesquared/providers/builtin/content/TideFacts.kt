package io.github.excusemi.pulsesquared.providers.builtin.content

import io.github.excusemi.pulsesquared.tide.Extreme
import io.github.excusemi.pulsesquared.tide.TideCurve
import io.github.excusemi.pulsesquared.tide.TideHarmonics
import org.avmedia.gshockapi.io.TideStation

/**
 * The tide's facts for "When" rules (provider `app:tide`), from the same predictions as the Tide page. Pure. "High
 * tide within 1 h" is yes from an hour before a high water until it, and holds until it flips; unknown without a
 * station that predicts. "In the tide area" is the automatic watch face's (at the tide port or in the area it uses).
 */
object TideFacts {
    const val HIGH = "high_within_1h"
    const val LOW = "low_within_1h"
    const val AREA = "in_tide_area"
    val IDS = listOf(HIGH, LOW, AREA)

    const val WINDOW_SEC = 3_600L

    /** How far ahead the curve is read: past the next high and low water. */
    private const val AHEAD_SEC = 15 * 3_600L

    /** A high ([high]) or low water within [WINDOW_SEC] of [nowSec], and until when that holds (epoch ms); null when [extremes] has none ahead. */
    fun within(extremes: List<Extreme>, nowSec: Long, high: Boolean): Pair<Boolean, Long>? {
        val next = extremes.firstOrNull { it.high == high && it.atSec >= nowSec } ?: return null
        val inside = next.atSec - nowSec <= WINDOW_SEC
        val until = if (inside) next.atSec + 60 else next.atSec - WINDOW_SEC
        return inside to until * 1000
    }

    /** The two tide facts for [station] at [nowMs] (value, valid until), keyed by id; unknown (null, null) without a prediction. */
    fun of(station: TideStation?, nowMs: Long): Map<String, Pair<Boolean?, Long?>> {
        val nowSec = nowMs / 1000
        val ext = station?.takeIf { TideHarmonics.canPredict(it) }?.let { s ->
            runCatching { TideCurve.extremes(TideHarmonics.levels(s, nowSec - WINDOW_SEC, nowSec + AHEAD_SEC)) }.getOrNull()
        }.orEmpty()
        fun fact(high: Boolean): Pair<Boolean?, Long?> = within(ext, nowSec, high)?.let { (v, u) -> v to u } ?: (null to null)
        return mapOf(HIGH to fact(true), LOW to fact(false))
    }
}

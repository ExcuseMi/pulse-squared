package io.github.excusemi.pulsesquared.tide

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** How long ago, in its largest whole unit; the page words it. */
data class Age(val unit: Unit, val n: Long) {
    enum class Unit { NOW, MINUTES, HOURS, DAYS }
}

/** One line for a failed load or a missing position, as a kind and its values; the page words it. */
sealed interface TideNotice {
    /** [kept]: the age of the data still shown, or null. */
    data class NoNetwork(val kept: Age?) : TideNotice
    data class SourceDown(val detail: String, val kept: Age?) : TideNotice
    data class NoSeaNearby(val km: Int) : TideNotice
    data object NoPermission : TideNotice
    data object NoPosition : TideNotice
}

/** The values of the Tide page that follow from data alone. Android-free: kinds and values, the page words them. */
object TideText {
    /** Beyond this the sea point is called inland, with its distance. */
    const val INLAND_KM = 10.0

    /** A wind speed's number: km/h, or mph with miles chosen; whole, digits as in every language. */
    fun windNumber(kmh: Double, miles: Boolean): String = "%.0f".format(java.util.Locale.ROOT, if (miles) kmh / 1.609344 else kmh)

    /** A wind speed with its unit: "18 km/h", "11 mph". */
    fun wind(kmh: Double, miles: Boolean): String = windNumber(kmh, miles) + if (miles) " mph" else " km/h"

    fun age(ms: Long): Age {
        val min = (ms / 60_000).coerceAtLeast(0)
        return when {
            min < 1 -> Age(Age.Unit.NOW, 0)
            min < 60 -> Age(Age.Unit.MINUTES, min)
            min < 48 * 60 -> Age(Age.Unit.HOURS, min / 60)
            else -> Age(Age.Unit.DAYS, min / (24 * 60))
        }
    }

    /** A failed load; [data] is what is still shown (kept data) or null. */
    fun problem(p: MarineProblem, data: TideData?, nowMs: Long): TideNotice {
        val kept = data?.let { age(nowMs - it.fetchedAtMs) }
        return when (p) {
            is MarineProblem.NoNetwork -> TideNotice.NoNetwork(kept)
            is MarineProblem.SourceDown -> TideNotice.SourceDown(p.detail, kept)
            is MarineProblem.NoSeaNearby -> TideNotice.NoSeaNearby(p.km)
        }
    }

    fun missing(fix: PhoneFix): TideNotice? = when (fix) {
        PhoneFix.NoPermission -> TideNotice.NoPermission
        PhoneFix.Unavailable -> TideNotice.NoPosition
        is PhoneFix.At -> null
    }

    /** True when the sea point is far enough to call the place inland. */
    fun inland(d: TideData): Boolean = d.distanceKm > INLAND_KM

    /** "16:12" in the sea point's own time. */
    fun clock(atSec: Long, offsetSeconds: Int, hour24: Boolean = true): String =
        DateTimeFormatter.ofPattern(io.github.excusemi.pulsesquared.i18n.ClockText.pattern(hour24)).format(Instant.ofEpochSecond(atSec).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds)))

    /** A sea level's number: "1.23" metres, or in feet ("4.0") with [feet]; with the language's decimal mark. */
    fun metres(m: Double, feet: Boolean = false, locale: java.util.Locale = java.util.Locale.getDefault()): String =
        if (feet) String.format(locale, "%.1f", m / 0.3048) else String.format(locale, "%.2f", m)

    fun unit(feet: Boolean) = if (feet) "ft" else "m"

    /** "1.23 m", "4.0 ft". */
    fun height(m: Double, feet: Boolean = false, locale: java.util.Locale = java.util.Locale.getDefault()): String = "${metres(m, feet, locale)} ${unit(feet)}"
}

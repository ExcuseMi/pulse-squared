package io.github.excusemi.pulsesquared.zones

import java.time.LocalDate
import java.time.Period
import kotlin.math.roundToInt

/**
 * How the five zones are worked out from the highest heart rate. [PERCENT_MAX]: zone 1 starts at 50 % of the highest,
 * each next one 10 % higher. [RESERVE] (Karvonen): the same steps over the reserve, the part between the resting and
 * the highest heart rate, added to the resting one.
 */
enum class ZoneMethod { PERCENT_MAX, RESERVE }

/** Where the highest heart rate comes from: the person's own number, the watch's profile, or 220 minus the age. */
enum class MaxSource { OWN, WATCH, AGE }

/**
 * The five zones as bpm: [lower] holds the first bpm of zone 1 to 5 (rising); below zone 1 is zone 0 (resting).
 * [max] is the highest heart rate they were made from, [rest] the resting one ([ZoneMethod.RESERVE] only).
 */
data class Zones(val lower: List<Int>, val max: Int, val rest: Int?, val method: ZoneMethod, val maxSource: MaxSource) {
    /** The zone of [bpm]: 0 below zone 1, else 1 to 5. */
    fun of(bpm: Int): Int = lower.indexOfLast { bpm >= it } + 1

    /** The bpm range of zone [zone] (1 to 5): its first bpm and its last (the last zone ends at [max] or above). */
    fun range(zone: Int): IntRange = lower[zone - 1]..(if (zone < 5) lower[zone] - 1 else maxOf(max, lower[4]))
}

/** The five heart rate zones from the highest (and resting) heart rate. Pure. */
object HeartZones {
    const val COUNT = 5
    /** Zone 1 starts at this share of the highest heart rate (or of the reserve), each next zone [STEP] higher. */
    const val FIRST = 0.50
    const val STEP = 0.10

    val MAX_RANGE = 100..230
    val REST_RANGE = 30..110

    /** The usual estimate of the highest heart rate: 220 minus the age in whole years; null without a birth date. */
    fun maxFromAge(birth: LocalDate?, today: LocalDate): Int? {
        val age = birth?.let { Period.between(it, today).years }?.takeIf { it in 5..110 } ?: return null
        return 220 - age
    }

    /**
     * The highest heart rate to use and where it came from: the person's own number first, then the watch's profile,
     * then 220 minus the age; null when none is known.
     */
    fun max(own: Int?, watch: Int?, birth: LocalDate?, today: LocalDate): Pair<Int, MaxSource>? =
        own?.takeIf { it in MAX_RANGE }?.let { it to MaxSource.OWN }
            ?: watch?.takeIf { it in MAX_RANGE }?.let { it to MaxSource.WATCH }
            ?: maxFromAge(birth, today)?.let { it to MaxSource.AGE }

    /** The resting heart rate of recent days: the median of the days that have one (the last 14 at most); null without any. */
    fun restFromDays(daily: List<Int?>): Int? {
        val v = daily.filterNotNull().filter { it in REST_RANGE }.takeLast(14).sorted()
        if (v.isEmpty()) return null
        return if (v.size % 2 == 1) v[v.size / 2] else ((v[v.size / 2 - 1] + v[v.size / 2]) / 2.0).roundToInt()
    }

    /**
     * The zones for [max] by [method]. [RESERVE] needs [rest] below [max]; without one it falls back to [PERCENT_MAX]
     * (the zones say which they are).
     */
    fun zones(max: Int, maxSource: MaxSource, method: ZoneMethod, rest: Int?): Zones {
        val r = rest?.takeIf { method == ZoneMethod.RESERVE && it in REST_RANGE && it < max - 20 }
        val lower = (0 until COUNT).map { i ->
            val share = FIRST + STEP * i
            if (r == null) (max * share).roundToInt() else (r + (max - r) * share).roundToInt()
        }
        return Zones(lower, max, r, if (r == null) ZoneMethod.PERCENT_MAX else ZoneMethod.RESERVE, maxSource)
    }

    /** The zones from the settings and what is known, null when no highest heart rate is known. */
    fun of(settings: ZoneSettings, known: ZoneFacts, today: LocalDate): Zones? {
        val (m, src) = max(settings.ownMax, known.watchMax, known.birth, today) ?: return null
        return zones(m, src, settings.method, known.rest)
    }
}

/** The person's zone choices: the method, an own highest heart rate, and a target zone per workout (the watch's activity code). */
data class ZoneSettings(
    val method: ZoneMethod = ZoneMethod.PERCENT_MAX,
    val ownMax: Int? = null,
    val targets: Map<Int, Int> = emptyMap(),
)

/** What the zones are made from besides the settings: the watch's profile and the resting heart rate of recent days. */
data class ZoneFacts(val birth: LocalDate? = null, val watchMax: Int? = null, val rest: Int? = null)

/** The zones in words. Pure. */
object ZonesExplained {
    /** Where zone [zone] starts, in % of the highest heart rate (or of the reserve). */
    fun percent(zone: Int): Int = ((HeartZones.FIRST + HeartZones.STEP * (zone - 1)) * 100).roundToInt()
}

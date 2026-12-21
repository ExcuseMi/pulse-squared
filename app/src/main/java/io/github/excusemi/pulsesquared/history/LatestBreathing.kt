package io.github.excusemi.pulsesquared.history

import java.time.LocalDateTime
import java.util.Locale
import org.avmedia.gshockapi.model.BreathingSession

/** A breathing exercise as shown: its start (phone's clock), total time and the time in each of the watch's three zones, seconds. */
data class BreathingShown(
    val at: LocalDateTime,
    val totalSec: Int?,
    val optimalSec: Int?,
    val veryGoodSec: Int?,
    val goodSec: Int?,
) {
    companion object {
        /** The stored breathing exercise of [d]; null when the day has none. */
        fun of(d: DayRow): BreathingShown? {
            val at = d.breathingAt?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return null
            return BreathingShown(at, d.breathingSec, d.breathingOptimalSec, d.breathingVeryGoodSec, d.breathingGoodSec)
        }

        fun of(s: BreathingSession) = BreathingShown(s.time, s.totalSeconds, s.optimalSeconds, s.veryGoodSeconds, s.goodSeconds)

        /** How many days back (today included) an exercise is still shown, as the cardio load row. */
        const val SHOWN_DAYS = 7

        /**
         * The newest breathing exercise of the stored [days] and the sessions of the last read ([live]) among the last
         * [SHOWN_DAYS] days up to [today]; null for none.
         */
        fun newest(days: List<DayRow>, live: List<BreathingSession> = emptyList(), today: java.time.LocalDate? = null): BreathingShown? =
            (days.mapNotNull { of(it) } + live.map { of(it) })
                .filter { b -> today == null || b.at.toLocalDate().let { !it.isAfter(today) && it.isAfter(today.minusDays(SHOWN_DAYS.toLong())) } }
                .maxByOrNull { it.at }

        /** "3:05", minutes and seconds; "?" for a time the watch did not fill. */
        fun minutes(sec: Int?, locale: Locale = Locale.getDefault()): String =
            sec?.let { String.format(locale, "%d:%02d", it / 60, it % 60) } ?: "?"
    }
}

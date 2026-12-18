package io.github.excusemi.pulsesquared.surf

import io.github.excusemi.pulsesquared.tide.TideCurve
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

enum class TideDirection { RISING, FALLING, EITHER }

/** When the one alert of a day goes to the watch: the evening before (from 20:00) or that morning (from 06:30). */
enum class NotifyAt { EVENING, MORNING }

/**
 * What makes good surf at one spot for this person: the tide phases, rising or falling, an optional lowest wave height,
 * and the hours they can surf (minutes of the day, local to the sea; default 07:00 to 20:00).
 */
data class SurfPrefs(
    val phases: Set<TidePhase> = setOf(TidePhase.MID),
    val direction: TideDirection = TideDirection.EITHER,
    val minWaveM: Double? = null,
    val fromMin: Int = 7 * 60,
    val toMin: Int = 20 * 60,
    val notify: NotifyAt = NotifyAt.EVENING,
    /** How the watch alerts for it: an alert pattern's id (Normal: one buzz, as before). */
    val pattern: String = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL,
)

/** A stretch of good surf: from, to, the phases it goes through in order, rising (null when it turns), waves halfway. */
data class SurfWindow(val startSec: Long, val endSec: Long, val phases: List<TidePhase>, val rising: Boolean?, val waveM: Double?)

/** Finds the good surf windows in a forecast. Android-free. */
object SurfWindows {
    /** The forecast is looked at every 10 minutes: windows start and end on a 10-minute mark. */
    const val STEP_SEC = 600L

    /** Shorter stretches are no session. */
    const val MIN_SEC = 30 * 60L

    fun find(h: SurfHourly, p: SurfPrefs, fromSec: Long, toSec: Long): List<SurfWindow> {
        val ex = TideCurve.extremes(h.levels)
        val out = mutableListOf<SurfWindow>()
        var runStart: Long? = null
        val states = mutableListOf<TideState>()
        fun close(endSec: Long) {
            val s = runStart ?: return
            if (endSec - s >= MIN_SEC) {
                val dirs = states.map { it.rising }.distinct()
                out += SurfWindow(s, endSec, states.map { it.phase }.fold(emptyList()) { acc, x -> if (acc.lastOrNull() == x) acc else acc + x },
                    dirs.singleOrNull(), h.wavesAt((s + endSec) / 2)?.heightM)
            }
            runStart = null
            states.clear()
        }
        var t = (fromSec + STEP_SEC - 1) / STEP_SEC * STEP_SEC
        while (t <= toSec) {
            val state = TidePhases.at(h.levels, t, ex)
            val ok = state != null && inHours(t, h.utcOffsetSeconds, p) && good(state, h.wavesAt(t)?.heightM, p)
            if (ok) {
                if (runStart == null) runStart = t
                states += state!!
            } else {
                close(t)
            }
            t += STEP_SEC
        }
        close(minOf(t - STEP_SEC, toSec))
        return out
    }

    fun good(s: TideState, waveM: Double?, p: SurfPrefs): Boolean =
        s.phase in p.phases &&
            (p.direction == TideDirection.EITHER || s.rising == (p.direction == TideDirection.RISING)) &&
            (p.minWaveM == null || (waveM != null && waveM >= p.minWaveM))

    /** Inside the surf hours, the end not included: a window that runs on to the end of the hours ends on it. */
    fun inHours(atSec: Long, offsetSeconds: Int, p: SurfPrefs): Boolean {
        val min = minuteOfDay(atSec, offsetSeconds)
        return if (p.fromMin <= p.toMin) min >= p.fromMin && min < p.toMin else min >= p.fromMin || min < p.toMin
    }

    fun minuteOfDay(atSec: Long, offsetSeconds: Int): Int = (Math.floorMod(atSec + offsetSeconds, 86_400L) / 60).toInt()

    fun day(atSec: Long, offsetSeconds: Int): LocalDate = Instant.ofEpochSecond(atSec).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds)).toLocalDate()

    fun dayStartSec(day: LocalDate, offsetSeconds: Int): Long = day.atStartOfDay().toEpochSecond(ZoneOffset.ofTotalSeconds(offsetSeconds))
}

/** The one alert of a day: its day, and the windows of that day still ahead. */
data class SurfAlert(val day: LocalDate, val tomorrow: Boolean, val windows: List<SurfWindow>)

/**
 * When the surf alert goes out. Evening: from 20:00 to midnight, for the next day. Morning: from 06:30 until the end of
 * the surf hours, for that day. At most one alert per day ([lastDay] is the day of the last one sent), and only for a
 * day with a window ahead. Android-free; times local to the sea.
 */
object SurfAlertPlan {
    const val EVENING_MIN = 20 * 60
    const val MORNING_MIN = 6 * 60 + 30

    /** The day an alert now would be for, or null when now is not a time to send. */
    fun dueDay(nowSec: Long, offsetSeconds: Int, p: SurfPrefs): Pair<LocalDate, Boolean>? {
        val today = SurfWindows.day(nowSec, offsetSeconds)
        val min = SurfWindows.minuteOfDay(nowSec, offsetSeconds)
        return when (p.notify) {
            NotifyAt.EVENING -> if (min >= EVENING_MIN) today.plusDays(1) to true else null
            NotifyAt.MORNING -> if (min >= MORNING_MIN && min < p.toMin) today to false else null
        }
    }

    /**
     * The alert due now, if any. [phoneOffsetSeconds]: the phone's offset, so the time to send and its day are the
     * person's (as [dueDay] in the worker), with a spot in another time zone too; null: the spot's.
     */
    fun next(nowSec: Long, h: SurfHourly, p: SurfPrefs, lastDay: LocalDate?, phoneOffsetSeconds: Int? = null): SurfAlert? {
        val (day, tomorrow) = dueDay(nowSec, phoneOffsetSeconds ?: h.utcOffsetSeconds, p) ?: return null
        if (day == lastDay) return null
        val start = SurfWindows.dayStartSec(day, h.utcOffsetSeconds)
        val windows = SurfWindows.find(h, p, maxOf(start, nowSec), start + 86_400 - 1)
        return if (windows.isEmpty()) null else SurfAlert(day, tomorrow, windows)
    }
}

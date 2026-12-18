package io.github.excusemi.pulsesquared.sleepleft

import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.SleepTimeline
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * What the evening's sleep left is worked out from. Minutes of the day are after midnight on the phone's clock.
 * [alarm]: the next wake-up alarm after now (null: none on). [usualBedtime], [usualWake]: from the sleep history, else
 * the times the watch holds; null: not known. [latencyMin]: the usual minutes to fall asleep ([SleepLeft.latency]); null:
 * not known. [asleep]: the phone's sleep state now; [sleptAt]: when the latest sleep started.
 */
data class SleepLeftInputs(
    val now: ZonedDateTime,
    val alarm: ZonedDateTime? = null,
    val usualBedtime: Int? = null,
    val usualWake: Int? = null,
    val latencyMin: Int? = null,
    val asleep: Boolean? = null,
    val sleptAt: Instant? = null,
)

/**
 * Sleep left if the person went to bed now: [minutes] from now plus the time to fall asleep until [wake] (the alarm when
 * [fromAlarm], else the usual wake time). [eveningStart]: the start of this evening's window, the evening's key.
 */
data class SleepLeftNow(val minutes: Int, val wake: ZonedDateTime, val fromAlarm: Boolean, val eveningStart: ZonedDateTime) {
    val evening: LocalDate get() = eveningStart.toLocalDate()
}

/**
 * How long the person can sleep if they go to bed now, in the evening only. The window opens [BEFORE_BED_MIN] before the
 * usual bedtime ([DEFAULT_START] without one) and ends at the wake time, or once the phone saw the person asleep that
 * evening. The wake time is the next alarm, else the usual wake time; one more than [NIGHT_MAX] after the window opened
 * is not tonight's (an alarm the day after, a nap alarm), so nothing shows. Pure.
 */
object SleepLeft {
    const val DEFAULT_LATENCY_MIN = 15
    const val MAX_LATENCY_MIN = 90
    /** Nights with a time in bed before falling asleep needed to learn the time to fall asleep. */
    const val MIN_NIGHTS = 3
    const val BEFORE_BED_MIN = 3 * 60
    const val DEFAULT_START = 20 * 60
    val NIGHT_MAX: Duration = Duration.ofHours(18)
    private const val DAY = 24 * 60

    /** The window's start of the day: three hours before [usualBedtime] when it lies between 18:00 and 06:00, else 20:00. */
    fun windowStart(usualBedtime: Int?): Int {
        val bed = usualBedtime?.takeIf { it >= 18 * 60 || it <= 6 * 60 } ?: return DEFAULT_START
        return ((bed - BEFORE_BED_MIN) % DAY + DAY) % DAY
    }

    /** Sleep left now; null outside the window (no wake time tonight, asleep, or asleep already this evening). */
    fun of(i: SleepLeftInputs): SleepLeftNow? {
        if (i.asleep == true) return null
        val start = lastAt(i.now, windowStart(i.usualBedtime))
        val end = start.plus(NIGHT_MAX)
        val alarm = i.alarm?.takeIf { it.isAfter(i.now) && !it.isAfter(end) }
        val wake = alarm ?: i.usualWake?.let { nextAt(i.now, it) }?.takeIf { !it.isAfter(end) } ?: return null
        if (i.sleptAt != null && !i.sleptAt.isBefore(start.toInstant())) return null
        val latency = (i.latencyMin ?: DEFAULT_LATENCY_MIN).coerceIn(0, MAX_LATENCY_MIN)
        val minutes = Duration.between(i.now.plusMinutes(latency.toLong()), wake).toMinutes().coerceAtLeast(0)
        return SleepLeftNow(minutes.toInt(), wake, alarm != null, start)
    }

    /** The latest moment at [minute] of the day at or before [now]. */
    fun lastAt(now: ZonedDateTime, minute: Int): ZonedDateTime {
        val t = at(now.toLocalDate(), minute, now)
        return if (t.isAfter(now)) at(now.toLocalDate().minusDays(1), minute, now) else t
    }

    /** The first moment at [minute] of the day after [now]. */
    fun nextAt(now: ZonedDateTime, minute: Int): ZonedDateTime {
        val t = at(now.toLocalDate(), minute, now)
        return if (t.isAfter(now)) t else at(now.toLocalDate().plusDays(1), minute, now)
    }

    private fun at(d: LocalDate, minute: Int, zone: ZonedDateTime) = d.atTime(LocalTime.of(minute / 60, minute % 60)).atZone(zone.zone)

    /**
     * The usual minutes to fall asleep: the middle of the nights whose timeline starts before falling asleep (the watch
     * counts time in bed first), at most [MAX_LATENCY_MIN]; null under [MIN_NIGHTS] such nights.
     */
    fun latency(nights: List<NightRow>): Int? {
        val each = nights.mapNotNull { n ->
            val asleep = n.fellAsleep?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return@mapNotNull null
            val inBed = SleepTimeline.start(n.stages) ?: return@mapNotNull null
            Duration.between(inBed, asleep).toMinutes().takeIf { it in 0..MAX_LATENCY_MIN.toLong() }?.toInt()
        }.sorted()
        if (each.size < MIN_NIGHTS) return null
        return each[each.size / 2]
    }
}

/**
 * The trigger "Sleep left drops below…": fired once per evening for each threshold (minutes) a routine has, the first
 * time sleep left is under it inside the window; never once asleep (outside the window). Fired as the app's own
 * trigger [key] with [FIELDS] for the actions' placeholders. Pure.
 */
object SleepLeftTrigger {
    const val PREFIX = "app:sleep/left_below:"
    const val F_SLEEP_LEFT = "sleep_left"
    const val F_WAKE = "wake"
    val FIELDS = listOf(F_SLEEP_LEFT, F_WAKE)
    /** Without a sleep goal: 7 hours. */
    const val DEFAULT_MINUTES = 7 * 60
    /**
     * The thresholds offered. The While condition's row has no free entry, so it lists 4 to 10 hours by half hours
     * ([CHOICES]); the routine trigger's dialog has Other for any value, so it keeps a few one-tap whole hours
     * ([PICKS], 5 to 10 h).
     */
    val CHOICES: List<Int> = (4 * 60..10 * 60 step 30).toList()
    val PICKS: List<Int> = (5..10).map { it * 60 }
    /** Looked at again at least this often while a routine waits. */
    const val CHECK_MS = 5 * 60_000L

    fun key(minutes: Int): String = PREFIX + minutes

    /** The evening's mark of [threshold] once fired. */
    fun firedKey(now: SleepLeftNow, threshold: Int): String = "${now.evening}:$threshold"

    /** The thresholds to fire now: under the threshold inside the window, not fired this evening yet. */
    fun due(thresholds: Collection<Int>, now: SleepLeftNow?, fired: Set<String>): List<Int> =
        if (now == null) emptyList() else thresholds.distinct().filter { now.minutes < it && firedKey(now, it) !in fired }.sorted()

    /** What is kept after firing [done] for [now]: this evening's marks only. */
    fun keep(fired: Set<String>, now: SleepLeftNow, done: Collection<Int>): Set<String> =
        (fired.filter { it.startsWith("${now.evening}:") } + done.map { firedKey(now, it) }).toSet()

    /** How long until the next threshold could be crossed (sleep left goes down a minute a minute), at most [CHECK_MS]. */
    fun nextCheckMs(thresholds: Collection<Int>, now: SleepLeftNow?, fired: Set<String>): Long {
        val n = now ?: return CHECK_MS
        val next = thresholds.filter { n.minutes >= it && firedKey(n, it) !in fired }.minOfOrNull { (n.minutes - it + 1) * 60_000L }
        return (next ?: CHECK_MS).coerceIn(30_000L, CHECK_MS)
    }
}

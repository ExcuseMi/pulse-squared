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
 * [fromAlarm], else the usual wake time). [eveningStart]: the start of this evening's window, the evening's key. [at]:
 * the now it was worked out for; [latencyMin]: the minutes to fall asleep it took.
 */
data class SleepLeftNow(val minutes: Int, val wake: ZonedDateTime, val fromAlarm: Boolean, val eveningStart: ZonedDateTime,
    val at: ZonedDateTime = eveningStart, val latencyMin: Int = SleepLeft.DEFAULT_LATENCY_MIN) {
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
        return SleepLeftNow(minutes.toInt(), wake, alarm != null, start, i.now, latency)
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
 * The trigger "Sleep left drops below…": fired once per evening for each threshold (minutes) a routine has, at the
 * moment sleep left reaches it inside the window ([crossing]); never once asleep (outside the window). Fired as the
 * app's own trigger [key] with [FIELDS] for the actions' placeholders. Each look ([look]) says what to fire, what was
 * missed and when to look again, on a phone alarm at the next crossing. Pure.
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
    /**
     * Fired late at most this long after its moment (the phone asleep past an inexact alarm, the app stopped), like the
     * time and calendar triggers' late window; later it is missed for that evening, never fired hours late.
     */
    val LATE: Duration = Duration.ofMinutes(10)
    /**
     * Without the exact alarm permission an alarm may come up to 3/4 of its wait late (Android's inexact window), so
     * the look before a crossing hops: never more than [HOP] ahead once the crossing is that near, so it lands inside
     * [LATE]; further away a hop of 4/7 of the wait, which lands before the crossing.
     */
    val HOP: Duration = Duration.ofMinutes(12)
    /** A threshold fired less than this long ago does not fire again (a learned bedtime moved the evening's date). */
    val ONCE: Duration = Duration.ofHours(12)

    fun key(minutes: Int): String = PREFIX + minutes

    /** The evening's mark of [threshold] once fired (or missed). */
    fun firedKey(now: SleepLeftNow, threshold: Int): String = "${now.evening}:$threshold"

    /**
     * The moment sleep left reaches [threshold] this evening: the wake time minus the time to fall asleep minus
     * [threshold], not before the window opened (a threshold over the evening's sleep left is reached as it opens).
     */
    fun crossing(now: SleepLeftNow, threshold: Int): ZonedDateTime =
        maxOf(now.wake.minusMinutes((now.latencyMin + threshold).toLong()), now.eveningStart)

    /** The thresholds to fire now: reached ([crossing]) or under inside the window, not fired this evening yet. */
    fun due(thresholds: Collection<Int>, now: SleepLeftNow?, fired: Set<String>): List<Int> =
        if (now == null) emptyList() else thresholds.distinct()
            .filter { (now.minutes < it || !now.at.isBefore(crossing(now, it))) && firedKey(now, it) !in fired }.sorted()

    /** What is kept after firing [done] for [now]: this evening's marks only. */
    fun keep(fired: Set<String>, now: SleepLeftNow, done: Collection<Int>): Set<String> =
        (fired.filter { it.startsWith("${now.evening}:") } + done.map { firedKey(now, it) }).toSet()

    /**
     * The moment [threshold], due at [now], counts from for its late window: its [crossing]; when the last plan still had
     * it ahead ([planned] after now: the alarm, the wake-up plan or the routine changed since), now, as sleep left only
     * just dropped under it.
     */
    fun dueAt(now: SleepLeftNow, threshold: Int, planned: ZonedDateTime?): ZonedDateTime {
        val c = crossing(now, threshold)
        return if (planned == null) c else minOf(maxOf(c, planned), now.at)
    }

    /** One planned crossing: [at], with the wake time and the minutes to fall asleep it was worked out from. */
    data class Planned(val at: ZonedDateTime, val wake: ZonedDateTime, val fromAlarm: Boolean, val latencyMin: Int)

    /**
     * The crossings ahead, by [firedKey]: tonight's thresholds not marked yet, and the next evening's from its window's
     * start (the alarm as known now; planned again as that window opens).
     */
    fun plan(i: SleepLeftInputs, thresholds: Collection<Int>, fired: Set<String>): Map<String, Planned> {
        val out = LinkedHashMap<String, Planned>()
        for (from in listOf(i.now, nextWindow(i))) {
            val s = SleepLeft.of(i.copy(now = from)) ?: continue
            for (t in thresholds.distinct().sorted()) {
                val k = firedKey(s, t)
                if (k in fired || k in out) continue
                val at = maxOf(crossing(s, t), from)
                if (at.isBefore(s.wake)) out[k] = Planned(at, s.wake, s.fromAlarm, s.latencyMin)
            }
        }
        return out
    }

    /** The next opening of the evening window after [SleepLeftInputs.now]. */
    fun nextWindow(i: SleepLeftInputs): ZonedDateTime = SleepLeft.nextAt(i.now, SleepLeft.windowStart(i.usualBedtime))

    /**
     * A look at [SleepLeftInputs.now]: [fire] the thresholds due within [LATE] of their moment, [missed] those due
     * longer ago (with that moment), [kept] the marks after both, [plan] the crossings ahead and [next] the moment to
     * look again (the first crossing ahead, else the next window's opening).
     */
    data class Look(val now: SleepLeftNow?, val fire: List<Int>, val missed: Map<Int, ZonedDateTime>, val dueAt: Map<Int, ZonedDateTime>,
        val kept: Set<String>, val plan: Map<String, Planned>, val next: ZonedDateTime,
        /** Due, but fired less than [ONCE] ago: marked without a fire. */
        val recent: List<Int> = emptyList(),
        /** The looks for the sleep left conditions, a second after each of their crossings. */
        val conditionAt: List<ZonedDateTime> = emptyList())

    /**
     * [planned]: the last look's [Look.plan] (in this process; none after a start). [lastFired]: each threshold's last
     * fire, any evening; one within [ONCE] is marked, not fired again. [conditions]: the minutes of the sleep left
     * conditions (While routines, automatic settings): only looked at, a second after each crossing ([Look.conditionAt]).
     */
    fun look(i: SleepLeftInputs, thresholds: Collection<Int>, fired: Set<String>, planned: Map<String, Planned>,
        lastFired: Map<Int, Instant> = emptyMap(), conditions: Collection<Int> = emptyList()): Look {
        val now = SleepLeft.of(i)
        val all = due(thresholds, now, fired)
        val recent = all.filter { t -> lastFired[t]?.let { Duration.between(it, i.now.toInstant()) < ONCE } == true }
        val due = all - recent.toSet()
        val at = if (now == null) emptyMap() else due.associateWith { dueAt(now, it, planned[firedKey(now, it)]?.at) }
        val missed = at.filter { (_, a) -> Duration.between(a, i.now) > LATE }
        val kept = if (now == null || all.isEmpty()) fired else keep(fired, now, all)
        val plan = plan(i, thresholds, kept)
        val conditionAt = plan(i, conditions, emptySet()).values.filter { it.at.isAfter(i.now) }.map { it.at.plusSeconds(1) }.sorted()
        val next = (plan.values.map { it.at }.filter { it.isAfter(i.now) } + conditionAt + nextWindow(i)).min()
        return Look(now, due - missed.keys, missed, at, kept, plan, next, recent, conditionAt)
    }

    /** When to set the phone alarm for a look at [next]: itself when [exact], else a hop toward it ([HOP]). */
    fun hop(now: ZonedDateTime, next: ZonedDateTime, exact: Boolean): ZonedDateTime {
        val wait = Duration.between(now, next)
        if (exact || wait <= HOP) return next
        return now.plus(maxOf(HOP, wait.multipliedBy(4).dividedBy(7)))
    }
}

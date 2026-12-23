package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.phoneevents.AwakeSigns
import io.github.excusemi.pulsesquared.phoneevents.SleepDetector
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * A morning's alarm skipped because you were up already: [alarm] the wake-up, [upAt] when the phone saw you awake;
 * [backOnAt] when you were seen asleep again before it, so it rings as set after all.
 */
data class SkipMark(val alarm: Instant, val upAt: Instant, val backOnAt: Instant? = null) {
    val skipped: Boolean get() = backOnAt == null
}

/** What a look at the morning changes. */
sealed interface SkipStep {
    data class Skip(val alarm: Instant, val upAt: Instant) : SkipStep
    data class BackOn(val alarm: Instant, val asleepAt: Instant) : SkipStep
    data object None : SkipStep
}

/**
 * The wake-up alarm when you are up already. Once the phone says you are awake before the alarm's window opens, and
 * either the night's record was read ([nightReadAt]) after a wake-up known from more than the phone ([strongWake]) or you were active again [ACTIVE_AFTER] after waking,
 * that morning's alarm is skipped, on the phone and as the watch's backup. Seen asleep again for [ASLEEP_AGAIN] before
 * the alarm's time, with no activity since, it is back on and rings as set (and stays on that morning). An alarm with
 * "Also when I'm already up" ([WakeOccurrence.alsoWhenUp]) always rings. Pure.
 */
object AlarmSkip {
    /** A wake-up longer ago than this before the alarm is not this morning's. */
    val UP_WITHIN: Duration = Duration.ofHours(6)
    /** Without the night read: up once activity is seen this long after the wake-up ... */
    val ACTIVE_AFTER: Duration = Duration.ofMinutes(30)
    /** ... and that activity is this recent. */
    val ACTIVE_LATELY: Duration = Duration.ofMinutes(10)
    /** The phone's asleep after a skip counts once it lasted this long (it says asleep for a phone lying still too). */
    val ASLEEP_AGAIN: Duration = Duration.ofMinutes(20)
    /** How many marks are kept. */
    const val KEEP = 4

    /**
     * Whether you are up for the morning at [now]: today (the phone's [zone]) the phone saw you wake ([wokeAt]), it does
     * not say asleep now ([asleepSince] null), and the night's record was read ([nightOverAt], from [nightReadAt], only
     * with a [strongWake]) or the last activity ([activeAt], of its own: not the use of the phone that woke you) came [ACTIVE_AFTER] after the wake-up and within [ACTIVE_LATELY].
     */
    fun up(now: Instant, nightOverAt: Instant?, wokeAt: Instant?, asleepSince: Instant?, zone: ZoneId, activeAt: Instant? = null): Boolean {
        if (asleepSince != null && !asleepSince.isAfter(now)) return false
        val today = now.atZone(zone).toLocalDate()
        fun ok(t: Instant?) = t != null && !t.isAfter(now) && t.atZone(zone).toLocalDate() == today
        if (!ok(wokeAt)) return false
        if (ok(nightOverAt)) return true
        return activeAt != null && !activeAt.isAfter(now) && Duration.between(wokeAt, activeAt) >= ACTIVE_AFTER &&
            Duration.between(activeAt, now) <= ACTIVE_LATELY
    }

    /**
     * When this night's record was read, the one proof that the night is over; null: not read. A quiet night that ended
     * by the phone's wake-up (AWAKE) is that same wake-up again and one that ended by time (LATE) says nothing of the
     * person, so then only a record read of that night counts. [over]: the watch's last quiet night that is over, not of
     * [today]: this night's still holds. [read]: the last record read; [nightStart]: when this night's window started.
     */
    fun nightReadAt(over: NightGuard.Over?, read: NightGuard.NightRead?, nightStart: LocalDateTime?, today: LocalDate): LocalDateTime? = when {
        over != null && over.at.toLocalDate() != today -> null
        over?.by == NightGuard.OverBy.READ -> over.at
        nightStart == null -> null
        else -> read?.takeIf { it.of(nightStart) }?.at
    }

    /**
     * The wake-up came from more than the phone in use (its [basis] on the SLEEP_STOPPED): steps on the watch, a watch
     * button or the end of the Sleep API's night segment. Only then a read night completes the proof of being up. The
     * phone used once never does, and a basis that is not known counts as that.
     */
    fun strongWake(basis: String?): Boolean =
        basis == AwakeSigns.BASIS_WATCH_STEPS || basis == AwakeSigns.BASIS_WATCH_BUTTON || basis == SleepDetector.BASIS_SEGMENT

    /** A skipped alarm of [marks] is still ahead at [now]: seen asleep again, it comes back on. */
    fun ahead(marks: List<SkipMark>, now: Instant): Boolean = marks.any { it.skipped && now.isBefore(it.alarm) }

    /**
     * One look at [now]. [next]: the next wake-up not skipped; [marks]: those kept. First a skipped alarm whose time has
     * not come and you were asleep again since you were up, for [ASLEEP_AGAIN] with no activity ([activeAt]) since:
     * back on. Else the next alarm, when you are up ([up]) on its day, its window has not opened and you woke within
     * [UP_WITHIN] before it: skipped. [upActiveAt]: the activity that counts for [up]; [activeAt] is any, also a phone left lit.
     */
    fun step(now: Instant, next: WakeOccurrence?, marks: List<SkipMark>, nightOverAt: Instant?, wokeAt: Instant?, asleepSince: Instant?, zone: ZoneId, activeAt: Instant? = null,
        upActiveAt: Instant? = activeAt): SkipStep {
        val asleepLong = asleepSince != null && Duration.between(asleepSince, now) >= ASLEEP_AGAIN && (activeAt == null || activeAt.isBefore(asleepSince))
        if (asleepLong) marks.firstOrNull { it.skipped && now.isBefore(it.alarm) && asleepSince!!.isAfter(it.upAt) }
            ?.let { return SkipStep.BackOn(it.alarm, asleepSince!!) }
        val n = next ?: return SkipStep.None
        if (n.alsoWhenUp || marks.any { it.alarm == n.instant }) return SkipStep.None
        if (!now.isBefore(n.windowStart) || !up(now, nightOverAt, wokeAt, asleepSince, zone, upActiveAt)) return SkipStep.None
        if (n.at.withZoneSameInstant(zone).toLocalDate() != now.atZone(zone).toLocalDate()) return SkipStep.None
        val woke = wokeAt!!
        if (Duration.between(woke, n.instant) > UP_WITHIN) return SkipStep.None
        return SkipStep.Skip(n.instant, woke)
    }

    /**
     * When to look again ([step]) for a skipped alarm whose time has not come while the phone says asleep since
     * [asleepSince] (after the wake-up that skipped it): once asleep for [ASLEEP_AGAIN], before the alarm. Null: no
     * skipped alarm to bring back, not asleep, asleep that long already (this is that look), or too late. The app's own 2 min loop does not run in Doze.
     */
    fun recheckAt(now: Instant, marks: List<SkipMark>, asleepSince: Instant?): Instant? {
        val asleep = asleepSince ?: return null
        val mark = marks.filter { it.skipped && now.isBefore(it.alarm) && asleep.isAfter(it.upAt) }.minByOrNull { it.alarm } ?: return null
        // Asleep that long already: this look is the one (no new look until a new asleep).
        if (!now.isBefore(asleep + ASLEEP_AGAIN)) return null
        val at = asleep + ASLEEP_AGAIN + RECHECK_SLACK
        return at.takeIf { it.isBefore(mark.alarm) }
    }

    /** The look comes this long after [ASLEEP_AGAIN] is reached. */
    val RECHECK_SLACK: Duration = Duration.ofSeconds(30)

    /** [marks] after [s] at [now]: the past ones dropped, at most [KEEP]. */
    fun apply(marks: List<SkipMark>, s: SkipStep, now: Instant): List<SkipMark> {
        val kept = marks.filter { it.alarm.isAfter(now - Duration.ofDays(1)) }
        val out = when (s) {
            is SkipStep.Skip -> kept.filter { it.alarm != s.alarm } + SkipMark(s.alarm, s.upAt)
            is SkipStep.BackOn -> kept.map { if (it.alarm == s.alarm) it.copy(backOnAt = s.asleepAt) else it }
            SkipStep.None -> kept
        }
        return out.takeLast(KEEP)
    }

    /**
     * With several watches, whose night counts for "the night ended": the watch worn last night, known by its read
     * night record of this morning (it ended today, the phone's [now] day; the newest such), so a watch left on the
     * table never decides. [shown]: the watch to use when no record of this morning was read yet (one watch: always it).
     */
    fun nightWatch(shown: String?, reads: Map<String, io.github.excusemi.pulsesquared.utils.NightGuard.NightRead?>, now: java.time.LocalDateTime): String? =
        reads.entries.filter { (_, r) -> r != null && r.ended.toLocalDate() == now.toLocalDate() && !r.ended.isAfter(now) }
            .maxByOrNull { it.value!!.ended }?.key ?: shown

    /** The alarms skipped now (not back on). */
    fun skipped(marks: List<SkipMark>): Set<Instant> = marks.filter { it.skipped }.map { it.alarm }.toSet()

    /** What the watch's backup takes as handled: the last wake-up you were seen awake for, or a later skipped one. */
    fun handled(marks: List<SkipMark>, awake: Instant?): Instant? = (skipped(marks) + listOfNotNull(awake)).maxOrNull()

    fun encode(marks: List<SkipMark>): String = marks.joinToString(";") { "${it.alarm.toEpochMilli()},${it.upAt.toEpochMilli()},${it.backOnAt?.toEpochMilli() ?: "-"}" }

    fun decode(text: String?): List<SkipMark> = text.orEmpty().split(';').mapNotNull { row ->
        val p = row.split(',')
        if (p.size != 3) return@mapNotNull null
        val alarm = p[0].toLongOrNull() ?: return@mapNotNull null
        val up = p[1].toLongOrNull() ?: return@mapNotNull null
        SkipMark(Instant.ofEpochMilli(alarm), Instant.ofEpochMilli(up), p[2].toLongOrNull()?.let(Instant::ofEpochMilli))
    }
}

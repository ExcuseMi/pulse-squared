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
 * What is known of a morning's alarm before its time: [upAt] when you were seen up, or when "I'm up, skip" was [tapped].
 * The alarm stays planned either way and decides at its time ([AlarmTime]): a tap only makes it stay quiet or ask, never
 * ring at once, and takes the watch's smart alarm back. [backOnAt]: seen asleep again since then.
 */
data class SkipMark(val alarm: Instant, val upAt: Instant, val backOnAt: Instant? = null, val tapped: Boolean = false) {
    val skipped: Boolean get() = tapped && backOnAt == null
    val likely: Boolean get() = !tapped && backOnAt == null
}

/** What a look at the morning changes. */
sealed interface SkipStep {
    /** Up already: the person is asked whether to skip it, it is still on. */
    data class Likely(val alarm: Instant, val upAt: Instant) : SkipStep
    /** Asleep again: no longer up, and a tapped one's smart alarm on the watch comes back. */
    data class BackOn(val alarm: Instant, val asleepAt: Instant) : SkipStep
    data object None : SkipStep
}

/**
 * The wake-up alarm when you are up already. Once the phone says you are awake before the alarm's time, and either the
 * night's record was read ([nightReadAt]) after a wake-up known from more than the phone ([strongWake]) or you were
 * active again [ACTIVE_AFTER] after waking, that morning's alarm is marked likely up: the phone offers to skip it, and
 * nothing else changes before its time. An alarm with "Also when I'm already up" ([WakeOccurrence.alsoWhenUp]) always
 * rings. Pure.
 */
object AlarmSkip {
    /** A wake-up longer ago than this before the alarm is not this morning's. */
    val UP_WITHIN: Duration = Duration.ofHours(6)
    /** Without the night read: up once activity is seen this long after the wake-up ... */
    val ACTIVE_AFTER: Duration = Duration.ofMinutes(30)
    /** ... and that activity is this recent. */
    val ACTIVE_LATELY: Duration = Duration.ofMinutes(10)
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

    /** A skipped alarm of [marks] is still ahead at [now]: seen asleep again, the watch's smart alarm comes back. */
    fun ahead(marks: List<SkipMark>, now: Instant): Boolean = marks.any { it.skipped && now.isBefore(it.alarm) }

    /**
     * One look at [now]. [next]: the next wake-up; [marks]: those kept. First an alarm still to come and you were asleep
     * since you were up: back on at once, whatever moved since. Else the next alarm, when you are up ([up], with
     * [activeAt]) on its day and woke within [UP_WITHIN] before it: likely up.
     */
    fun step(now: Instant, next: WakeOccurrence?, marks: List<SkipMark>, nightOverAt: Instant?, wokeAt: Instant?, asleepSince: Instant?, zone: ZoneId, activeAt: Instant? = null): SkipStep {
        if (asleepSince != null) marks.firstOrNull { it.backOnAt == null && now.isBefore(it.alarm) && asleepSince.isAfter(it.upAt) }
            ?.let { return SkipStep.BackOn(it.alarm, asleepSince) }
        val n = next ?: return SkipStep.None
        if (n.alsoWhenUp || !now.isBefore(n.instant) || !up(now, nightOverAt, wokeAt, asleepSince, zone, activeAt)) return SkipStep.None
        if (n.at.withZoneSameInstant(zone).toLocalDate() != now.atZone(zone).toLocalDate()) return SkipStep.None
        val woke = wokeAt!!
        if (Duration.between(woke, n.instant) > UP_WITHIN || !news(marks, n.instant, woke)) return SkipStep.None
        return SkipStep.Likely(n.instant, woke)
    }

    /** Being up since [up] is new for [alarm]: no mark yet, or back on and up again after that asleep. */
    private fun news(marks: List<SkipMark>, alarm: Instant, up: Instant): Boolean =
        marks.none { it.alarm == alarm && (it.backOnAt == null || !up.isAfter(it.backOnAt)) }

    /** [marks] after [s] at [now]: the past ones dropped, at most [KEEP]. */
    fun apply(marks: List<SkipMark>, s: SkipStep, now: Instant): List<SkipMark> {
        val kept = marks.filter { it.alarm.isAfter(now - Duration.ofDays(1)) }
        val out = when (s) {
            is SkipStep.Likely -> if (!news(kept, s.alarm, s.upAt)) kept else kept.filter { it.alarm != s.alarm } + SkipMark(s.alarm, s.upAt)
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

    /** [marks] with the likely up [alarm] skipped by the tap at [now]; as they are when it is not marked likely up (it rings). */
    fun tap(marks: List<SkipMark>, alarm: Instant, now: Instant): List<SkipMark> =
        marks.map { if (it.alarm == alarm && it.likely) it.copy(upAt = now, tapped = true) else it }

    /** The alarms skipped now (not asleep since): their smart alarm on the watch is off. */
    fun skipped(marks: List<SkipMark>): Set<Instant> = marks.filter { it.skipped }.map { it.alarm }.toSet()

    fun encode(marks: List<SkipMark>): String = marks.joinToString(";") { "${it.alarm.toEpochMilli()},${it.upAt.toEpochMilli()},${it.backOnAt?.toEpochMilli() ?: "-"},${if (it.tapped) 1 else 0}" }

    /** Without the last field: a skip of an older version, not tapped. */
    fun decode(text: String?): List<SkipMark> = text.orEmpty().split(';').mapNotNull { row ->
        val p = row.split(',')
        if (p.size !in 3..4) return@mapNotNull null
        val alarm = p[0].toLongOrNull() ?: return@mapNotNull null
        val up = p[1].toLongOrNull() ?: return@mapNotNull null
        SkipMark(Instant.ofEpochMilli(alarm), Instant.ofEpochMilli(up), p[2].toLongOrNull()?.let(Instant::ofEpochMilli), p.getOrNull(3) == "1")
    }
}

package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.smartalarm.Mode
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** The watch's smart alarm: on or off, its time and window (the time and window only count when on). */
data class SmartValue(val on: Boolean, val minutes: Int, val window: Int = 30) {
    fun same(o: SmartValue) = on == o.on && (!on || (minutes == o.minutes && window == o.window))
}

/** A regular alarm slot of the watch: on or off, and its time (the time only counts when on). */
data class SlotValue(val on: Boolean, val minutes: Int) {
    fun same(o: SlotValue) = on == o.on && (!on || minutes == o.minutes)
}

/**
 * What the watch should hold now. [smart] and [backup] are null when the wake-up alarms leave them alone. [nextChange]:
 * when this changes by time alone (an occurrence passed or came within a day), for the exact job.
 */
data class WatchWant(val smart: SmartValue?, val backup: SlotValue?, val nextChange: Instant?)

/**
 * Maps the wake-ups onto the watch. Pure. Watch alarms have no date, they ring at the next time of day they name, so a
 * wake-up is written only within the day before it. The next wake-up's light-sleep window goes to the smart alarm;
 * [BACKUP] minutes after its time one regular alarm slot rings as a quiet backup, unless the person was up already
 * ([handled]: the wake-up the app saw end). [smartOff]: wake-ups whose smart alarm alone is taken back (the tap,
 * or proven up); it stays off for the minute of their time, as the next day's names the same time. The person never sees slots.
 */
object WatchAlarmMapper {
    val BACKUP: Duration = Duration.ofMinutes(3)
    private val DAY = Duration.ofDays(1)
    private val STEP = Duration.ofMinutes(1)

    /** [occ]: the wake-ups from [BACKUP] before [now] on, earliest first. */
    fun want(now: Instant, occ: List<WakeOccurrence>, zone: ZoneId, managed: Boolean, handled: Instant? = null, keepMinutes: Int = 7 * 60,
        smartOff: Set<Instant> = emptySet()): WatchWant {
        if (!managed) return WatchWant(null, null, null)
        val open = occ.filter { handled == null || it.instant > handled }
        fun within(t: Instant) = t > now && Duration.between(now, t) < DAY
        fun minutes(t: Instant) = t.atZone(zone).let { it.hour * 60 + it.minute }
        val s = open.firstOrNull { within(it.instant) && it.instant !in smartOff }?.takeUnless { smartOff.any { t -> now >= t && now < t + STEP } }
        val smart = s?.let { SmartValue(true, minutes(it.instant), it.window) } ?: SmartValue(false, keepMinutes)
        val b = open.map { it.instant + BACKUP }.firstOrNull(::within)
        val backup = b?.let { SlotValue(true, minutes(it)) } ?: SlotValue(false, keepMinutes)
        val times = occ.flatMap { o -> listOf(o.instant, o.instant + BACKUP) }.flatMap { t -> listOf(t + STEP, t - DAY + STEP) }
        return WatchWant(smart, backup, times.filter { it > now }.minOrNull())
    }

    /**
     * Whether [want] needs no write by what is known: each value as last seen or written (no failed write pending), or
     * as an edit on the watch is respected; a value the wake-up alarms leave alone (null) only when off or unknown. Pure.
     */
    fun unchanged(want: WatchWant, smart: Held<SmartValue>, backup: Held<SlotValue>): Boolean =
        holds(want.smart, smart, SmartValue::same) { it.on } && holds(want.backup, backup, SlotValue::same) { it.on }

    /**
     * Whether a read of the watch's wake-up alarms is held for the quiet night ([quiet]), also at a new link: there is
     * something to read ([reads]), what the app last saw or wrote is already the plan and no write failed. [left]: a
     * backup may be left behind under an earlier id of the watch ([leftBehind]); that one would ring at a time the
     * plan no longer wants, so the read goes ahead even in the quiet night (the one exception: a wrong alarm is worse
     * than a read at night). [due]: the hourly check is due ([checkDue]), read also in the quiet night. Pure.
     */
    fun quietHold(reads: Boolean, quiet: Boolean, want: WatchWant, smart: Held<SmartValue>, backup: Held<SlotValue>, failed: Boolean, left: Boolean = false, due: Boolean = false): Boolean =
        reads && quiet && !failed && !left && !due && unchanged(want, smart, backup)

    /** How often the watch's wake-up alarms are read and compared with the plan, also in the quiet night. */
    val CHECK_EVERY: Duration = Duration.ofHours(1)

    /**
     * Whether the hourly check is due: the watch's wake-up alarms were last read at [checkedAt] (null: never, or not
     * known), at least [CHECK_EVERY] before [now] (a clock set back counts as due). What the app knows may be stale (a
     * write under another id, an edit it missed), so in the quiet night too an hourly read compares the watch with the
     * plan: a wrong alarm is worse than a read at night. Pure.
     */
    fun checkDue(checkedAt: Instant?, now: Instant): Boolean =
        checkedAt == null || now.isBefore(checkedAt) || Duration.between(checkedAt, now) >= CHECK_EVERY

    /** How long a full check covers the checks a plan made again asks for, while the plan's alarms stay the same. */
    val PLAN_CHECK_QUIET: Duration = Duration.ofMinutes(2)

    /**
     * Whether a check asked for by a plan made again is left out: a full check ([lastAt], for [lastWant]) went through
     * less than [PLAN_CHECK_QUIET] before [now] and the plan wants the same smart alarm and backup. Not after a failed
     * write or with backups left to clear. A clock set back does not skip. Pure.
     */
    fun planCheckCovered(lastAt: Instant?, lastWant: WatchWant?, now: Instant, want: WatchWant, failed: Boolean, left: Boolean): Boolean =
        !failed && !left && lastAt != null && lastWant != null && !now.isBefore(lastAt) &&
            Duration.between(lastAt, now) < PLAN_CHECK_QUIET && lastWant.smart == want.smart && lastWant.backup == want.backup

    /**
     * The check that covers later plans made again ([planCheckCovered]) once a check for [want] ended at [at]: that
     * check when it [wentThrough], else none (a failed read or write never counts as checked). Pure.
     */
    fun lastCheckAfter(wentThrough: Boolean, at: Instant, want: WatchWant): Pair<Instant, WatchWant>? =
        if (wentThrough) at to want else null

    /**
     * The App line after "Wake-up alarms of <watch>: " of a check that broke off: not [read] (the read failed) or not
     * written, [why] it ran, and [cause] (blank: "the watch did not answer"). Pure.
     */
    fun brokenCheckLine(read: Boolean, why: String, cause: String): String {
        val c = cause.trim().trimEnd('.').ifBlank { "the watch did not answer" }
        val shown = if (c.length > 1 && c[1].isLowerCase()) c.replaceFirstChar { it.lowercaseChar() } else c
        return (if (read) "not read" else "not written") + " ($why): $shown, checked again at the next link or the hourly check"
    }

    /** The cause of a check that broke off after the smart alarm's read got no answer in time. */
    const val NO_ANSWER_IN_TIME = "the watch did not answer in time"

    /** The cause of a check that broke off when the link to the watch it ran on went down. */
    const val LINK_LOST = "the link to the watch was lost"

    /**
     * What ended a check that broke off, for [brokenCheckLine]: a smart alarm read that got [noAnswer] in time came first;
     * else the link that went down while it ran ([linkLost]: the link dropped, or no watch was left to call); else the
     * [error] itself. Pure.
     */
    fun brokenCause(noAnswer: Boolean, linkLost: Boolean, error: String): String = when {
        noAnswer -> NO_ANSWER_IN_TIME
        linkLost -> LINK_LOST
        else -> error
    }

    /**
     * Whether a check that broke off was still reading: its read of the alarms failed ([readFailed]), or it had not
     * started writing the watch yet ([writing] false). Else it broke off writing. Pure.
     */
    fun brokeOffReading(readFailed: Boolean, writing: Boolean): Boolean = readFailed || !writing

    /** "HH:MM", or "off". */
    fun shown(on: Boolean, minutes: Int): String = if (on) "%02d:%02d".format(java.util.Locale.ROOT, minutes / 60, minutes % 60) else "off"

    /** One difference of a check: [what] ("smart alarm", "alarm 4") on the watch and in the plan. */
    fun difference(what: String, watch: String, plan: String): String = "$what: watch $watch, plan $plan"

    /** The check's App line after "Wake-up alarms of <watch>: ": as planned, or what differed and whether the write went through (checked, read back). [kept]: an edit on the watch holds against the plan. */
    fun checkLine(differences: List<String>, written: Boolean, kept: Boolean = false): String = when {
        differences.isEmpty() && written && kept -> "checked: not as planned, the change made on the watch is kept"
        differences.isEmpty() && written -> "checked, as planned"
        differences.isEmpty() -> "not checked in full (the watch did not answer), tried again"
        written -> "differed: ${differences.joinToString("; ")}; written and read back"
        else -> "differed: ${differences.joinToString("; ")}; not written yet"
    }

    /**
     * The alarm the backup takes when it has none yet ([want] on): one that already rings at [want] (a backup the app
     * wrote under an earlier id of this watch, after a reinstall or a new pairing) rather than a second copy that would
     * keep ringing at that time every day, else the last one that is off; null when none. Pure.
     */
    fun claim(slots: List<SlotValue>, want: SlotValue?): Int? {
        if (want?.on != true) return null
        return slots.indices.firstOrNull { slots[it].on && slots[it].same(want) } ?: slots.indices.lastOrNull { !slots[it].on }
    }

    /**
     * Backups left behind: of [left] (an alarm index and what the wake-up alarms last wrote there under another id of
     * this watch), the alarms other than [slot] that still ring at exactly that time. One the person changed since is
     * theirs and stays. Pure.
     */
    fun leftBehind(slots: List<SlotValue>, slot: Int?, left: List<Pair<Int, SlotValue>>): Set<Int> =
        left.filter { (i, v) -> i != slot && v.on && i in slots.indices && slots[i].on && slots[i].same(v) }.mapTo(sortedSetOf()) { it.first }

    /**
     * The times of day (minutes) the wake-up alarms' backups ring at: [BACKUP] after each time of [alarms] (work days,
     * free days, holidays, also of alarms that are off now) and of the wake-ups [occ] (one-offs, appointments). Pure.
     */
    fun backupMinutes(alarms: List<WakeAlarm>, occ: List<WakeOccurrence>): Set<Int> {
        val wakes = alarms.flatMap { a ->
            listOfNotNull(a.time.hour * 60 + a.time.minute, a.free.minutes.takeIf { a.free.mode == Mode.OTHER },
                a.holiday?.takeIf { it.mode == Mode.OTHER }?.minutes)
        } + occ.map { it.at.hour * 60 + it.at.minute }
        return wakes.mapTo(sortedSetOf()) { (it + BACKUP.toMinutes().toInt()) % (24 * 60) }
    }

    /**
     * Backups left on the watch with no record of them (a reinstall, imported data, an id that changed): the alarms
     * other than [slot] that are on, have no name ([names]; the backup is written without one), ring at a backup time
     * of the wake-up alarms ([backupMinutes]), the person did not set to that time in the app ([own]: alarm index to
     * the minutes set there) and no watch content owner was picked for ([chosen]). Pure.
     */
    fun strays(slots: List<SlotValue>, names: List<String?>, slot: Int?, backupMinutes: Set<Int>, own: Map<Int, Int> = emptyMap(), chosen: Set<Int> = emptySet()): Set<Int> =
        slots.indices.filterTo(sortedSetOf()) { i ->
            val v = slots[i]
            i != slot && v.on && names.getOrNull(i).isNullOrBlank() && v.minutes in backupMinutes && own[i] != v.minutes && i !in chosen
        }

    /**
     * Whether the watch's smart alarm went off by ringing, not by the person: it was [known] on, is [held] off now, and
     * its ring window (from its window before its time up to its time) came round after the app last read it
     * ([seenAt]) and by [now]. Stopping a snooze turns the smart alarm off on the watch itself; the app sets it again
     * for the next wake-up. Unknown [seenAt]: no. Pure.
     */
    fun rangOff(held: SmartValue, known: SmartValue?, seenAt: Instant?, now: Instant, zone: ZoneId): Boolean {
        if (held.on || known?.on != true || seenAt == null || !now.isAfter(seenAt)) return false
        val last = now.atZone(zone).toLocalDate()
        var day = seenAt.atZone(zone).toLocalDate().minusDays(1)
        while (!day.isAfter(last)) {
            val end = day.atStartOfDay(zone).plusMinutes(known.minutes.toLong()).toInstant()
            val start = end.minus(Duration.ofMinutes(known.window.toLong()))
            if (!start.isAfter(now) && end.isAfter(seenAt)) return true
            day = day.plusDays(1)
        }
        return false
    }

    /** The smart alarm of a watch with factory settings, and each of its alarms. */
    val FACTORY_SMART = SmartValue(false, 7 * 60, 60)
    val FACTORY_SLOT = SlotValue(false, 12 * 60)

    /**
     * Whether the watch's alarm went to its [factory] value from another one the app [known] on: the watch was reset.
     * Turned off by hand it keeps its time, so that is told apart; one that already had the factory time is [unsure]. One
     * the app itself turned off says nothing: only that it is off is written, its time stays. Pure.
     */
    fun toFactory(held: SmartValue, known: SmartValue?): Boolean =
        held == FACTORY_SMART && known?.on == true && (known.minutes != held.minutes || known.window != held.window)
    fun toFactory(held: SlotValue, known: SlotValue?): Boolean = held == FACTORY_SLOT && known?.on == true && known.minutes != held.minutes

    /** Whether the smart alarm, planned at exactly the factory time and window, is off by hand or by a reset: the backup read after it tells. Pure. */
    fun unsure(held: SmartValue, known: SmartValue?): Boolean = held == FACTORY_SMART && known?.on == true && !toFactory(held, known)

    private fun <T> holds(w: T?, h: Held<T>, same: (T, T) -> Boolean, on: (T) -> Boolean): Boolean = when {
        w == null -> h.known?.let { !on(it) } ?: true
        h.respect != null && same(w, h.respect) -> true
        else -> h.attempted == null && h.known != null && same(w, h.known)
    }
}

/** What the app knows of one watch value: [known] last seen or written, [respect] the plan an edit on the watch holds against, [attempted] a write that failed. */
data class Held<T>(val known: T? = null, val respect: T? = null, val attempted: T? = null)

/** One sync of a value: what to write (null: nothing), the state, and whether the person changed it on the watch. */
data class SyncStep<T>(val write: T?, val state: Held<T>, val edited: Boolean = false)

/**
 * Keeps a watch value on the plan. An edit made on the watch (or on the watch settings page) is respected until the
 * plan changes, and reported once. A write that failed may have arrived later: the watch holding it is not an edit.
 */
object WatchSync {
    /**
     * [edits]: whether a difference may be the person's edit. In the quiet night it may not: the person sleeps, so a
     * watch that differs from what the app knew means the app's knowledge was stale, and the plan is written.
     */
    fun <T> step(want: T, held: T, s: Held<T>, same: (T, T) -> Boolean, edits: Boolean = true): SyncStep<T> {
        val known = s.known
        val tried = s.attempted
        val edit = edits && known != null && !same(held, known) && !same(held, want) && (tried == null || !same(held, tried))
        if (edit) return SyncStep(null, Held(held, want), edited = true)
        val r = s.respect
        if (r != null && same(want, r)) return SyncStep(null, Held(held, r))
        if (same(held, want)) return SyncStep(null, Held(held))
        return SyncStep(want, Held(held, attempted = want))
    }

    /** The write of [step] arrived. */
    fun <T> written(s: Held<T>): Held<T> = Held(s.attempted ?: s.known)
}

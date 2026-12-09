package io.github.excusemi.pulsesquared.wakeup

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
 * ([handled]: the wake-up the app saw end). The person never sees slots.
 */
object WatchAlarmMapper {
    val BACKUP: Duration = Duration.ofMinutes(3)
    private val DAY = Duration.ofDays(1)
    private val STEP = Duration.ofMinutes(1)

    /** [occ]: the wake-ups from [BACKUP] before [now] on, earliest first. */
    fun want(now: Instant, occ: List<WakeOccurrence>, zone: ZoneId, managed: Boolean, handled: Instant? = null, keepMinutes: Int = 7 * 60): WatchWant {
        if (!managed) return WatchWant(null, null, null)
        val open = occ.filter { handled == null || it.instant > handled }
        fun within(t: Instant) = t > now && Duration.between(now, t) < DAY
        fun minutes(t: Instant) = t.atZone(zone).let { it.hour * 60 + it.minute }
        val s = open.firstOrNull { within(it.instant) }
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
     * something to read ([reads]), what the app last saw or wrote is already the plan and no write failed. Pure.
     */
    fun quietHold(reads: Boolean, quiet: Boolean, want: WatchWant, smart: Held<SmartValue>, backup: Held<SlotValue>, failed: Boolean): Boolean =
        reads && quiet && !failed && unchanged(want, smart, backup)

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
    fun <T> step(want: T, held: T, s: Held<T>, same: (T, T) -> Boolean): SyncStep<T> {
        val known = s.known
        val tried = s.attempted
        val edit = known != null && !same(held, known) && !same(held, want) && (tried == null || !same(held, tried))
        if (edit) return SyncStep(null, Held(held, want), edited = true)
        val r = s.respect
        if (r != null && same(want, r)) return SyncStep(null, Held(held, r))
        if (same(held, want)) return SyncStep(null, Held(held))
        return SyncStep(want, Held(held, attempted = want))
    }

    /** The write of [step] arrived. */
    fun <T> written(s: Held<T>): Held<T> = Held(s.attempted ?: s.known)
}

package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant

/** Where a wake-up rang: the watch, the phone or both. */
enum class RangOn { WATCH, PHONE, BOTH }

/** The wake-ups of the last [WakeResults.DAYS] days: how many, how many rang, and the missed ones (newest first). */
data class WakeTally(val alarms: Int, val rang: Int, val missed: List<Morning>)

/**
 * The outcome of each wake-up alarm, from its morning record ([Mornings]): rang (where), or missed (why). Each alarm
 * ends with one "Wake-up result" line in the App log; the tally counts the kept mornings. Pure.
 */
object WakeResults {
    const val DAYS = 30L

    private val WATCH = setOf(MorningWhat.BUZZED, MorningWhat.WOKE_IN_WINDOW)
    private val PHONE = setOf(MorningWhat.RANG, MorningWhat.PHONE_RANG, MorningWhat.RANG_AGAIN, MorningWhat.STILL_IN_BED)
    private val MISSES = setOf(MorningWhat.MISSED, MorningWhat.NOT_FIRED)

    /**
     * The morning already has its result line as never gone off ([MorningWhat.NOT_FIRED], found at a start): the late
     * alarm's own "came too late" is not a second result (emu479b: two lines for one 07:00 alarm). Pure.
     */
    fun resultNoted(m: Morning?): Boolean = m?.steps.orEmpty().any { it.what == MorningWhat.NOT_FIRED }

    /** The morning already has its "came too late" result ([MorningWhat.MISSED]): no "never went off" after it. Pure. */
    fun lateNoted(m: Morning?): Boolean = m?.steps.orEmpty().any { it.what == MorningWhat.MISSED }

    /** Where the morning rang; null: nothing rang. */
    fun rangOn(m: Morning?): RangOn? {
        val what = m?.steps.orEmpty().map { it.what }.toSet()
        val watch = what.any { it in WATCH }
        val phone = what.any { it in PHONE }
        return when {
            watch && phone -> RangOn.BOTH
            watch -> RangOn.WATCH
            phone -> RangOn.PHONE
            else -> null
        }
    }

    /** Up before the alarm and nothing rang ([MorningWhat.UP_BEFORE]): not needed, neither rung nor missed. Pure. */
    fun notNeeded(m: Morning?): Boolean = rangOn(m) == null && m?.steps.orEmpty().any { it.what == MorningWhat.UP_BEFORE }

    /** The result line of the morning [m] of the alarm at [alarm] (a clock time), [up]: when awake (a clock time). Pure. */
    fun line(alarm: String, m: Morning?, up: String?): String {
        val on = rangOn(m)
        val awake = up?.let { ", awake at $it" } ?: ", no sign of being up"
        return "$alarm alarm, " + when {
            on != null -> "rang on ${on.name.lowercase()}$awake"
            notNeeded(m) -> "not needed: up before it" + (up?.let { " at $it" } ?: "")
            else -> "nothing rang$awake"
        }
    }

    /** Why the morning was missed ([MorningWhat.MISSED] or [MorningWhat.NOT_FIRED]); null: it rang, or no alarm. */
    fun missed(m: Morning): MorningWhat? = if (rangOn(m) != null) null else m.steps.firstOrNull { it.what in MISSES }?.what

    /** The tally of the mornings of the last [DAYS] days whose time has come; skipped and not needed mornings are no alarm. */
    fun tally(mornings: List<Morning>, now: Instant): WakeTally {
        val kept = mornings.filter { it.alarm <= now && it.alarm > now - Duration.ofDays(DAYS) }
        val rang = kept.count { rangOn(it) != null }
        val missed = kept.filter { missed(it) != null }.sortedByDescending { it.alarm }
        return WakeTally(rang + missed.size, rang, missed)
    }

    /**
     * The planned alarm whose time passed by more than [WakeUpMachine.STALE] (a late broadcast still rings until then; [late]: its own limit)
     * without the full alarm firing ([lastFired] before it); null: none. It never went off, unless it rang while the
     * phone was locked ([LockedWakeUp.rang]).
     */
    fun passed(planned: Instant?, lastFired: Instant?, now: Instant, late: Duration = WakeUpMachine.STALE): Instant? = planned?.takeIf {
        now > it + late && (lastFired == null || lastFired < it)
    }

    /** The alarm to keep as planned: one whose time just passed and may still fire stays, else [next]. */
    fun keepPlanned(old: Instant?, next: Instant?, lastFired: Instant?, now: Instant, late: Duration = WakeUpMachine.STALE): Instant? =
        if (old != null && old <= now && now <= old + late && (lastFired == null || lastFired < old)) old else next
}

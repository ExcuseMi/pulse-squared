package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import java.time.Instant
import java.time.ZonedDateTime

/**
 * Plans the next wake-up on the phone's alarms: the alarm itself as an alarm clock (it shows in the status bar and
 * wakes the phone from Doze) and an exact alarm at the start of its light-sleep window, when the app listens for you
 * waking.
 */
class WakeUpScheduler(private val port: Port) {
    interface Port {
        fun canSchedule(): Boolean
        /** [exact] false: Android does not allow exact alarms, the alarm is set as well as it allows (maybe late). */
        fun set(alarm: Instant, window: Instant?, phone: Boolean, exact: Boolean = true)
        fun cancel()
    }

    sealed interface Result {
        data class Planned(val next: WakeOccurrence) : Result
        /** No wake-up alarm is on. */
        data object Off : Result
        /** Android does not allow exact alarms: set inexact (it may come late); a notification and the Alarms page say so. */
        data class NotAllowed(val next: WakeOccurrence) : Result
    }

    fun replan(now: ZonedDateTime, alarms: List<WakeAlarm>, oneOffs: List<OneOff>, free: FreeDays, appts: List<Appointment>, lastFired: Instant?,
        skipped: Set<Instant> = emptySet()): Result {
        val next = WakePlanner.next(now, alarms, oneOffs, free, appts, lastFired, skipped)
        if (next == null) {
            port.cancel()
            return Result.Off
        }
        val exact = port.canSchedule()
        val phone = next.level == WakeLevel.WATCH_THEN_PHONE
        // A window that is open already is opened by the caller now; only a later one needs its alarm.
        port.set(next.instant, next.windowStart.takeIf { it < next.instant && it > now.toInstant() }, phone, exact)
        return if (exact) Result.Planned(next) else Result.NotAllowed(next)
    }
}

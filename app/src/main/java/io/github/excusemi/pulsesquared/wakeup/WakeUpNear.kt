package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant

/**
 * Whether a wake-up is on or close: work on the watch's link that can wait (a look for workouts when the app opens)
 * stays out of its way then. Pure but for [next], the alarm the phone is set for.
 */
object WakeUpNear {
    val SOON: Duration = Duration.ofMinutes(1)

    /** The alarm set on the phone ([WakeUpRuntime]'s scheduler); null: none. */
    @Volatile var next: Instant? = null

    /** Why other work waits at [now]; null: no wake-up rings, is due within [SOON], or has its awake check open. */
    fun why(state: WakeState, next: Instant?, now: Instant): String? {
        fun soon(at: Instant?) = at != null && !at.isBefore(now) && Duration.between(now, at) <= SOON
        return when (state) {
            is WakeState.Buzzing, is WakeState.Ringing, is WakeState.Asking -> "a wake-up rings"
            is WakeState.Checking, is WakeState.AwakeCheck -> "the wake-up's awake check is open"
            is WakeState.Snoozed -> "a wake-up is due within a minute".takeIf { soon(state.until) }
            is WakeState.Early -> "a wake-up is due within a minute".takeIf { soon(state.alarm) }
            is WakeState.Idle -> "a wake-up is due within a minute".takeIf { soon(next) }
        }
    }

    fun why(context: android.content.Context): String? = why(WakeUpRuntime.controller(context).state.value, next, Instant.now())
}

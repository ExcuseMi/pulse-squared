package io.github.excusemi.pulsesquared.zones

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource

/**
 * While a workout started in the app runs on a watch without a live heart rate, the watch's heart rate history is read
 * every [MS] instead of the setting's period, so the workout page shows a heart rate about every minute. Only then:
 * never faster than [MS], never outside an app workout, so the watch battery cost stays with the workout.
 */
object WorkoutReads {
    const val MS = 60_000L

    @Volatile var active: Boolean = false
        set(v) {
            if (field != v) AppLog.log(LogSource.App, if (v) "Workout: the watch is read every minute until the workout ends" else "Workout: the watch is read as usual again")
            field = v
        }

    /** True when a workout that starts now needs the fast read: the watch has no live heart rate, or it is not known yet. Pure. */
    fun needed(liveHeartRate: Boolean?): Boolean = liveHeartRate != true

    /** The period of the background read: [MS] during such a workout (also when the setting is off), [setting] otherwise. Pure. */
    fun interval(setting: Long, inWorkout: Boolean = active): Long = if (inWorkout) MS else setting
}

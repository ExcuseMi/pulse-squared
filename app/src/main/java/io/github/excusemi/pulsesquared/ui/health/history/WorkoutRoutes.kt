package io.github.excusemi.pulsesquared.ui.health.history

import io.github.excusemi.pulsesquared.history.RoutePointRow
import io.github.excusemi.pulsesquared.history.WorkoutRoute
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSampleRow
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WorkoutView
import io.github.excusemi.pulsesquared.plugins.HistoryRecords
import io.github.excusemi.pulsesquared.runlocation.LiveWorkout

/** The [WorkoutView]s the workout page gives the plugins' cards ([io.github.excusemi.pulsesquared.ui.activities.WorkoutSlots]). Pure. */
object WorkoutRoutes {
    /** A stored workout with its phone positions ([phone], in its window) and samples; null when neither has a position. */
    fun view(watch: String?, w: WorkoutRow, phone: List<RoutePointRow>, samples: List<WorkoutSampleRow>): WorkoutView? {
        val p = WorkoutRoute.phoneStretches(phone)
        val s = WorkoutRoute.watchStretches(samples)
        if (p.isEmpty() && s.isEmpty()) return null
        return WorkoutView(watch?.takeIf { it.isNotBlank() }?.let(::WatchId), HistoryRecords.workout(w), p, s)
    }

    /** The workout that runs now: its route so far and where the phone is. */
    fun live(s: LiveWorkout.Session, watch: String?): WorkoutView = WorkoutView(
        watch?.takeIf { it.isNotBlank() }?.let(::WatchId), null,
        phoneRoute = s.stretches.filter { it.isNotEmpty() }.map { st -> st.map { it.position() } },
        current = s.current?.position(),
    )
}

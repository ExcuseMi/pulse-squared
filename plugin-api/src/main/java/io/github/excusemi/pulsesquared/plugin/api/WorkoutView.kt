package io.github.excusemi.pulsesquared.plugin.api

import java.time.ZoneId

/**
 * A workout as the workout page shows it, for a plugin's card there ([PluginUi.workoutCard]). Made by the host; served
 * only to a plugin that declares [DataUse.ROUTES]. Since 0.4.26.
 *
 * [workout] is the stored workout; null for the one that runs now with the phone's GPS ([live]). [phoneRoute] is the
 * route the phone recorded, as stretches (a pause, a gap or a new link starts a new one; never joined by a line):
 * stored for a past workout, so far for the live one. [watchRoute] is the watch's own GPS positions, as stretches (a
 * watch with GPS; empty otherwise). [current] is where the phone is now (live only; null before the first position).
 * [zone] is the time zone the page shows times in.
 */
data class WorkoutView(
    val watch: WatchId?,
    val workout: WorkoutRecord?,
    val phoneRoute: List<List<RoutePosition>> = emptyList(),
    val watchRoute: List<List<RoutePosition>> = emptyList(),
    val current: RoutePosition? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    /** The workout that runs now. */
    val live: Boolean get() = workout == null
}

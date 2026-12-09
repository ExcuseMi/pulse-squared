package io.github.excusemi.pulsesquared.runlocation

import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.time.Instant

/**
 * The plugins' live workout events ([WatchEvent.WorkoutStarted], [WatchEvent.WorkoutPosition],
 * [WatchEvent.WorkoutStopped]) from the phone's GPS session ([PhoneDistance]): a start when a new session runs, each
 * counted position, while paused a position at most every [PAUSED_EVERY_MS], a stop when the session ends. [watchKey]
 * turns the link key of the session (an address) into the watch's id. Pure apart from [sink].
 */
class LiveWorkoutEvents(private val watchKey: (String) -> String, private val sink: (WatchEvent) -> Unit) {
    private var session: Pair<String, Long>? = null
    private var pausedAtMs = Long.MIN_VALUE

    /** The session's state changed. */
    @Synchronized
    fun onState(s: PhoneDistance.State) {
        val running = s.phase != PhoneDistance.Phase.IDLE && s.watch != null
        val now = if (running) s.watch!! to s.startedAtMs else null
        val before = session
        if (now == before) return
        if (before != null) sink(WatchEvent.WorkoutStopped(WatchId(watchKey(before.first)), Instant.now()))
        if (now != null) sink(WatchEvent.WorkoutStarted(WatchId(watchKey(now.first)), Instant.ofEpochMilli(now.second)))
        session = now
        pausedAtMs = Long.MIN_VALUE
    }

    /** A counted position ([PhoneDistance.Ports.route]). */
    fun onPosition(watch: String, fix: Fix) = sink(position(watch, fix, paused = false))

    /** A position while paused ([PhoneDistance.Ports.pausedFix]): at most one every [PAUSED_EVERY_MS]. */
    @Synchronized
    fun onPausedFix(watch: String, fix: Fix) {
        if (pausedAtMs != Long.MIN_VALUE && fix.timeMs - pausedAtMs < PAUSED_EVERY_MS) return
        pausedAtMs = fix.timeMs
        sink(position(watch, fix, paused = true))
    }

    private fun position(watch: String, fix: Fix, paused: Boolean) = WatchEvent.WorkoutPosition(
        WatchId(watchKey(watch)), Instant.ofEpochMilli(fix.timeMs), fix.lat, fix.lon, fix.accuracyM?.toDouble(), paused,
    )

    companion object {
        const val PAUSED_EVERY_MS = 10_000L

        /** Set when the plugins start ([io.github.excusemi.pulsesquared.plugins.PluginHub]); null: nobody listens. */
        @Volatile var current: LiveWorkoutEvents? = null
    }
}

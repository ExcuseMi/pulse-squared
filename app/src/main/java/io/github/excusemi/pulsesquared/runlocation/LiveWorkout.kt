package io.github.excusemi.pulsesquared.runlocation

import io.github.excusemi.pulsesquared.history.RoutePoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The workout that runs with the phone's GPS now, for the Workouts tab's live card: the route so far (thinned as the
 * saved one, [RouteThinner]), the last counted position, the metres sent to the watch, the start and the paused time.
 * In memory only; fed by [PhoneDistance] (its state and its counted positions). Null when no session runs.
 */
object LiveWorkout {
    enum class Status { WAITING, RUNNING, PAUSED }

    data class Session(
        val watch: String,
        val startedAtMs: Long,
        /** Metres sent to the watch ([PhoneDistance.State.meters]). */
        val meters: Int = 0,
        val paused: Boolean = false,
        /** Paused time before the current pause. */
        val pausedMs: Long = 0,
        /** When the current pause began (null: not paused). */
        val pausedAtMs: Long? = null,
        /** The route so far: one list per stretch (a pause or a gap is not joined). */
        val stretches: List<List<RoutePoint>> = emptyList(),
        /** The last counted position (the dot), or null before the first fix. */
        val current: RoutePoint? = null,
        /** The counted metres of the last [PACE_WINDOW_MS] or so: (time, metres since the previous position). */
        val recent: List<Pair<Long, Double>> = emptyList(),
    ) {
        val status: Status get() = when { paused -> Status.PAUSED; current == null -> Status.WAITING; else -> Status.RUNNING }

        /** Time since the start, paused time left out. */
        fun elapsedMs(now: Long): Long = ((pausedAtMs ?: now) - startedAtMs - pausedMs).coerceAtLeast(0)

        /** Metres per second over the last [PACE_WINDOW_MS]; null when paused, waiting, or too little to tell. */
        fun speedMs(now: Long): Double? {
            if (status != Status.RUNNING) return null
            val inWindow = recent.filter { now - it.first <= PACE_WINDOW_MS + STALE_MS }
            if (inWindow.isEmpty()) return null
            val span = (now - (inWindow.first().first - SAMPLE_MS)).coerceAtLeast(1)
            if (span < MIN_SPAN_MS) return null
            val m = inWindow.sumOf { it.second }
            return if (m <= 0.0) null else m / (span / 1000.0)
        }
    }

    /** Pace and speed come from about this much of the latest distance. */
    const val PACE_WINDOW_MS = 30_000L
    /** Less than this to go on: no pace yet. */
    const val MIN_SPAN_MS = 10_000L
    /** A little slack for the window (positions come about every second). */
    private const val STALE_MS = 2_000L
    private const val SAMPLE_MS = 1_000L

    private val _state = MutableStateFlow<Session?>(null)
    val state: StateFlow<Session?> = _state

    @Volatile var clock: () -> Long = System::currentTimeMillis
    private val thinner = RouteThinner()
    private var last: Fix? = null

    /** Follows [PhoneDistance.state]; called once when the app starts. */
    fun install() {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            PhoneDistance.state.collect { onState(it) }
        }
    }

    /** The phone's GPS session changed: start, pause, resume, distance sent, end. */
    @Synchronized
    fun onState(s: PhoneDistance.State) {
        val cur = _state.value
        val watch = s.watch
        if (s.phase == PhoneDistance.Phase.IDLE || watch == null) {
            if (cur != null) { _state.value = null; thinner.reset(); last = null }
            return
        }
        val now = clock()
        val base = if (cur == null || cur.watch != watch || cur.startedAtMs != s.startedAtMs) {
            thinner.reset(); last = null
            Session(watch, s.startedAtMs)
        } else cur
        val paused = s.phase == PhoneDistance.Phase.SUSPENDED
        _state.value = when {
            paused && !base.paused -> base.copy(paused = true, pausedAtMs = now, recent = emptyList())
            !paused && base.paused -> base.copy(paused = false, pausedMs = base.pausedMs + (now - (base.pausedAtMs ?: now)), pausedAtMs = null)
            else -> base
        }.copy(meters = s.meters)
    }

    /** A counted position of the running session ([PhoneDistance.Ports.route]); [newStretch]: after a start, resume or link back. */
    @Synchronized
    fun onPosition(fix: Fix, newStretch: Boolean) {
        val s = _state.value ?: return
        val p = RoutePoint(fix.lat, fix.lon, fix.timeMs)
        val prev = last
        val metres = if (!newStretch && prev != null) PhoneDistanceFilter.metersBetween(prev.lat, prev.lon, fix.lat, fix.lon) else 0.0
        last = fix
        val recent = (if (newStretch) emptyList() else s.recent.filter { fix.timeMs - it.first <= PACE_WINDOW_MS }) + (fix.timeMs to metres)
        val kept = thinner.take(fix, newStretch)
        val stretches = when {
            kept == null -> s.stretches
            newStretch || s.stretches.isEmpty() -> s.stretches + listOf(listOf(p))
            else -> s.stretches.dropLast(1) + listOf(s.stretches.last() + p)
        }
        _state.value = s.copy(stretches = stretches, current = p, recent = recent)
    }

    /**
     * The session with the time to show it at, about every [periodMs] while one runs (the card's pace, not the
     * positions'); null once none runs. Waits without polling while there is none.
     */
    fun snapshots(periodMs: Long = 2_000L): kotlinx.coroutines.flow.Flow<Pair<Session, Long>?> = kotlinx.coroutines.flow.flow {
        while (true) {
            val s = _state.value
            if (s == null) {
                emit(null)
                _state.first { it != null }
                continue
            }
            emit(s to clock())
            kotlinx.coroutines.delay(periodMs)
        }
    }

    /** Only for tests. */
    internal fun resetForTest() { _state.value = null; thinner.reset(); last = null; clock = System::currentTimeMillis }
}

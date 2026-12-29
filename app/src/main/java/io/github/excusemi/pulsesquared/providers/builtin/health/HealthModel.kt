package io.github.excusemi.pulsesquared.providers.builtin.health

import io.github.excusemi.pulsesquared.autolight.HrMeasuring
import io.github.excusemi.pulsesquared.battery.BatteryNow
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** One heart rate value: [atMs] epoch, [reliability] as the watch gave it (0 to 100, null: counts as trusted, see HrTrust). */
data class HrSample(val atMs: Long, val bpm: Int, val reliability: Int? = null)

/** The steps of one hour starting at [startMs]; null steps: a gap (the watch gave no value), never 0. */
data class HourSteps(val startMs: Long, val steps: Int?)

/** One day: its steps, the watch's resting heart rate and the times the watch gave its own step reminder. */
data class DayHealth(val date: LocalDate, val steps: Int? = null, val hrRest: Int? = null, val stepReminders: List<LocalTime> = emptyList())

/**
 * What the engine looks at for one [watch] at [nowMs]: the stored days (the last weeks, for the baseline), the hours
 * and heart rate of today and yesterday, the step goal set on the watch, the battery as the screens show it,
 * asleep (null: not known), [upSinceMs] the moment the person was last up (the end of the last night or nap; null: not
 * known) and [nightHeld] why the night is not over yet (the quiet night on, the night not read; null: it is),
 * and when the watch is set to measure the heart rate ([measuring]).
 */
data class HealthSnapshot(
    val watch: String,
    val nowMs: Long,
    val zone: ZoneId,
    val days: List<DayHealth> = emptyList(),
    val hours: List<HourSteps> = emptyList(),
    val hr: List<HrSample> = emptyList(),
    val stepGoal: Int? = null,
    val battery: BatteryNow? = null,
    val asleep: Boolean? = null,
    val upSinceMs: Long? = null,
    val nightHeld: String? = null,
    val measuring: HrMeasuring = HrMeasuring.ALWAYS,
)

/** Where the engine's data comes from; tests use a fake. */
fun interface HealthDataSource {
    fun snapshot(watch: String, nowMs: Long): HealthSnapshot?
}

enum class HealthSignalKind(val id: String) {
    RHR_HIGH("rhr_high"), STILL("still"), STEP_GOAL("step_goal"), BATTERY_LOW("battery_low");
}

/** A signal to send, with what its words need. [key] is unique per occurrence (the dedupe key). */
sealed interface HealthSignal {
    val kind: HealthSignalKind
    val key: String

    data class RhrHigh(val date: LocalDate, val bpm: Int, val baseline: Int) : HealthSignal {
        override val kind get() = HealthSignalKind.RHR_HIGH
        override val key get() = "health:rhr_high:$date"
    }

    /** No movement from [fromMs] to [toMs] (two whole hours), [steps] in that time. */
    data class Still(val fromMs: Long, val toMs: Long, val steps: Int, val label: String) : HealthSignal {
        override val kind get() = HealthSignalKind.STILL
        override val key get() = "health:still:$label"
    }

    data class StepGoal(val date: LocalDate, val steps: Int, val goal: Int) : HealthSignal {
        override val kind get() = HealthSignalKind.STEP_GOAL
        override val key get() = "health:step_goal:$date"
    }

    data class BatteryLow(val now: BatteryNow) : HealthSignal {
        override val kind get() = HealthSignalKind.BATTERY_LOW
        override val key get() = "health:battery_low:${now.atMs}"
    }
}

/** Why a signal whose condition was met did or did not go out; the App log line comes from [HealthLog]. */
data class HealthDecision(val kind: HealthSignalKind, val sent: Boolean, val why: String)

/**
 * What the engine keeps per watch: the keys sent (with their time, kept [HealthRules.KEEP_KEYS_MS]), the time of the
 * last send of each kind (cooldowns), the end of the last still spell told (re-armed by movement) and the low battery
 * state of the existing alert.
 */
data class HealthState(
    val sent: Map<String, Long> = emptyMap(),
    val lastSent: Map<String, Long> = emptyMap(),
    val stillToldUntilMs: Long? = null,
    val batteryAlerted: Boolean = false,
    val batteryLastAtMs: Long? = null,
)

data class HealthResult(val signals: List<HealthSignal>, val state: HealthState, val decisions: List<HealthDecision>)

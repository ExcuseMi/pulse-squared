package io.github.excusemi.pulsesquared.providers.builtin.health

/** The App log lines of the health signals, pure. Numbers and reasons only, never a message's words. */
object HealthLog {
    fun name(kind: HealthSignalKind): String = when (kind) {
        HealthSignalKind.RHR_HIGH -> "resting heart rate higher than usual"
        HealthSignalKind.STILL -> "no movement for 2 h"
        HealthSignalKind.STEP_GOAL -> "step goal reached"
        HealthSignalKind.BATTERY_LOW -> "watch battery low"
    }

    /** "Health signal resting heart rate higher than usual (watch ab12): fired, 74 bpm, usual 61 bpm (over 71)". */
    fun line(watch: String, d: HealthDecision): String =
        "Health signal ${name(d.kind)} (watch $watch): " + (if (d.sent) "fired, " else "held back, ") + d.why
}

package io.github.excusemi.pulsesquared.autolight

/**
 * What the health reads said about wearing the watch, kept between reads: the last time it was seen worn, the last
 * time it was seen taken off (0: never) and the read's values the next read is compared with. [why] says what set
 * the newer of the two times, for the log.
 */
data class WornMarks(
    val wornAt: Long = 0,
    val offAt: Long = 0,
    val steps: Long? = null,
    val hr: Long? = null,
    val why: String = "",
)

/**
 * The one "worn" judgement: the face, the While routines (light, sound) and the worn condition all read it. Pure.
 * Worn: seen worn in the last [AutoLightPlan.WORN_MS], and not taken off since. A read is worn when its steps or heart
 * rate moved, or the history has a fresh trusted heart rate; it is taken off when the history says so
 * ([AutoLightPlan.offWrist]) unless steps came since the read before while worn (the history's hours may not have them
 * yet, and a watch that counts steps is on a wrist), or [AutoLightPlan.WALK_STEPS] or more came while taken off.
 */
object Worn {
    fun worn(m: WornMarks, now: Long) = m.wornAt > m.offAt && now - m.wornAt < AutoLightPlan.WORN_MS

    /**
     * [m] after a health read at [at] with [steps] and [hr] (null: not given), [offWrist] and the newest trusted heart rate [hrAt] (0: none).
     * [hrTells] false: the watch was not to measure all along ([AutoLightPlan.stopTells]), so a taken off kept from before is dropped.
     */
    fun read(m: WornMarks, at: Long, steps: Long?, hr: Long?, offWrist: Boolean, hrAt: Long, hrTells: Boolean = true): WornMarks {
        val lastSteps = m.steps ?: steps
        val lastHr = m.hr ?: hr
        val stepsMoved = steps != null && steps != lastSteps
        val hrMoved = hr != null && hr != lastHr
        val gained = if (steps != null && lastSteps != null && steps > lastSteps) steps - lastSteps else 0L
        // While worn any step keeps it on; once taken off, a few steps from handling it do not put it back on.
        val keeps = if (worn(m, at)) gained > 0 else gained >= AutoLightPlan.WALK_STEPS
        val off = offWrist && !keeps
        // Taken off keeps the last worn time, it only stops counting as worn.
        val wornAt = if (off) m.wornAt else maxOf(if (stepsMoved || hrMoved) at else m.wornAt, hrAt)
        val offAt = if (off) at else if (hrTells) m.offAt else 0L
        val why = when {
            off -> "no heart rate sample at all for ${AutoLightPlan.OFF_WRIST_MS / 60_000} min after a run of values, and " +
                if (gained > 0) "$gained steps since the read before are no walk" else "no steps since the read before"
            offWrist -> "$gained steps since the read before ($lastSteps to $steps), though no trusted heart rate for ${AutoLightPlan.OFF_WRIST_MS / 60_000} min"
            stepsMoved -> "the steps moved ($lastSteps to $steps)"
            hrMoved -> "the heart rate moved ($lastHr to $hr)"
            wornAt == hrAt && hrAt > m.wornAt -> "a fresh trusted heart rate"
            offAt != m.offAt -> "the heart rate stopped, but the watch is not set to measure all along"
            else -> m.why
        }
        return WornMarks(wornAt, offAt, steps ?: m.steps, hr ?: m.hr, why)
    }

    /** [m] with a trusted heart rate at [hrAt] (0: none): worn then, unless taken off after it. */
    fun heartRate(m: WornMarks, hrAt: Long): WornMarks =
        if (hrAt > m.wornAt) m.copy(wornAt = hrAt, why = "a fresh trusted heart rate") else m

    /** Why [m] is worn or not at [now], for the log. */
    fun describe(m: WornMarks, now: Long): String = when {
        m.wornAt == 0L && m.offAt == 0L -> "never seen worn"
        m.offAt != 0L && m.offAt >= m.wornAt -> "taken off, seen ${(now - m.offAt) / 60_000} min ago: ${m.why}"
        worn(m, now) -> "worn ${(now - m.wornAt) / 60_000} min ago: ${m.why}"
        else -> "no steps or heart rate change for ${AutoLightPlan.WORN_MS / 3_600_000L} hours"
    }
}

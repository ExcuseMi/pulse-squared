package io.github.excusemi.pulsesquared.history

import org.avmedia.gshockapi.model.HeartRateSlot

/**
 * Whether a heart rate sample can be trusted: the watch gives each one a reliability (0, 25, 50, 75 or 100). The
 * spikes after the watch is put on come with 0 or 25, so those are left out of the highest and lowest, the zones, the
 * insights, the night's line and the heart rate now; they stay stored, and charts draw them dimmed. A sample without a
 * reliability (stored before it was read) counts as trusted.
 */
object HrTrust {
    /** At or below this the watch itself does not trust the value. */
    const val LOW = 25

    fun trusted(reliability: Int?): Boolean = reliability == null || reliability > LOW
}

val HrSlotRow.trusted: Boolean get() = HrTrust.trusted(reliability)

val HeartRateSlot.trusted: Boolean get() = HrTrust.trusted(reliability)

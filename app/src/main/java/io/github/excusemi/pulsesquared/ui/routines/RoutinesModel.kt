package io.github.excusemi.pulsesquared.ui.routines

import android.content.Context
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.ui.device.AutoRow
import io.github.excusemi.pulsesquared.ui.device.AutoStatus

/**
 * What the Routines tab says of one watch: what is on. Read off the main thread by [RoutinesCounts.load]. Nothing here
 * turns anything on.
 */
data class RoutinesCounts(
    /** The routines that are on for this watch (While routines and routines). */
    val routinesOn: Int = 0,
    /** What fills the watch: the slot kinds the app or a plugin fills here, in order. */
    val slotKinds: List<SlotKind> = emptyList(),
    /** Places and phone: the phone events that are on. */
    val phoneEventsOn: Int = 0,
) {
    companion object {
        /** The read for [watch] (its key) named [name]. */
        fun load(context: Context, watch: String, name: String): RoutinesCounts {
            val whilesOn = runCatching { io.github.excusemi.pulsesquared.routines.WhileRunner.store(context).all(watch).count { it.on } }.getOrDefault(0)
            val routinesOn = runCatching {
                io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(context).all.value.count { it.on && it.isFor(watch) }
            }.getOrDefault(0)
            val slots = runCatching { LiveContent.rows(watch, name).map { it.slot.kind }.distinct() }.getOrDefault(emptyList())
            return RoutinesCounts(whilesOn + routinesOn, slots, phoneEventsOn(context))
        }

        /** Places and phone: the phone events that are on (for all watches). */
        fun phoneEventsOn(context: Context): Int =
            runCatching { PhoneEventsRuntime.settings(context).let { st -> PhoneSource.entries.count { st.state(it).on } } }.getOrDefault(0)
    }
}

/** The live line of "Changing by itself": the rows whose feature is on, the first one shown. Pure. */
object ChangingNow {
    /** The rows that change something by themselves now (a feature that is off changes nothing). */
    fun active(rows: List<AutoRow>): List<AutoRow> = rows.filter { r ->
        when (val s = r.status) {
            is AutoStatus.Face -> s.on
            is AutoStatus.Heart -> s.mode == io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.AUTO
            is AutoStatus.Rule -> s.on
        }
    }
}

package io.github.excusemi.pulsesquared.ui.routines

import android.content.Context
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersRunner
import io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.ui.device.AutoRow
import io.github.excusemi.pulsesquared.ui.device.AutoStatus
import io.github.excusemi.pulsesquared.watch.AppStores

/**
 * What the Routines tab says of one watch, row by row: each row's count of what is on. Read off the main thread by
 * [RoutinesCounts.load]; the plugins' counts come from the plugin list on screen. Nothing here turns anything on.
 */
data class RoutinesCounts(
    /** Phone apps that send to this watch; null: phone notifications off. */
    val phoneApps: Int? = null,
    /** Calendars with reminders on for this watch. */
    val calendarsOn: Int = 0,
    /** Other kinds of notifications on (health alerts, weather, mail, ntfy, plugins). */
    val othersOn: Int = 0,
    /** The person's routines that are on (the watch button counts as one where the watch has it). */
    val routinesOn: Int = 0,
    /** What fills the watch: the slot kinds the app or a plugin fills here, in order. */
    val slotKinds: List<SlotKind> = emptyList(),
    /** Places and phone: the phone events that are on. */
    val phoneEventsOn: Int = 0,
) {
    /** All kinds of notification that are on, phone apps counted as one. */
    val notificationsOn: Int get() = (if (phoneApps != null) 1 else 0) + calendarsOn + othersOn

    companion object {
        /** The event routines of [all] that are on for [watch] (the button separately: [button]); load adds the While routines. */
        fun routinesOn(all: List<Binding>, watch: String, button: Boolean): Int =
            all.count { it.on && it.id != Binding.BUTTON && it.isFor(watch) } + (if (button) 1 else 0)

        /** The read for [watch] (its key) named [name]; [button]: the watch has the phone-finder button. */
        fun load(context: Context, watch: String, name: String, button: Boolean): RoutinesCounts {
            val phone = runCatching { AppStores.phoneNotifications(context) }.getOrNull()
            val phoneApps = runCatching { phone?.takeIf { it.on(watch) }?.chosen(watch)?.size }.getOrNull()
            val calendars = runCatching { CalendarRemindersRunner.ui(context, watch).let { u -> u.shared.count { u.setup(it.id).on } } }.getOrDefault(0)
            val others = runCatching {
                val store = SourceStore(AppStores.watchStore(context))
                ProviderRegistry.app.refresh().filter { it.id != ProviderId.PHONE && it.id != ProviderId.CALENDAR }.sumOf { p ->
                    p.sources.count { s -> store.saved(s.key(p.id), watch)?.on ?: s.defaultOn }
                }
            }.getOrDefault(0)
            val whilesOn = runCatching { io.github.excusemi.pulsesquared.routines.WhileRunner.store(context).all(watch).count { it.on } }.getOrDefault(0)
            val routines = runCatching { routinesOn(LiveBindings.store(context).all(), watch, button) }.getOrDefault(if (button) 1 else 0) + whilesOn
            val slots = runCatching { LiveContent.rows(watch, name).map { it.slot.kind }.distinct() }.getOrDefault(emptyList())
            return RoutinesCounts(phoneApps, calendars, others, routines, slots, phoneEventsOn(context))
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

package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.phoneevents.PhoneFacts
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.LocalDate

/**
 * Holiday mode as phone events: HOLIDAY_STARTED (with the last day, when there is one) when it is on, HOLIDAY_ENDED when it
 * was on and is over (the end day passed, or turned off). The rules themselves (forwarding, reminders) never wait for
 * these events: they read the dates. The events are for Recent and for plugins, sent when the app starts, when the person
 * changes the holiday and at each background wake-up, so an end can be a few minutes late there.
 */
object HolidaySync {
    /** What to say now: [active] is the holiday on today (null: none), [last] the latest event of the state. Null: nothing new. Pure. */
    fun plan(active: Holiday?, last: Event?): Pair<EventKind, Map<String, EventField>>? {
        if (active == null) return if (last?.kind == EventKind.HOLIDAY_STARTED) EventKind.HOLIDAY_ENDED to emptyMap() else null
        val fields = active.until?.let { mapOf(PhoneEventKinds.UNTIL to EventField(it.toString())) }.orEmpty()
        return if (last?.kind == EventKind.HOLIDAY_STARTED && last.fields == fields) null else EventKind.HOLIDAY_STARTED to fields
    }

    /** Brings the events up to date with the stored holiday; safe to call often. */
    fun run(context: Context, today: LocalDate = LocalDate.now()) {
        runCatching {
            val active = AppStores.holiday(context).active(today)
            plan(active, PhoneFacts.latest(EventKind.HOLIDAY_STARTED))?.let { (kind, fields) -> PhoneFacts.post(kind, fields) }
        }
    }
}

package io.github.excusemi.pulsesquared.providers.builtin.calendar

import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.SharedCalendars
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderSupplier
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceRef
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceSpec
import io.github.excusemi.pulsesquared.providers.core.WhenRef
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Calendar reminders as a provider (app:calendar), declared like any plugin's: one source per shared calendar. Each
 * keeps its own fields (how early, all-day events, the wait limit, merged moments) behind [ReminderStore] and its rule
 * (When keys `when.calendar_reminders@<id>`). A calendar starts off; its messages wait until their deadline.
 */
object CalendarProvider : ProviderSupplier {
    val ID = ProviderId.CALENDAR

    /** The App log's name of the calendar lines. */
    const val LOG_LABEL = "Calendar reminders"

    fun key(calendarId: String) = SourceKeys.of(ID, calendarId)

    fun spec(id: String, name: String) = SourceSpec(
        id = id, name = name.ifEmpty { id }, kind = NotificationKind.CALENDAR, defaultOn = false,
        defaultWait = SourceSetup.UNTIL_DEADLINE, whenRef = WhenRef(WhenFeature.CALENDAR_REMINDERS, id),
    )

    /** The app's texts once it runs (the provider's and the facts' names); null in pure tests: English. */
    @Volatile var res: android.content.res.Resources? = null

    fun provider(calendars: List<CalendarInfo>) = Provider(
        ID, res?.getString(io.github.excusemi.pulsesquared.R.string.src_group_calendars) ?: "Calendars", setOf(Role.SOURCE, Role.CONDITION, Role.TRIGGER),
        calendars.map { spec(it.id, it.name) }, logLabel = LOG_LABEL,
        conditions = calendars.map { c -> CalendarFacts.spec(c) { n -> res?.getString(io.github.excusemi.pulsesquared.R.string.calrem_fact_in_event, n) ?: "In an event of $n" } },
        triggers = CalendarTriggers.specs(calendars) { n, edge ->
            if (edge == CalendarTriggers.Edge.START) res?.getString(io.github.excusemi.pulsesquared.R.string.bind_t_calendar_starts, n) ?: "An event of $n starts"
            else res?.getString(io.github.excusemi.pulsesquared.R.string.bind_t_calendar_ends, n) ?: "An event of $n ends"
        },
    )

    /** The source of calendar [id] (a name from [names], else its id), known or not yet listed. */
    fun ref(id: String, names: Map<String, String>): SourceRef = SourceRef(provider(emptyList()), spec(id, names[id] ?: id))

    override fun providers(): List<Provider> = listOf(provider(runCatching { CalendarData.shared()?.calendars() }.getOrNull().orEmpty()))
}

/**
 * The calendars' data side: the phone calendars and the links shared in Manage calendars (the JS runtime's), and the
 * calendars a data provider adds ([add]: the plugins' calendars, role DATA). Every reader of the shared calendars asks
 * [shared].
 */
object CalendarData {
    private val extra = CopyOnWriteArrayList<SharedCalendars>()

    /** The phone calendars and the links (the JS runtime's); a test gives its own. */
    @Volatile internal var base: () -> SharedCalendars? = { JsRuntimePlugin.appCalendars }

    /** A data provider's calendars, next to the phone calendars and the links. */
    fun add(c: SharedCalendars) { if (c !in extra) extra += c }

    fun remove(c: SharedCalendars) { extra -= c }

    /** Every shared calendar; null while the built-in ones are not open yet. */
    fun shared(): SharedCalendars? {
        val base = base() ?: return null
        if (extra.isEmpty()) return base
        return Merged(listOf(base) + extra)
    }

    private class Merged(private val all: List<SharedCalendars>) : SharedCalendars {
        override fun calendars(): List<CalendarInfo> = all.flatMap { runCatching { it.calendars() }.getOrDefault(emptyList()) }.distinctBy { it.id }
        override fun events(from: Long, to: Long, filter: Set<String>?): List<CalEvent> =
            all.flatMap { runCatching { it.events(from, to, filter) }.getOrDefault(emptyList()) }.sortedBy { it.start }
    }
}

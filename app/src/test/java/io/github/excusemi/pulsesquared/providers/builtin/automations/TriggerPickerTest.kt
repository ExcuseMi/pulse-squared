package io.github.excusemi.pulsesquared.providers.builtin.automations

import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The trigger picker: grouped like "Add a condition", places, conditions and calendars picked after, the same triggers as before. */
class TriggerPickerTest {
    private val app = TriggerKind.PICKABLE.map { TriggerChoice(Trigger(it), it.key) }
    private val choices = app + listOf(
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "js:weather/rain_soon"), "Rain starts within 15 min", "Weather"),
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "app:calendar/starts:work"), "An event of Work starts", "Calendars", listOf("title"), "Work"),
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "app:calendar/ends:work"), "An event of Work ends", "Calendars", listOf("title"), "Work"),
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "app:calendar/starts:bins"), "An event of Bins starts", "Calendars", calendar = "Bins"),
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "plugin:home_assistant/doorbell"), "Doorbell", "Home Assistant", listOf("who")),
        TriggerChoice(Trigger(TriggerKind.PROVIDER, "plugin:tasker/washer"), "Washer done", "Tasker"),
    )
    private val facts = listOf(
        FactChoice("plugin:home_assistant/door", "Door open", "Home Assistant"),
        FactChoice("js:weather/windy", "Windy", "Weather"),
        FactChoice("app:calendar/in:work", "In an event of Work", "Calendars"),
    )

    @Test fun groupsInOrderWithOneGroupPerConnection() {
        val e = TriggerPicker.entries(choices, button = true)
        assertEquals(listOf("WATCH", "PLACES", "YOU", "WAKEUP", "CONDITIONS", "CALENDAR", "other:Weather", "other:Home Assistant", "other:Tasker"),
            e.map(TriggerPicker::groupId).distinct())
        assertEquals(listOf("watch_connected", "watch_disconnected", TriggerPicker.BUTTON), e.filter { it.group == TriggerGroup.WATCH }.map { it.id })
        // Places, conditions and calendars are two entries each, not one per place, condition or calendar.
        assertEquals(listOf(TriggerStep.ARRIVE, TriggerStep.LEAVE), e.filter { it.group == TriggerGroup.PLACES }.map { it.step })
        assertEquals(listOf(TriggerStep.TURNS_YES, TriggerStep.TURNS_NO), e.filter { it.group == TriggerGroup.CONDITIONS }.map { it.step })
        assertEquals(listOf(TriggerStep.EVENT_STARTS, TriggerStep.EVENT_ENDS), e.filter { it.group == TriggerGroup.CALENDAR }.map { it.step })
        assertEquals(listOf("WAKEUP_ALARM_STOPPED", "AWAKE_CHECK_CONFIRMED", "AWAKE_CHECK_MISSED"), e.filter { it.group == TriggerGroup.WAKEUP }.map { it.trigger!!.kind.name })
        assertEquals(listOf("fell_asleep", "woke_up", "sleep_left"), e.filter { it.group == TriggerGroup.YOU }.map { it.id })
        assertEquals(18, e.size)
    }

    @Test fun theButtonOnlyWhereOfferedAndNoCalendarGroupWithoutCalendars() {
        val e = TriggerPicker.entries(app)
        assertFalse(e.any { it.button })
        assertFalse(e.any { it.group == TriggerGroup.CALENDAR || it.group == TriggerGroup.OTHER })
    }

    @Test fun placesStoreAsBefore() {
        val arrive = TriggerPicker.options(TriggerStep.ARRIVE, "Home", listOf("Work", "Gym"), facts, choices)
        assertEquals(listOf("Home", "Work", "Gym"), arrive.map { it.name })
        assertEquals(listOf("home_entered", "area_entered:Work", "area_entered:Gym"), arrive.map { it.trigger.key })
        val leave = TriggerPicker.options(TriggerStep.LEAVE, "Home", listOf("Work"), facts, choices)
        assertEquals(listOf(Trigger(TriggerKind.HOME_LEFT), Trigger(TriggerKind.AREA_LEFT, "Work")), leave.map { it.trigger })
    }

    @Test fun conditionsStoreAsBeforeGroupedLikeAddACondition() {
        val yes = TriggerPicker.options(TriggerStep.TURNS_YES, "Home", emptyList(), facts, choices, "Calendar", "Weather")
        assertEquals(listOf("CALENDAR", "WEATHER", "other:Home Assistant"), yes.map { it.group })
        assertEquals(listOf("fact_true:app:calendar/in:work", "fact_true:js:weather/windy", "fact_true:plugin:home_assistant/door"), yes.map { it.trigger.key })
        val no = TriggerPicker.options(TriggerStep.TURNS_NO, "Home", emptyList(), facts, choices)
        assertTrue(no.all { it.trigger.kind == TriggerKind.FACT_FALSE })
    }

    @Test fun calendarsStoreAsBefore() {
        val starts = TriggerPicker.options(TriggerStep.EVENT_STARTS, "Home", emptyList(), facts, choices)
        assertEquals(listOf("Work" to "provider:app:calendar/starts:work", "Bins" to "provider:app:calendar/starts:bins"), starts.map { it.name to it.trigger.key })
        assertEquals(listOf("provider:app:calendar/ends:work"), TriggerPicker.options(TriggerStep.EVENT_ENDS, "Home", emptyList(), facts, choices).map { it.trigger.key })
    }

    /** Every trigger the old list (one row per trigger, the area or fact picked after) could store, the picker can store too. */
    @Test fun everyOldTriggerIsReachable() {
        val entries = TriggerPicker.entries(choices)
        val reachable = entries.mapNotNull { it.trigger } + entries.mapNotNull { it.step }.flatMap { s ->
            TriggerPicker.options(s, "Home", listOf("Work"), facts, choices).map { it.trigger }
        }
        val old = TriggerKind.PICKABLE.flatMap { k -> when (k) {
            TriggerKind.AREA_ENTERED, TriggerKind.AREA_LEFT -> listOf(Trigger(k, "Work"))
            TriggerKind.FACT_TRUE, TriggerKind.FACT_FALSE -> facts.map { Trigger(k, it.key) }
            TriggerKind.SLEEP_LEFT -> listOf(Trigger(k, "420"))
            else -> listOf(Trigger(k))
        } } + choices.drop(app.size).map { it.trigger }
        assertEquals(emptyList<Trigger>(), old - reachable.toSet())
    }

    @Test fun aRoutinesTriggerFindsItsEntry() {
        val e = TriggerPicker.entries(choices)
        assertEquals("arrive", TriggerPicker.entryOf(e, Trigger(TriggerKind.HOME_ENTERED))?.id)
        assertEquals("leave", TriggerPicker.entryOf(e, Trigger(TriggerKind.AREA_LEFT, "Work"))?.id)
        assertEquals("turns_yes", TriggerPicker.entryOf(e, Trigger(TriggerKind.FACT_TRUE, "js:weather/windy"))?.id)
        assertEquals("provider:js:weather/rain_soon", TriggerPicker.entryOf(e, Trigger(TriggerKind.PROVIDER, "js:weather/rain_soon"))?.id)
        assertEquals("event_ends", TriggerPicker.entryOf(e, Trigger(TriggerKind.PROVIDER, "app:calendar/ends:work"))?.id)
        assertEquals("provider:plugin:tasker/washer", TriggerPicker.entryOf(e, Trigger(TriggerKind.PROVIDER, "plugin:tasker/washer"))?.id)
        assertNull(TriggerPicker.entryOf(e, Trigger(TriggerKind.PROVIDER, "js:gone/x")))
        assertEquals("work", TriggerPicker.calendarOf("app:calendar/starts:work"))
        assertNull(TriggerPicker.calendarOf("plugin:tasker/washer"))
    }

    @Test fun sleepLeftAsksForTheHoursAndStoresMinutes() {
        val o = TriggerPicker.options(TriggerStep.SLEEP_LEFT, "Home", emptyList(), facts, choices)
        assertEquals("4 h", o.first().name)
        assertEquals("10 h", o.last().name)
        assertEquals(Trigger(TriggerKind.SLEEP_LEFT, "420"), o.first { it.name == "7 h" }.trigger)
        assertEquals("6 h 30 min", o.first { it.id == "390" }.name)
        assertEquals(TriggerStep.SLEEP_LEFT, TriggerPicker.stepOf(Trigger(TriggerKind.SLEEP_LEFT, "420")))
        assertEquals("sleep_left:420", Trigger(TriggerKind.SLEEP_LEFT, "420").key)
        assertEquals(Trigger(TriggerKind.SLEEP_LEFT, "420"), Trigger.of("sleep_left:420"))
        // No hours, or no number: not a trigger that can be kept.
        assertNull(Trigger.of("sleep_left"))
        assertNull(Trigger.of("sleep_left:seven"))
    }
}

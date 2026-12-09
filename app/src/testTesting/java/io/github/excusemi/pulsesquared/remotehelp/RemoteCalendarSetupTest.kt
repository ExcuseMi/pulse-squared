package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup
import io.github.excusemi.pulsesquared.providers.builtin.calendar.WaitUntil
import io.github.excusemi.pulsesquared.providers.core.RemindOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteCalendarSetupTest {
    private fun args(json: String) = JsonParser.parseString(json).asJsonObject

    @Test fun aPatchChangesOnlyItsKeys() {
        val before = CalendarSetup(on = true, leads = listOf(0), remindOn = RemindOn.BOTH)
        val s = RemoteEdits.calendarSetup(before, args("""{"patch":{"waitUntil":"morning","earlyHomeMinutes":120}}""")).getOrThrow()
        assertEquals(before.copy(waitUntil = WaitUntil.NEXT_MORNING, earlyHomeMinutes = 120), s)
        val t = RemoteEdits.calendarSetup(before, args("""{"patch":{"remindOn":"watch","eveningBefore":"on","eveningMinutes":"1140","allDay":false,"leadMinutes":10}}""")).getOrThrow()
        assertEquals(before.copy(remindOn = RemindOn.WATCH, eveningBefore = true, eveningMinutes = 1140, allDay = false, leads = listOf(10)), t)
    }

    @Test fun leadMinutesTakeAListAndAnyValueInRange() {
        val b = CalendarSetup(on = true)
        fun lead(v: String) = RemoteEdits.calendarSetup(b, args("""{"patch":{"leadMinutes":$v}}""")).getOrThrow()
        assertEquals(listOf(10, 0), lead("\"10,0\"").leads)
        assertEquals(listOf(10, 0), lead("\"0, 10\"").leads)
        assertEquals(listOf(45, 7), lead("[7, 45]").leads)
        assertEquals(listOf(7), lead("7").leads)
        assertEquals(listOf(10080), lead("\"10080\"").leads)
        // The key of the reminders given before stays.
        assertEquals(b.keyLead, lead("\"10,0\"").keyLead)
    }

    @Test fun unknownKeysAndValuesOutOfRangeAreRefused() {
        val b = CalendarSetup(on = true)
        listOf("""{"patch":{"earlyHomeMinutes":90}}""", """{"patch":{"waitUntil":"noon"}}""", """{"patch":{"color":"red"}}""",
            """{"patch":{}}""", """{}""", """{"patch":{"leadMinutes":10081}}""", """{"patch":{"eveningMinutes":1440}}""",
            """{"patch":{"leadMinutes":-5}}""", """{"patch":{"leadMinutes":"10,x"}}""", """{"patch":{"leadMinutes":""}}""",
            """{"patch":{"leadMinutes":"1,2,3,4,5,6"}}""").forEach {
            assertTrue(it, RemoteEdits.calendarSetup(b, args(it)).isFailure)
        }
    }

    @Test fun theKindIsKnown() = assertTrue("calendar_setup" in RemoteGate.KINDS)
}

package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.api.ContextEntry
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** context().phone: the holiday as before, and the app's "When" facts beside it. */
class JsStateConditionsTest {
    private val holiday = EventContext(1, listOf(ContextEntry(ContextScope.PHONE, null, "holiday", EventValue(true), EventKind.HOLIDAY_STARTED, "e", 1, 0)))
    private var asked: Boolean? = null
    private val facts: (Boolean) -> Map<String, Any?> = { location ->
        asked = location
        linkedMapOf("time" to "10:00", "asleep" to false, "driving" to null, "holiday" to false, "worn" to true) +
            (if (location) mapOf("areas" to listOf("Home"), "away" to false) else emptyMap())
    }

    private fun phone(uses: Set<DataUse>) = JsonParser.parseString(JsState.json(holiday, emptyList(), uses, facts)).asJsonObject["phone"]?.asJsonObject

    @Test fun theFactsComeBesideTheHoliday() {
        val p = phone(setOf(DataUse.PHONE_STATE))!!
        assertEquals(false, asked)
        // The old field keeps its meaning: a fact of the same name does not replace it.
        assertTrue(p["holiday"].asBoolean)
        assertEquals("10:00", p["time"].asString)
        assertFalse(p["asleep"].asBoolean)
        assertTrue(p["worn"].asBoolean)
        // Unknown: absent, never false.
        assertFalse(p.has("driving"))
        assertFalse(p.has("areas"))
    }

    @Test fun theAreasOnlyWithTheLocation() {
        val p = phone(setOf(DataUse.PHONE_STATE, DataUse.PHONE_LOCATION))!!
        assertEquals(true, asked)
        assertEquals("Home", p["areas"].asJsonArray[0].asString)
        assertFalse(p["away"].asBoolean)
    }

    @Test fun nothingWithoutThePhoneState() {
        assertEquals(null, phone(setOf(DataUse.PHONE_LOCATION)))
        // Without the app's facts (a test, the runtime alone): only the holiday.
        val alone = JsonParser.parseString(JsState.json(holiday, emptyList(), setOf(DataUse.PHONE_STATE))).asJsonObject["phone"].asJsonObject
        assertEquals(setOf("holiday"), alone.keySet())
    }
}

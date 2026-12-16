package io.github.excusemi.pulsesquared.routine.engine

import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import io.github.excusemi.pulsesquared.routine.model.ValueType
import org.junit.Assert.assertEquals
import org.junit.Test

/** A step's texts with the trigger's values: typed formatting, and a missing value left out with its separator. */
class RoutineTextTest {
    private val f = object : RoutineText.Format {
        override fun time(ms: Long) = "14:50"
        override fun distance(metres: Double) = "%.1f km".format(metres / 1000)
    }
    private val specs = listOf(ValueSpec("start", "Start", ValueType.TIME), ValueSpec("title", "Title"), ValueSpec("mm", "mm", ValueType.NUMBER))

    @Test fun typed() {
        assertEquals("Regen om 14:50", RoutineText.fill("Regen om {start}", mapOf("start" to "1800000000000"), specs, f))
        assertEquals("2.5 mm", RoutineText.fill("{mm} mm", mapOf("mm" to "2.5"), specs, f))
        assertEquals("3 mm", RoutineText.fill("{mm} mm", mapOf("mm" to "3.0"), specs, f))
    }

    @Test fun missingGoesWithItsSeparator() {
        assertEquals("Regen om", RoutineText.fill("Regen om {start}", emptyMap(), specs, f))
        assertEquals("Stand-up", RoutineText.fill("{title} - {start}", mapOf("title" to "Stand-up"), specs, f))
        assertEquals("14:50", RoutineText.fill("{title}, {start}", mapOf("start" to "1"), specs, f))
        assertEquals("at 14:50", RoutineText.fill("{title} at {start}", mapOf("start" to "1"), specs, f))
    }

    @Test fun anUndeclaredNameStays() {
        assertEquals("{nope} 14:50", RoutineText.fill("{nope} {start}", mapOf("start" to "1"), specs, f))
        assertEquals(listOf("nope"), RoutineText.unknown("{nope} {start} {near}", specs))
    }
}

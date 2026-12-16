package io.github.excusemi.pulsesquared.providers.builtin.health

import io.github.excusemi.pulsesquared.routine.engine.RoutineText
import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import io.github.excusemi.pulsesquared.routine.model.ValueType
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** The health signals' values are raw, so a routine formats them by type: 9000 steps never become "9". */
class HealthWordsTest {
    private val day = LocalDate.of(2026, 12, 2)
    private val w = RawHealthWords

    @Test fun raw() {
        assertEquals(mapOf("bpm" to "74", "usual" to "61"), w.fields(HealthSignal.RhrHigh(day, 74, 61)))
        assertEquals(mapOf("steps" to "10250", "goal" to "10000"), w.fields(HealthSignal.StepGoal(day, 10_250, 10_000)))
        assertEquals(mapOf("from" to "0", "to" to "1", "steps" to "0"), w.fields(HealthSignal.Still(0, 1, 0, "x")))
    }

    @Test fun formattedByTheRoutine() {
        val specs = listOf(ValueSpec("steps", "Steps", ValueType.NUMBER), ValueSpec("from", "From", ValueType.TIME))
        fun f(locale: Locale) = object : RoutineText.Format {
            override fun time(ms: Long) = "t$ms"
            override fun distance(metres: Double) = "$metres"
            override fun number(v: Double) = RoutineText.number(v, locale)
        }
        val values = w.fields(HealthSignal.StepGoal(day, 9_000, 8_000)) + mapOf("from" to "5")
        assertEquals("9.000 t5", RoutineText.fill("{steps} {from}", values, specs, f(Locale.forLanguageTag("nl"))))
        assertEquals("9,000", RoutineText.fill("{steps}", values, specs, f(Locale.ENGLISH)))
    }
}

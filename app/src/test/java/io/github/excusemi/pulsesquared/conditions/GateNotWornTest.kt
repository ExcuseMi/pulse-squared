package io.github.excusemi.pulsesquared.conditions

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RT1: an "Only when" gate reads its conditions whether the
 * watch is worn or not. Asleep with the sensor on "workouts only" counts as not worn: "not when asleep" must still close.
 */
class GateNotWornTest {
    private val notAsleep = Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))
    private val asleepUnworn = ConditionsSnapshot(LocalDateTime.of(2026, 12, 9, 23, 30), asleep = true, worn = false)

    @Test fun theGateClosesOnAFailingConditionWhileNotWorn() {
        val e = When.gate(notAsleep, asleepUnworn)
        assertFalse(e.value)
        assertEquals(ReasonKind.NOT_MET, e.reason.kind)
        // A rule that switches a watch setting still keeps its base while the watch is not worn.
        assertEquals(ReasonKind.NOT_WORN, When.evaluate(notAsleep, asleepUnworn).reason.kind)
        // Awake and not worn: open.
        assertTrue(When.gate(notAsleep, asleepUnworn.copy(asleep = false)).value)
    }
}

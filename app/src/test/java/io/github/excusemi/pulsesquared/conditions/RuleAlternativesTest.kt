package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Or when": a rule of several groups (AND inside, OR between), kept and edited; old rules unchanged. */
class RuleAlternativesTest {
    private val t = LocalDateTime.of(2026, 11, 30, 12, 0)
    private val home = Condition.InArea(PhonePlaces.HOME_ID)
    private val cottage = Condition.InArea("area:c")
    private val awake = Condition.Asleep(Mode.NOT_WHEN)
    private val rule = Rule(listOf(home, awake), or = listOf(listOf(cottage)))

    private fun snap(areas: Set<String>?, asleep: Boolean? = false) = ConditionsSnapshot(t, asleep = asleep, areas = areas, worn = true)

    @Test fun anyGroupHolds() {
        assertTrue(When.evaluate(rule, snap(setOf(PhonePlaces.HOME_ID))).value)
        assertTrue(When.evaluate(rule, snap(setOf("area:c"), asleep = true)).value)
        val e = When.evaluate(rule, snap(setOf("area:c"), asleep = true))
        assertEquals(listOf(cottage), e.reason.parts)
        val off = When.evaluate(rule, snap(emptySet()))
        assertFalse(off.value)
        assertEquals(ReasonKind.NOT_MET, off.reason.kind)
        // The first group's failing conditions are the reason.
        assertEquals(listOf(home), off.reason.parts)
    }

    @Test fun unknownGroupGivesTheBaseWhenNoneHolds() {
        val e = When.evaluate(rule.copy(base = true), snap(null))
        assertEquals(ReasonKind.UNKNOWN, e.reason.kind)
        assertTrue(e.value)
    }

    @Test fun oldRulesDecodeAndEncodeUnchanged() {
        val old = """{"base":true,"conditions":[{"kind":"IN_AREA","mode":"ONLY_WHEN","id":"home"},{"kind":"ASLEEP","mode":"NOT_WHEN"}]}"""
        val r = RuleCodec.decode(old)!!
        assertEquals(emptyList<List<Condition>>(), r.or)
        assertEquals(old, RuleCodec.encode(r))
        // An old rule evaluates as before.
        assertEquals(When.evaluate(Rule(listOf(home, awake)), snap(setOf(PhonePlaces.HOME_ID))), When.evaluate(r, snap(setOf(PhonePlaces.HOME_ID))))
    }

    @Test fun alternativesRoundTrip() {
        val text = RuleCodec.encode(rule)
        assertTrue(text.contains("\"or\""))
        assertEquals(rule, RuleCodec.decode(text))
    }

    @Test fun groupEdits() {
        val one = Rule(listOf(home, awake))
        val two = RuleGroups.alternative(one, cottage)
        assertEquals(rule, two)
        // Removing the only condition of an alternative drops the group.
        assertEquals(one, RuleGroups.remove(two, 1, 0))
        // Emptying the first group lets the alternative take its place.
        val first = RuleGroups.remove(RuleGroups.remove(two, 0, 0), 0, 0)
        assertEquals(Rule(listOf(cottage)), first)
        assertEquals(Rule(listOf(home, awake), or = listOf(listOf(cottage, awake))), RuleGroups.add(two, 1, awake))
        // A first "Or when" on an empty rule is just its first condition.
        assertEquals(Rule(listOf(cottage)), RuleGroups.alternative(Rule(emptyList()), cottage))
    }

    @Test fun choiceEditsKeepPresetsApart() {
        val f = WhenFeature.HOURLY_SIGNAL
        val c = WhenChoice(on = true, preset = "not_asleep")
        val or = WhenEdit.or(f, c, cottage)
        assertEquals(null, or.preset)
        assertEquals(Rule(listOf(awake), or = listOf(listOf(cottage))), or.custom)
        // Back to one group: the preset it equals again.
        assertEquals("not_asleep", WhenEdit.remove(f, or, 0, 1).preset)
    }

    @Test fun logLineNamesTheAlternatives() {
        assertEquals("in home, not asleep; or in area:c", WhenRunner.describe(rule))
    }

    @Test fun usedFactsSeeEveryGroup() {
        val rain = Condition.Fact("js:weather/rain_within_30")
        assertEquals(listOf(home, awake, rain), Rule(listOf(home, awake), or = listOf(listOf(rain))).all)
    }
}

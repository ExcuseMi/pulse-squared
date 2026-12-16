package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.providers.core.ConditionRef
import io.github.excusemi.pulsesquared.providers.core.ConditionSpec
import io.github.excusemi.pulsesquared.providers.core.Fact
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.FactUse
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.Role
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A provider fact in a rule: known, unknown (never said) and stale (base value, never false); the codec; the matrix. */
class FactConditionTest {
    private val time = LocalDateTime.of(2026, 4, 14, 12, 0)
    private val rain = "js:weather/rain_within_30"
    private fun snap(facts: Map<String, Boolean?>) = ConditionsSnapshot(time, facts = facts)

    @Test fun aKnownFactDecides() {
        val r = Rule(listOf(Condition.Fact(rain, Mode.NOT_WHEN)), base = true)
        assertEquals(Evaluation(false, Reason(ReasonKind.NOT_MET, r.conditions)), When.evaluate(r, snap(mapOf(rain to true))))
        assertTrue(When.evaluate(r, snap(mapOf(rain to false))).value)
        assertTrue(When.evaluate(Rule(listOf(Condition.Fact(rain))), snap(mapOf(rain to true))).value)
    }

    @Test fun anUnknownFactGivesTheBaseNeverFalse() {
        val r = Rule(listOf(Condition.Fact(rain)), base = true)
        val never = When.evaluate(r, snap(emptyMap()))
        assertEquals(ReasonKind.UNKNOWN, never.reason.kind)
        assertTrue(never.value)
        assertTrue(When.evaluate(r, snap(mapOf(rain to null))).value)
        assertFalse(When.evaluate(r.copy(base = false), snap(emptyMap())).value)
        assertEquals("on: unknown $rain", never.reason.logText(true))
    }

    @Test fun aStaleFactInTheStoreIsUnknown() {
        var now = 1_000L
        val store = FactStore { now }
        store.put(rain, true, validUntil = 2_000L)
        val r = Rule(listOf(Condition.Fact(rain, Mode.NOT_WHEN)), base = true)
        assertFalse(When.evaluate(r, snap(store.values())).value)
        now = 2_000L
        assertNull(store.values()[rain])
        // Stale: the base (on), not "not when rain" read as false.
        val e = When.evaluate(r, snap(store.values()))
        assertTrue(e.value)
        assertEquals(ReasonKind.UNKNOWN, e.reason.kind)
    }

    @Test fun aKnownFailingConditionStillWinsOverAnUnknownFact() {
        val r = Rule(listOf(Condition.Fact(rain), Condition.Asleep(Mode.NOT_WHEN)))
        assertFalse(When.evaluate(r, ConditionsSnapshot(time, asleep = true)).value)
    }

    @Test fun codecRoundTrip() {
        val r = Rule(listOf(Condition.Fact(rain, Mode.NOT_WHEN), Condition.Fact("app:calendar/in_event:fam"), Condition.Asleep(Mode.NOT_WHEN)), base = false)
        assertEquals(r, RuleCodec.decode(RuleCodec.encode(r)))
        assertTrue(RuleCodec.encode(r).contains("\"kind\":\"PROVIDER_FACT\""))
    }

    @Test fun aFactWithoutAKeyIsDroppedNotGuessed() {
        val text = """{"base":true,"conditions":[{"kind":"PROVIDER_FACT","mode":"ONLY_WHEN"},{"kind":"ASLEEP","mode":"NOT_WHEN"}]}"""
        assertEquals(Rule(listOf(Condition.Asleep(Mode.NOT_WHEN))), RuleCodec.decode(text))
    }

    @Test fun allowedInTheRoutinesAndTheFaceNotAutoLight() {
        for (f in listOf(WhenFeature.ROUTINE, WhenFeature.AUTO_FACE, WhenFeature.WATCH_SOUND)) {
            assertTrue(f.name, ConditionKind.PROVIDER_FACT in f.allowed)
        }
        assertFalse(ConditionKind.PROVIDER_FACT in WhenFeature.AUTO_LIGHT.allowed)
        val bad = Rule(listOf(Condition.Fact(rain)))
        assertEquals(listOf(RuleProblem.NotAllowed(bad.conditions[0])), WhenPresets.validate(WhenFeature.AUTO_LIGHT, bad))
        assertEquals(emptyList<RuleProblem>(), WhenPresets.validate(WhenFeature.ROUTINE, bad))
        assertEquals(listOf(RuleProblem.NoFactKey(Condition.Fact(" "))), WhenPresets.validate(WhenFeature.ROUTINE, Rule(listOf(Condition.Fact(" ")))))
    }

    /** The routines' own conditions are in the app without a provider: never logged as gone; an unknown app: key is. */
    @Test fun aRoutinesOwnConditionIsNotGone() {
        val empty = io.github.excusemi.pulsesquared.providers.core.ProviderRegistry()
        assertFalse(FactUse.gone("app:places/at", empty))
        assertFalse(FactUse.gone("app:time/window", empty))
        assertTrue(FactUse.gone("app:tides/high_water", empty))
        assertFalse(FactUse.missing("app:sleep/asleep", empty))
    }

    @Test fun theRulesFactKeysAreFoundInTheStore() {
        fun stored(preset: String?, rule: Rule) = com.google.gson.JsonObject().apply {
            addProperty("v", com.google.gson.JsonObject().apply {
                addProperty("on", true); addProperty("preset", preset); addProperty("custom", RuleCodec.encode(rule))
            }.toString())
            addProperty("at", 1L)
        }.toString()
        val custom = stored(null, Rule(listOf(Condition.Fact(rain), Condition.Asleep())))
        // A preset in force: its custom rule is not what runs.
        val preset = stored("awake", Rule(listOf(Condition.Fact("js:weather/windy"))))
        assertEquals(setOf(rain), FactUse.keys(listOf(custom, preset, "not json")))
    }

    @Test fun thePickerRowsShowValueAgeAndStale() {
        val p = Provider(ProviderId("js:weather"), "Weather", setOf(Role.CONDITION), conditions = listOf(ConditionSpec("rain_within_30", "Rain within 30 min"), ConditionSpec("windy", "Windy")))
        val refs = p.conditions.map { ConditionRef(p, it) }
        val facts = mapOf(
            rain to Fact(rain, true, 1_000L, 5_000L),
            "js:weather/windy" to Fact("js:weather/windy", false, 1_000L, 2_000L),
        )
        val rows = FactRows.of(refs, facts, Rule(listOf(Condition.Fact("js:x/gone"))), now = 3_000L)
        assertEquals(listOf(rain, "js:weather/windy", "js:x/gone"), rows.map { it.key })
        assertEquals(FactRow(rain, "Rain within 30 min", "Weather", true, 1_000L, null), rows[0])
        // Stale since its validity ended.
        assertEquals(FactRow("js:weather/windy", "Windy", "Weather", null, 1_000L, 2_000L), rows[1])
        assertEquals(FactRow("js:x/gone", "js:x/gone", "js:x"), rows[2])
    }
}

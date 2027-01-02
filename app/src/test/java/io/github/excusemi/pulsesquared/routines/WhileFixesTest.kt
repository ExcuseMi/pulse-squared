package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.autoface.AutoFaceSettings
import io.github.excusemi.pulsesquared.autoface.AutoFaceStore
import io.github.excusemi.pulsesquared.autoface.Face
import io.github.excusemi.pulsesquared.autolight.AutoLightSettings
import io.github.excusemi.pulsesquared.autolight.AutoLightStore
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionKind
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Routines: the moves, cases without a condition, the face routine's other settings and the rules' settings, conditions, failed writes, moved cases. */
class WhileFixesTest {
    private val asleep = Rule(listOf(Condition.Asleep()))
    private val dark = Rule(listOf(Condition.Dark()))
    private val light = WhileRoutine("light", "Watch light", listOf("auto_light", "light_duration"), ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "off", "light_duration" to "short"), asleep),
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), dark),
    ), mapOf("auto_light" to "off", "light_duration" to SettingValue.LEAVE)), on = true)
    private fun snap(asleep: Boolean, dark: Boolean) = ConditionsSnapshot(LocalDateTime.of(2026, 12, 1, 22, 0), asleep = asleep, dark = dark)

    private val caps = TestCaps.GBX_H5600
    private val log = ArrayList<String>()

    // A case without a condition waits for one: passed over, never named.
    @Test fun aCaseWithoutAConditionIsPassedOver() {
        val r = light.copy(cases = light.cases.copy(rules = listOf(ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), Rule(emptyList()))) + light.cases.rules))
        assertEquals(setOf(0), r.waiting)
        val p = WhileResolver.pick(r, snap(asleep = false, dark = false))
        assertTrue(p.otherwise)
        assertTrue(p.passed.none { it.index == 0 })
        assertEquals(2, WhileResolver.pick(r, snap(asleep = false, dark = true)).index)
        assertTrue(WhileRules.neverWins(r).isEmpty())
    }

    // Just made, no condition picked yet: its Otherwise alone must not undo what the person sets by hand.
    @Test fun aRoutineWithoutAnyConditionYetDoesNothing() {
        fun step(vararg rules: Rule) = WhileRoutine("w4", "Step reminder", listOf("step_reminder"),
            ValueRules(rules.map { ValueRule(mapOf("step_reminder" to "on"), it) }, mapOf("step_reminder" to "off")), on = true)
        assertEquals(WhileGuard.NO_CONDITION, WhileResolver.unfinished(step(Rule(emptyList()))))
        assertEquals(WhileGuard.NO_CONDITION, WhileResolver.unfinished(step(Rule(emptyList()), Rule(emptyList()))))
        // One case with a condition is enough; without any case Otherwise is what was chosen: always.
        assertNull(WhileResolver.unfinished(step(Rule(emptyList()), asleep)))
        assertNull(WhileResolver.unfinished(step()))
    }

    // A face routine's other settings are the While runner's; a setting a When rule switches is left out.
    @Test fun theRunnerWritesWhatIsItsOwn() {
        val face = WhileRoutine(WhileRoutine.FACE, "Watch face", FaceRoutine.SETS + "auto_light", ValueRules(emptyList(), emptyMap()), on = true)
        assertEquals(listOf("auto_light") to emptyList<String>(), WhileRules.runnerSets(face, emptySet()))
        val mine = WhileRoutine("w1", "Mine", listOf("hourly_signal", "button_tone"), ValueRules(emptyList(), emptyMap()), on = true)
        assertEquals(listOf("button_tone") to listOf("hourly_signal"), WhileRules.runnerSets(mine, setOf("hourly_signal", "step_reminder")))
        assertEquals(mine.sets to emptyList<String>(), WhileRules.runnerSets(mine, emptySet()))
    }

    // Heart rate high and near a tide port only where the face's own facts read them.
    @Test fun faceConditionsOnlyForTheFaceRoutine() {
        assertFalse(ConditionKind.HEART_RATE_HIGH in WhenFeature.ROUTINE.allowed)
        assertFalse(ConditionKind.TIDE_PORT in WhenFeature.ROUTINE.allowed)
        assertTrue(ConditionKind.HEART_RATE_HIGH in WhenFeature.ROUTINE_FACE.allowed)
        assertTrue(ConditionKind.TIDE_PORT in WhenFeature.ROUTINE_FACE.allowed)
        assertTrue(WhenFeature.ROUTINE.allowed.all { it in WhenFeature.ROUTINE_FACE.allowed })
    }

    // A write that failed in a new case is not taken for a change by hand: it is written again.
    @Test fun aFailedWriteOfANewCaseIsNoChangeByHand() {
        val inDark = WhileState(case = 1, written = mapOf("auto_light" to "on", "light_duration" to "long"), rule = WhileResolver.caseKey(light, WhileResolver.pick(light, snap(false, true))))
        val p = WhileResolver.pick(light, snap(asleep = true, dark = true))
        val d = WhileResolver.decide(light, p, mapOf("auto_light" to "on", "light_duration" to "long"), inDark)
        assertTrue(d.caseChanged)
        val after = WhileResolver.after(d, inDark, setOf("auto_light"), 5)
        assertFalse("auto_light" in after.written)
        assertEquals(WhileResolver.caseKey(light, p), after.rule)
        val again = WhileResolver.decide(light, p, mapOf("auto_light" to "on", "light_duration" to "short"), after)
        assertFalse(again.caseChanged)
        assertEquals(mapOf("auto_light" to "off"), again.writes)
        assertTrue(again.held.isEmpty())
    }

    // A case moved up or down is the same case: a change by hand still holds.
    @Test fun aMovedCaseIsTheSameCase() {
        val p = WhileResolver.pick(light, snap(false, true))
        val last = WhileState(case = 1, written = mapOf("auto_light" to "on", "light_duration" to "long"), rule = WhileResolver.caseKey(light, p))
        val swapped = light.copy(cases = light.cases.copy(rules = light.cases.rules.reversed()))
        val p2 = WhileResolver.pick(swapped, snap(false, true))
        assertEquals(0, p2.index)
        val d = WhileResolver.decide(swapped, p2, mapOf("auto_light" to "off", "light_duration" to "long"), last)
        assertFalse(d.caseChanged)
        assertTrue(d.writes.isEmpty())
        assertEquals(listOf("auto_light"), d.held)
        // A state of before (no key) still goes by place.
        assertFalse(WhileResolver.decide(light, p, mapOf("auto_light" to "on", "light_duration" to "long"), WhileState(case = 1)).caseChanged)
        // Kept and read back with its key.
        val st = WhileStore(WatchStore(Mem()))
        st.saveState("w1", "light", last)
        assertEquals(last, st.state("w1", "light"))
    }

    // "Day face otherwise" sets the face picked.
    @Test fun theDayFaceIsThePickedOne() {
        val day = FaceRoutine.apply(FaceRoutine.Template.DAY, emptyList(), emptyMap(), "Watch face", Face("time_only"))
        assertEquals("time_only", day.routine.cases.otherwise[FaceRoutine.FACE])
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys
    }

    /** The asleep case's values held for the quiet night must not go out once the dark case holds and the watch has its values. */
    @Test fun aCaseTheWatchHoldsAlreadyDropsAnOlderWaitingChange() {
        val pick = WhileResolver.pick(light, snap(asleep = false, dark = true))
        val held = mapOf("auto_light" to "on", "light_duration" to "long")
        val d = WhileResolver.decide(light, pick, held, WhileState())
        assertTrue("nothing to write", d.writes.isEmpty())
        assertEquals(setOf("auto_light", "light_duration"),
            WhileResolver.staleWaiting(d, held, mapOf("auto_light" to "off", "light_duration" to "short", "custom_slot" to "steps")))
        assertEquals("a waiting change of the same value stays", emptySet<String>(),
            WhileResolver.staleWaiting(d, held, mapOf("auto_light" to "on")))
        assertEquals("not read: nothing is known, it stays", emptySet<String>(),
            WhileResolver.staleWaiting(d, mapOf("auto_light" to null), mapOf("auto_light" to "off")))
    }

    // The check at every fact and quarter of an hour finds nothing new most times: the settings file is then left alone.
    @Test fun aCheckThatChangedNothingIsNotWritten() {
        var writes = 0
        val kv = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value; writes++ }
            override fun delete(key: String) { m.remove(key) }
        }
        val st = WhileStore(io.github.excusemi.pulsesquared.watch.WatchStore(kv))
        val p = WhileResolver.pick(light, snap(asleep = true, dark = true))
        val s = WhileState(case = 0, written = mapOf("auto_light" to "off"), at = 5, line = "Light off (asleep)", rule = WhileResolver.caseKey(light, p), said = WhileSaid.of(light, p))
        st.saveState("w", "light", s)
        st.saveState("w", "light", s.copy(written = HashMap(s.written)))
        assertEquals(1, writes)
        st.saveState("w", "light", s.copy(at = 6))
        st.saveState("w", "other", WhileState())
        assertEquals(3, writes)
        assertEquals(s.copy(at = 6), st.state("w", "light"))
        assertEquals(setOf("light", "other"), st.states("w").keys)
    }
}

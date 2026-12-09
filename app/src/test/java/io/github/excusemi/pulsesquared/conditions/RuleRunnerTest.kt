package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.DayOfWeek
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rule runner: switch, minimum dwell, the person's change that holds, ownership; and how rules are kept. */
class RuleRunnerTest {
    private val min = 60_000L
    /** 2026-11-30 is a Monday. */
    private fun at(h: Int, m: Int = 0, day: Int = 30) = ConditionsSnapshot(LocalDateTime.of(2026, 11, day, h, m), freeDay = FreeKind.WORK, worn = true)
    private val daytime = Rule(listOf(Condition.TimeWindow(8 * 60, 21 * 60)))
    private val notFree = Rule(listOf(Condition.FreeDay(Mode.NOT_WHEN)))

    @Test fun firstCheckSwitchesAndSaysWhy() {
        val s = RuleRunner.step(daytime, at(10), RuleState(), 0)
        assertEquals(true, s.write)
        assertEquals(true, s.state.value)
        assertEquals(0L, s.state.switchedAt)
        assertEquals("on: 08:00 to 21:00", s.log)
        assertEquals("on: 08:00 to 21:00", s.state.reason)
        // The same again: nothing written, nothing said.
        val again = RuleRunner.step(daytime, at(11), s.state, 60 * min)
        assertNull(again.write)
        assertNull(again.log)
    }

    @Test fun aFlipSwitchesOffWithTheReason() {
        val on = RuleRunner.step(daytime, at(20), RuleState(), 0).state
        val off = RuleRunner.step(daytime, at(21), on, 60 * min)
        assertEquals(false, off.write)
        assertEquals("off: not 08:00 to 21:00", off.log)
    }

    @Test fun aSwitchWaitsForTheMinimumDwell() {
        val on = RuleRunner.step(notFree, at(10), RuleState(), 0).state
        val free = at(10, 2).copy(freeDay = FreeKind.HOLIDAY)
        val held = RuleRunner.step(notFree, free, on, 2 * min)
        assertNull(held.write)
        assertEquals(5 * min, held.state.waitUntil)
        assertTrue(held.log!!.contains("waits 3 min"))
        // Said once while it waits.
        assertNull(RuleRunner.step(notFree, free, held.state, 3 * min).log)
        val now = RuleRunner.step(notFree, free, held.state, 5 * min)
        assertEquals(false, now.write)
        assertNull(now.state.waitUntil)
        // Back before the dwell ended: nothing to do.
        val back = RuleRunner.step(notFree, at(10, 3), held.state, 3 * min)
        assertNull(back.write)
        assertNull(back.state.waitUntil)
    }

    @Test fun theBaseWhenAFactIsUnknownOrTheWatchIsNotWorn() {
        val sleep = Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))
        val s = RuleRunner.step(sleep, at(23), RuleState(), 0)
        assertEquals(true, s.write)
        assertEquals("on: unknown asleep", s.log)
        assertEquals("on: not worn", RuleRunner.step(daytime, at(23).copy(worn = false), RuleState(), 0).log)
    }

    @Test fun aManualChangeHoldsUntilTheRuleFlips() {
        val on = RuleRunner.step(daytime, at(10), RuleState(), 0).state
        // The person turns it off at 10:30.
        val held = RuleRunner.manual(on, false, waiting = null, now = 30 * min)!!
        assertEquals(false, held.value)
        assertEquals(ManualHold(false, true, 30 * min), held.hold)
        // The rule still says on: the person's off stays.
        val still = RuleRunner.step(daytime, at(15), held, 5 * 60 * min)
        assertNull(still.write)
        assertNotNull(still.state.hold)
        // 21:00 the rule turns off: the hold ends, the watch already has off.
        val flip = RuleRunner.step(daytime, at(21), still.state, 11 * 60 * min)
        assertNull(flip.write)
        assertNull(flip.state.hold)
        assertTrue(flip.log!!.startsWith("your change (off) held until the rule changed"))
        // The next morning the rule turns it on again.
        assertEquals(true, RuleRunner.step(daytime, at(8, day = 1).copy(time = LocalDateTime.of(2026, 12, 1, 8, 0)), flip.state, 22 * 60 * min).write)
    }

    @Test fun aHoldEndsWithASwitchWhenTheFlipDiffers() {
        val off = RuleRunner.step(daytime, at(22), RuleState(), 0).state
        // Turned on by the person at night, the rule says off; at 08:00 the rule says on: the hold ends, the watch keeps on.
        val held = RuleRunner.manual(off, true, null, min)!!
        val morning = RuleRunner.step(daytime, at(8, day = 1).copy(time = LocalDateTime.of(2026, 12, 1, 8, 0)), held, 10 * 60 * min)
        assertNull(morning.write)
        assertNull(morning.state.hold)
        // A hold the other way round: on by the rule, off by the person, flip to off and back on next day writes on.
        val on = RuleRunner.step(daytime, at(10), RuleState(), 0).state
        val h2 = RuleRunner.manual(on, false, null, min)!!
        val evening = RuleRunner.step(daytime, at(21), h2, 11 * 60 * min)
        assertNull(evening.write)
        val next = RuleRunner.step(daytime, at(9, day = 1).copy(time = LocalDateTime.of(2026, 12, 1, 9, 0)), evening.state, 23 * 60 * min)
        assertEquals(true, next.write)
    }

    @Test fun whatIsNoManualChange() {
        // The rule never set anything.
        assertNull(RuleRunner.manual(RuleState(), false, null, 0))
        val on = RuleRunner.step(daytime, at(10), RuleState(), 0).state
        // The value the rule wants (its own write coming back, a queued write delivered).
        assertNull(RuleRunner.manual(on, true, null, min))
        // The watch's old value seen at a connection while the rule's value still waits for it.
        assertNull(RuleRunner.manual(on, false, waiting = true, now = min))
        // The person's own waiting change is theirs.
        assertNotNull(RuleRunner.manual(on, false, waiting = false, now = min))
    }

    @Test fun ownershipRefusesPluginsOnlyForTheRule() {
        assertEquals(Owner.RULE, RuleRunner.owner(true, listOf("Steps")))
        assertEquals(Owner.PLUGIN, RuleRunner.owner(false, listOf("Steps")))
        assertEquals(Owner.MANUAL, RuleRunner.owner(false, emptyList()))
        assertTrue(RuleRunner.refusesPlugin(Owner.RULE))
        assertFalse(RuleRunner.refusesPlugin(Owner.PLUGIN))
        assertFalse(RuleRunner.refusesPlugin(Owner.MANUAL))
    }

    @Test fun nextEdgeIsTheNextWindowEdgeOrMidnight() {
        val now = LocalDateTime.of(2026, 11, 30, 10, 0)
        assertEquals(LocalDateTime.of(2026, 11, 30, 21, 0), RuleRunner.nextEdge(daytime, now))
        assertEquals(LocalDateTime.of(2026, 12, 1, 8, 0), RuleRunner.nextEdge(daytime, LocalDateTime.of(2026, 11, 30, 21, 0)))
        assertEquals(LocalDateTime.of(2026, 12, 1, 0, 0), RuleRunner.nextEdge(Rule(listOf(Condition.Days(setOf(DayOfWeek.MONDAY)))), now))
        assertNull(RuleRunner.nextEdge(notFree, now))
    }

    @Test fun rulesRoundTrip() {
        val r = Rule(listOf(
            Condition.TimeWindow(22 * 60, 7 * 60, Mode.NOT_WHEN), Condition.Days(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)), Condition.FreeDay(Mode.NOT_WHEN),
            Condition.Asleep(), Condition.Driving(Mode.NOT_WHEN), Condition.InArea("home"), Condition.Away(Mode.NOT_WHEN), Condition.Dark(), Condition.Dnd(),
        ), base = false)
        assertEquals(r, RuleCodec.decode(RuleCodec.encode(r)))
        assertNull(RuleCodec.decode("not json"))
        // An unknown condition is dropped, the rest kept.
        assertEquals(Rule(listOf(Condition.Asleep())), RuleCodec.decode("""{"base":true,"conditions":[{"kind":"MOON","mode":"ONLY_WHEN"},{"kind":"ASLEEP","mode":"ONLY_WHEN"}]}"""))
    }

    private class MapStore : KeyValueStore {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys() = map.keys.toSet()
    }

    @Test fun choicesAndStatesArePerWatch() {
        val st = WhenStore(WatchStore(MapStore()))
        assertEquals(WhenChoice(), st.choice("a", WhenFeature.STEP_REMINDER))
        val c = WhenChoice(on = true, preset = null, custom = daytime)
        st.saveChoice("a", WhenFeature.STEP_REMINDER, c)
        assertEquals(c, st.choice("a", WhenFeature.STEP_REMINDER))
        assertFalse(st.choice("b", WhenFeature.STEP_REMINDER).on)
        assertFalse(st.choice("a", WhenFeature.HOURLY_SIGNAL).on)
        val s = RuleState(true, 5, ManualHold(false, true, 6), true, "on: x", 9)
        st.saveState("a", WhenFeature.STEP_REMINDER, s)
        assertEquals(s, st.state("a", WhenFeature.STEP_REMINDER))
        assertEquals(RuleState(), st.state("b", WhenFeature.STEP_REMINDER))
        st.clearState("a", WhenFeature.STEP_REMINDER)
        assertEquals(RuleState(), st.state("a", WhenFeature.STEP_REMINDER))
    }

    @Test fun bothFeaturesHaveTheirSettingAndPresets() {
        assertEquals(WhenFeature.STEP_REMINDER, WhenRunner.featureOf("step_reminder"))
        assertEquals(WhenFeature.HOURLY_SIGNAL, WhenRunner.featureOf("hourly_signal"))
        assertNull(WhenRunner.featureOf("auto_light"))
        assertEquals(listOf("daytime", "not_asleep", "not_free_days", "always"), WhenPresets.of(WhenFeature.HOURLY_SIGNAL).map { it.id })
        WhenRunner.TARGETS.forEach { (f, id) ->
            assertNotNull(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(id))
            WhenPresets.of(f).forEach { p -> assertEquals(emptyList<RuleProblem>(), WhenPresets.validate(f, p.rule)) }
        }
        // Not while asleep: the base (on) while sleep is not known, off once the phone says asleep.
        val notAsleep = WhenChoice.first(WhenFeature.HOURLY_SIGNAL).copy(preset = "not_asleep").rule(WhenFeature.HOURLY_SIGNAL)!!
        assertEquals(true, RuleRunner.step(notAsleep, at(23), RuleState(), 0).write)
        assertEquals(false, RuleRunner.step(notAsleep, at(23).copy(asleep = true), RuleState(), 0).write)
    }

    @Test fun everySwitchSaysItsReasonAsTheLogText() {
        var st = RuleState()
        var t = 0L
        for (h in listOf(7, 9, 22, 23, 8)) {
            val s = at(h)
            val step = RuleRunner.step(daytime, s, st, t)
            if (step.write != null) assertTrue(step.log!!.endsWith(When.evaluate(daytime, s).let { it.reason.logText(it.value) }))
            st = step.state; t += 3 * 60 * min
        }
    }

    @Test fun remoteHelpShowsTheRuleItsValueAndWhy() {
        val held = RuleState(false, 1_000, ManualHold(false, true, 1_000), true, "on: 08:00 to 21:00", null)
        val j = WhenRunner.ruleJson(WhenFeature.STEP_REMINDER, WhenChoice(on = true, preset = "daytime"), held, Owner.RULE, true)
        assertEquals("step_reminder", j["setting"].asString)
        assertEquals("daytime", j["rule"].asString)
        assertEquals("08:00 to 21:00", j["conditions"].asString)
        assertEquals("rule", j["owner"].asString)
        assertFalse(j["value"].asBoolean)
        assertTrue(j["ruleValue"].asBoolean)
        assertEquals("on: 08:00 to 21:00", j["reason"].asString)
        assertFalse(j["hold"].asJsonObject["value"].asBoolean)
        assertTrue(j["waitingForWatch"].asBoolean)
        val custom = WhenRunner.ruleJson(WhenFeature.HOURLY_SIGNAL, WhenChoice(custom = notFree), RuleState(), Owner.PLUGIN, null)
        assertEquals("custom", custom["rule"].asString)
        assertEquals("not free day", custom["conditions"].asString)
        assertTrue(custom["hold"].isJsonNull)
        assertTrue(custom["waitingForWatch"].isJsonNull)
    }

    @Test fun aChoiceGivesItsRule() {
        assertEquals(WhenPresets.of(WhenFeature.STEP_REMINDER).first().rule, WhenChoice.first(WhenFeature.STEP_REMINDER).rule(WhenFeature.STEP_REMINDER))
        assertNull(WhenChoice(preset = "gone").rule(WhenFeature.STEP_REMINDER))
        assertEquals(daytime, WhenChoice(custom = daytime).rule(WhenFeature.STEP_REMINDER))
    }

    @Test fun editsReplaceOneKindAndNameTheSources() {
        val r = RuleEdit.put(daytime, setOf(ConditionKind.ASLEEP), Condition.Asleep(Mode.NOT_WHEN))
        assertEquals(2, r.conditions.size)
        val where = RuleEdit.put(RuleEdit.put(r, setOf(ConditionKind.IN_AREA, ConditionKind.AWAY), Condition.Away()), setOf(ConditionKind.IN_AREA, ConditionKind.AWAY), Condition.InArea("home"))
        assertEquals(listOf(Condition.InArea("home")), where.conditions.filter { it.kind == ConditionKind.AWAY || it.kind == ConditionKind.IN_AREA })
        assertEquals(daytime, RuleEdit.put(r, setOf(ConditionKind.ASLEEP), null))
        assertEquals(setOf(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.SLEEP, io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME), RuleEdit.sources(where))
    }
}

package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.autolight.AutoLightSettings
import io.github.excusemi.pulsesquared.autolight.LightControls
import io.github.excusemi.pulsesquared.autolight.LightRules
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** While routines: the resolver (cases, Otherwise, Leave as it is, a change by hand), the store, the migration of auto light, the templates, the action. */
class WhileRoutineTest {
    private val c = LightControls("auto_light", "light_duration", listOf("short", "long"))
    private val sets = listOf("auto_light", "light_duration")
    private val asleep = Rule(listOf(Condition.Asleep()))
    private val dark = Rule(listOf(Condition.Dark()))
    private val light = WhileRoutine("light", "Watch light", sets, ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "off", "light_duration" to "short"), asleep),
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), dark),
    ), mapOf("auto_light" to "off", "light_duration" to SettingValue.LEAVE)), on = true)

    private fun snap(asleep: Boolean, dark: Boolean) = ConditionsSnapshot(LocalDateTime.of(2026, 12, 1, 22, 0), asleep = asleep, dark = dark)

    /** A breathing length of 1 kept before the lengths became 2 to 20: no value, and why in words, never a crash. */
    @Test fun aValueTheSettingNoLongerTakesSaysWhy() {
        val s = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find("breathing_minutes")!!
        assertEquals(null, SettingValue.decode(s, "1"))
        assertEquals("not between 2 and 20", SettingValue.problem(s, "1"))
        assertEquals("not between 2 and 20", SettingValue.problem(s, "21"))
        assertEquals("not one of its values", SettingValue.problem(s, "long"))
        assertEquals(5, SettingValue.decode(s, "5"))
        assertEquals(null, SettingValue.problem(s, "5"))
        assertEquals(null, SettingValue.problem(s, SettingValue.LEAVE))
    }

    @Test fun firstMetCaseWinsElseOtherwise() {
        assertEquals(0, WhileResolver.pick(light, snap(asleep = true, dark = true)).index)
        assertEquals(1, WhileResolver.pick(light, snap(asleep = false, dark = true)).index)
        val p = WhileResolver.pick(light, snap(asleep = false, dark = false))
        assertTrue(p.otherwise)
        assertEquals(-1, p.index)
    }

    /**
     * Field 0.1.520: the check after each health read read the watch (0x13, 0x42) 3 to 4 times an hour, all night too.
     * While the case stays and its values are set the read can change nothing: once an hour by day, never in the quiet night.
     */
    @Test fun aCheckWhoseCaseStaysReadsTheWatchOnceAnHourAndNotInTheQuietNight() {
        val hour = WhileResolver.READ_EVERY_MS
        val p = WhileResolver.pick(light, snap(false, true))
        fun state(written: Map<String, String>) = WhileState(case = 1, written = written, at = 1, line = "on", rule = WhileResolver.caseKey(light, p))
        val set = state(mapOf("auto_light" to "on", "light_duration" to "long"))
        fun reads(last: WhileState, waiting: Map<String, String> = emptyMap(), quiet: Boolean = false, lastRead: Long? = 1_000, now: Long = 2_000) =
            WhileResolver.readsWatch(light, p, last, waiting, quiet, lastRead, now)
        assertFalse("read a second ago, the case stays", reads(set))
        assertTrue("an hour since the last read", reads(set, now = 1_000 + hour))
        assertTrue("not read in this process yet", reads(set, lastRead = null))
        assertTrue("the clock went back", reads(set, lastRead = 5_000))
        assertFalse("the quiet night: not even after an hour", reads(set, quiet = true, lastRead = null, now = 1_000 + 9 * hour))
        // Such a check writes nothing, whatever the watch holds.
        for (held in listOf(mapOf("auto_light" to "off", "light_duration" to "short"), mapOf("auto_light" to null, "light_duration" to null), set.written))
            assertTrue(WhileResolver.decide(light, p, held, set).writes.isEmpty())

        // Anything that can end in a write is read for, at night too: another case, a value not written yet, a state of before.
        assertTrue("another case holds now", WhileResolver.readsWatch(light, WhileResolver.pick(light, snap(true, true)), set, emptyMap(), true, 1_000, 2_000))
        assertTrue("a value was not written", reads(state(mapOf("auto_light" to "on")), quiet = true))
        assertTrue("a state without its case", reads(set.copy(rule = null), quiet = true))
        assertTrue("nothing said yet", reads(set.copy(line = ""), quiet = true))
        // Held for the quiet night with the case's own value: it waits, nothing to read for.
        val waits = state(mapOf("light_duration" to "long"))
        assertFalse(reads(waits, waiting = mapOf("auto_light" to "on"), quiet = true))
        assertFalse(reads(waits, waiting = mapOf("auto_light" to "on")))
        // An older change of another value waits: by day it is looked at against the watch (and dropped there).
        assertTrue(reads(set, waiting = mapOf("auto_light" to "off")))
        assertFalse(reads(set, waiting = mapOf("auto_light" to "off"), quiet = true))
        // Left as it is: no value to set, nothing to read for.
        val other = WhileResolver.pick(light, snap(false, false))
        val left = WhileState(case = -1, written = mapOf("auto_light" to "off"), at = 1, line = "off", rule = WhileResolver.caseKey(light, other))
        assertFalse(WhileResolver.readsWatch(light, other, left, emptyMap(), false, 1_000, 2_000))
        // A new link has no read yet: its first check by day reads.
        assertTrue(WhileResolver.readKey("w", "r", 4) != WhileResolver.readKey("w", "r", 5))
        assertEquals(WhileResolver.readKey("w", "r", 4), WhileResolver.readKey("w", "r", 4))
    }

    @Test fun aNewCaseWritesWhatDiffers() {
        val p = WhileResolver.pick(light, snap(false, true))
        val d = WhileResolver.decide(light, p, mapOf("auto_light" to "off", "light_duration" to "long"), WhileState(case = -1))
        assertTrue(d.caseChanged)
        assertEquals(mapOf("auto_light" to "on"), d.writes)
        assertEquals(emptyList<String>(), d.held)
    }

    @Test fun leaveAsItIsWritesNothing() {
        val p = WhileResolver.pick(light, snap(false, false))
        val d = WhileResolver.decide(light, p, mapOf("auto_light" to "on", "light_duration" to "long"), WhileState(case = 1))
        assertEquals(mapOf("auto_light" to "off"), d.writes)
        assertEquals(listOf("light_duration"), d.left)
    }

    @Test fun aChangeByHandHoldsUntilTheCaseChanges() {
        val p = WhileResolver.pick(light, snap(false, true))
        val last = WhileState(case = 1, written = mapOf("auto_light" to "on", "light_duration" to "long"))
        // The person turned the light off by hand: kept, nothing written, no automatic revert.
        val d = WhileResolver.decide(light, p, mapOf("auto_light" to "off", "light_duration" to "long"), last)
        assertFalse(d.caseChanged)
        assertTrue(d.writes.isEmpty())
        assertEquals(listOf("auto_light"), d.held)
        // Not read: nothing known of a change by hand, nothing written either.
        val unread = WhileResolver.decide(light, p, mapOf("auto_light" to null, "light_duration" to null), last)
        assertTrue(unread.writes.isEmpty())
        assertTrue(unread.held.isEmpty())
        // The case changes (asleep): written again.
        val p2 = WhileResolver.pick(light, snap(true, true))
        val d2 = WhileResolver.decide(light, p2, mapOf("auto_light" to "on", "light_duration" to "long"), WhileResolver.after(d, last, emptySet(), 1))
        assertEquals(mapOf("auto_light" to "off", "light_duration" to "short"), d2.writes)
    }

    @Test fun aWriteThatFailedIsTriedAgain() {
        val p = WhileResolver.pick(light, snap(false, true))
        val d = WhileResolver.decide(light, p, mapOf("auto_light" to "off", "light_duration" to "short"), WhileState(case = -1))
        val after = WhileResolver.after(d, WhileState(case = -1), setOf("light_duration"), 5)
        assertEquals(mapOf("auto_light" to "on"), after.written)
        val again = WhileResolver.decide(light, p, mapOf("auto_light" to "on", "light_duration" to "short"), after)
        assertEquals(mapOf("light_duration" to "long"), again.writes)
    }

    @Test fun theStoreKeepsRoutinesAndStatesPerWatch() {
        val st = WhileStore(WatchStore(Mem()))
        st.put("w1", light)
        st.put("w1", light.copy(id = st.newId("w1"), name = "Other", sets = listOf("button_tone")))
        assertEquals(listOf("light", "w1"), st.all("w1").map { it.id })
        assertEquals(light, st.get("w1", "light"))
        assertTrue(st.all("w2").isEmpty())
        st.saveState("w1", "light", WhileState(1, mapOf("auto_light" to "on"), 7, "line"))
        assertEquals(WhileState(1, mapOf("auto_light" to "on"), 7, "line"), st.state("w1", "light"))
        // What it did is kept as data too, for the page to say it in the person's language.
        val said = WhileState(1, mapOf("auto_light" to "on"), 8, "line", said = io.github.excusemi.pulsesquared.routines.WhileSaid(
            mapOf("auto_light" to "on", "light_duration" to "long"), listOf(io.github.excusemi.pulsesquared.conditions.Condition.Dark(offsetMin = 15))))
        st.saveState("w1", "light", said)
        assertEquals(said, st.state("w1", "light"))
        st.remove("w1", "light")
        assertNull(st.get("w1", "light"))
    }

    @Test fun oneRoutinePerSetting() {
        val other = WhileRoutine("w1", "Other", listOf("auto_light"), ValueRules(emptyList(), mapOf("auto_light" to "on")), on = true)
        assertEquals("light", WhileRules.owners(listOf(light, other))["auto_light"]?.id)
        assertEquals("auto_light" to light, WhileRules.clash(other, listOf(light, other)))
        assertNull(WhileRules.clash(other, listOf(light.copy(on = false), other)))
    }

    @Test fun hints() {
        val r = light.copy(cases = light.cases.copy(rules = light.cases.rules + ValueRule(mapOf("auto_light" to "off"), asleep)))
        assertEquals(mapOf(2 to 0), WhileRules.neverWins(r))
        val same = light.copy(cases = ValueRules(listOf(ValueRule(mapOf("auto_light" to "off", "light_duration" to SettingValue.LEAVE), dark)), light.cases.otherwise))
        assertEquals(listOf(0), WhileRules.sameAsOtherwise(same))
        // A switch starts as the opposite of the watch's value.
        assertEquals(mapOf("auto_light" to "on", "light_duration" to "short"), WhileRules.newCase(light, mapOf("auto_light" to "off", "light_duration" to "short"), setOf("auto_light")).value)
    }

    @Test fun templatesMakeTheRoutineOrAddTheirCase() {
        val dark = LightRoutine.apply(LightRoutine.Template.AFTER_DARK, emptyList(), c, emptyMap(), "Watch light")
        assertTrue(dark.new)
        assertTrue(dark.routine.on)
        assertEquals(mapOf("auto_light" to "off", "light_duration" to "short"), dark.routine.cases.otherwise)
        assertTrue(LightRoutine.done(LightRoutine.Template.AFTER_DARK, listOf(dark.routine), c))
        assertFalse(LightRoutine.done(LightRoutine.Template.OFF_ASLEEP, listOf(dark.routine), c))
        // Asleep goes on top of dark.
        val both = LightRoutine.apply(LightRoutine.Template.OFF_ASLEEP, listOf(dark.routine), c, emptyMap(), "Watch light")
        assertFalse(both.new)
        assertEquals(0, both.case)
        assertEquals(listOf(Condition.Asleep()), both.routine.cases.rules[0].rule.conditions)
        assertEquals(listOf(Condition.Dark()), both.routine.cases.rules[1].rule.conditions)
        // Asleep alone: Otherwise is the watch's values now.
        val alone = LightRoutine.apply(LightRoutine.Template.OFF_ASLEEP, emptyList(), c, mapOf("auto_light" to "on", "light_duration" to "long"), "Watch light")
        assertEquals(mapOf("auto_light" to "on", "light_duration" to "long"), alone.routine.cases.otherwise)
        // Dark after asleep.
        val after = LightRoutine.apply(LightRoutine.Template.AFTER_DARK, listOf(alone.routine), c, emptyMap(), "Watch light")
        assertEquals(1, after.case)
    }

    @Test fun theStepReadsAGroup() {
        val params = mapOf(SettingsStep.F_SETTINGS to """{"auto_light":"on","light_duration":"long"}""")
        assertEquals(listOf("auto_light", "light_duration"), SettingsStep.values(params).keys.toList())
        assertEquals("long", SettingsStep.values(params)["light_duration"])
        assertTrue(SettingsStep.values(emptyMap()).isEmpty())
    }

    @Test fun theListLine() {
        val w = object : SummaryWords {
            override fun subject(setting: String) = if (setting == "auto_light") "Light" else null
            override fun value(setting: String, raw: String) = raw
            override fun conditions(rule: Rule) = if (rule == asleep) "asleep" else "dark"
            override fun whileCase(values: String, conditions: String) = "$values while $conditions"
            override fun otherwise(values: String) = "otherwise $values"
            override fun otherwiseLeft() = "otherwise left as it is"
            override fun more(n: Int) = "+$n"
        }
        assertEquals("Light off while asleep; on, long while dark; otherwise off", WhileSummary.line(light, w))
    }

    @Test fun theRoutineWatchFaceReadsAsFaceRules() {
        val r = RoutineFixtures.faceRoutine()
        assertEquals(WhileRoutine.FACE, r.id)
        assertEquals(listOf("watch_face", "custom_slot"), r.sets)
        // Back as the face's rules: the same faces, in the same order.
        assertEquals(RoutineFixtures.FACE_RULES, FaceRoutine.rules(r))
        // "Leave the face as it is" is "Leave as it is".
        val keep = io.github.excusemi.pulsesquared.autoface.FaceRules.KEEP
        assertEquals(mapOf("watch_face" to SettingValue.LEAVE, "custom_slot" to SettingValue.LEAVE), FaceRoutine.values(keep))
        assertEquals(keep, FaceRoutine.face(FaceRoutine.values(keep)))
        assertEquals(io.github.excusemi.pulsesquared.autoface.Face("time_only"), FaceRoutine.face(mapOf("watch_face" to "time_only", "custom_slot" to SettingValue.LEAVE)))
    }

    @Test fun faceTemplatesKeepTheirOrder() {
        val night = FaceRoutine.apply(FaceRoutine.Template.NIGHT, emptyList(), mapOf("watch_face" to "steps"), "Watch face")
        assertTrue(night.new)
        assertEquals(mapOf("watch_face" to "steps", "custom_slot" to SettingValue.LEAVE), night.routine.cases.otherwise)
        val tide = FaceRoutine.apply(FaceRoutine.Template.TIDE, listOf(night.routine), emptyMap(), "Watch face")
        assertEquals(0, tide.case)
        val evening = FaceRoutine.apply(FaceRoutine.Template.EVENING, listOf(tide.routine), emptyMap(), "Watch face")
        assertEquals(2, evening.case)
        val driving = FaceRoutine.apply(FaceRoutine.Template.DRIVING, listOf(evening.routine), emptyMap(), "Watch face")
        assertEquals(0, driving.case)
        assertEquals(listOf(FaceRoutine.Template.DRIVING, FaceRoutine.Template.TIDE, FaceRoutine.Template.NIGHT, FaceRoutine.Template.EVENING),
            driving.routine.cases.rules.map { FaceRoutine.templateOf(it.rule) })
        assertTrue(FaceRoutine.done(FaceRoutine.Template.TIDE, listOf(driving.routine)))
        assertFalse(FaceRoutine.done(FaceRoutine.Template.WAKING, listOf(driving.routine)))
        // Day face: offered while Otherwise leaves the face; it sets Otherwise only.
        val left = driving.routine.copy(cases = driving.routine.cases.copy(otherwise = FaceRoutine.values(io.github.excusemi.pulsesquared.autoface.FaceRules.KEEP)))
        assertFalse(FaceRoutine.done(FaceRoutine.Template.DAY, listOf(left)))
        val day = FaceRoutine.apply(FaceRoutine.Template.DAY, listOf(left), emptyMap(), "Watch face")
        assertEquals(mapOf("watch_face" to "custom", "custom_slot" to "steps"), day.routine.cases.otherwise)
        assertEquals(left.cases.rules, day.routine.cases.rules)
        assertTrue(FaceRoutine.done(FaceRoutine.Template.DAY, listOf(day.routine)))
    }

    @Test fun thePickerLeavesOutWhoYouAre() {
        val ids = SettingChoices.of(io.github.excusemi.pulsesquared.catalog.TestCaps.GBX_H5600).map { it.setting.id }
        assertTrue("auto_light" in ids)
        assertTrue("watch_face" in ids)
        listOf("profile_height_cm", "profile_weight_kg", "profile_sex", "max_heart_rate", "training_background").forEach { assertFalse(it, it in ids) }
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys
    }
}

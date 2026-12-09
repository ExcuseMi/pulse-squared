package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.StepReminderRules
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WatchSound
import io.github.excusemi.pulsesquared.conditions.WatchSoundState
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject
import io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The While routines of the hourly signal, the step reminder, the watch sound and the heart rate sensor, and their ready-made ones. */
class SubjectRoutinesTest {
    private val log = ArrayList<String>()
    private val notAsleep = Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))
    private val asleep = Rule(listOf(Condition.Asleep()))

    // ---- The runner's behaviour on a subject's routine ----

    @Test fun aChangeByHandHoldsUntilTheCaseChanges() {
        val r = WhileRoutine(Subject.HOURLY.id, "Hourly signal", Subject.HOURLY.sets,
            ValueRules(listOf(ValueRule(mapOf("hourly_signal" to "on"), notAsleep)), mapOf("hourly_signal" to "off")), on = true, onlyWorn = false)
        val awake = ConditionsSnapshot(LocalDateTime.of(2026, 12, 4, 10, 0), asleep = false)
        val p = WhileResolver.pick(r, awake)
        val first = WhileResolver.decide(r, p, mapOf("hourly_signal" to "off"), WhileState())
        assertEquals(mapOf("hourly_signal" to "on"), first.writes)
        val after = WhileResolver.after(first, WhileState(), emptySet(), 1)
        // Turned off by hand: held, nothing written.
        val hand = WhileResolver.decide(r, WhileResolver.pick(r, awake), mapOf("hourly_signal" to "off"), after)
        assertTrue(hand.writes.isEmpty())
        assertEquals(listOf("hourly_signal"), hand.held)
        // Asleep: Otherwise, off; awake again: on is written, nothing went back by itself in between.
        val night = WhileResolver.decide(r, WhileResolver.pick(r, awake.copy(asleep = true)), mapOf("hourly_signal" to "off"), WhileResolver.after(hand, after, emptySet(), 2))
        assertTrue(night.caseChanged)
        assertTrue(night.writes.isEmpty())
        val morning = WhileResolver.decide(r, WhileResolver.pick(r, awake), mapOf("hourly_signal" to "off"), WhileResolver.after(night, after, emptySet(), 3))
        assertEquals(mapOf("hourly_signal" to "on"), morning.writes)
    }

    // ---- Ready-made routines ----

    @Test fun aTemplateMakesTheRoutineOnAndTheNextAddsItsCaseInOrder() {
        val a = SubjectRoutines.apply(Template.HOURLY_DAYTIME, emptyList(), emptyMap(), "Hourly signal")
        assertTrue(a.new)
        assertTrue(a.routine.on)
        assertEquals(Subject.HOURLY.id, a.routine.id)
        assertEquals(mapOf("hourly_signal" to "off"), a.routine.cases.otherwise)
        assertTrue(SubjectRoutines.done(Template.HOURLY_DAYTIME, listOf(a.routine)))
        assertFalse(SubjectRoutines.done(Template.HOURLY_OFF_ASLEEP, listOf(a.routine)))
        // "Off while asleep" goes above the daytime case.
        val b = SubjectRoutines.apply(Template.HOURLY_OFF_ASLEEP, listOf(a.routine), emptyMap(), "Hourly signal")
        assertFalse(b.new)
        assertEquals(0, b.case)
        assertEquals(listOf("off", "on"), b.routine.cases.rules.map { it.value["hourly_signal"] })
    }

    @Test fun templatesOfEachSubject() {
        val quiet = SubjectRoutines.apply(Template.SOUND_QUIET_DND, emptyList(), mapOf("notification_sound_mode" to "custom"), "Watch sound").routine
        assertEquals(mapOf("notification_sound_mode" to "custom", "notification_vibration_mode" to "on"), quiet.cases.otherwise)
        val hr = SubjectRoutines.apply(Template.HR_NIGHT, emptyList(), emptyMap(), "Heart rate sensor").routine
        assertEquals(2, hr.cases.rules.size)
        assertTrue(SubjectRoutines.done(Template.HR_NIGHT, listOf(hr)))
        val step = SubjectRoutines.apply(Template.STEP_WORK_HOURS, emptyList(), emptyMap(), "Step reminder").routine
        assertEquals(mapOf("step_reminder" to "off"), step.cases.otherwise)
        assertFalse(step.onlyWorn)
        // A template added twice adds nothing.
        assertEquals(step.cases, SubjectRoutines.apply(Template.STEP_WORK_HOURS, listOf(step), emptyMap(), "Step reminder").routine.cases)
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys
    }
}

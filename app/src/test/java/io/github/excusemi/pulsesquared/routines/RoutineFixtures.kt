package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.autoface.Face
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WatchSound

/** Ready routines for tests and screenshots. */
object RoutineFixtures {
    private val timeOnly = Face(Face.TIME_ONLY)

    /** The face rules of a full "Watch face": driving, a high heart rate, tide, the night, waking, the evening, the step goal; otherwise steps. */
    val FACE_RULES: ValueRules<Face> = ValueRules(listOf(
        ValueRule(timeOnly, Rule(listOf(Condition.Driving()))),
        ValueRule(Face.CUSTOM_HR, Rule(listOf(Condition.HeartRateHigh(120, 105), Condition.Asleep(Mode.NOT_WHEN)))),
        ValueRule(Face(Face.TIDE), Rule(listOf(Condition.NearTidePort()))),
        ValueRule(timeOnly, Rule(listOf(Condition.Asleep()), or = listOf(listOf(Condition.TimeWindow(0, 5 * 60))))),
        ValueRule(Face(Face.CUSTOM, "sleep_score_and_level"), Rule(listOf(Condition.AfterWaking(60), Condition.NightRead()))),
        ValueRule(Face.CUSTOM_HR, Rule(listOf(Condition.TimeWindow(21 * 60, 0)))),
        ValueRule(Face.CUSTOM_HR, Rule(listOf(Condition.StepGoal()))),
    ), Face.CUSTOM_STEPS)

    fun faceRoutine(name: String = "Watch face"): WhileRoutine = WhileRoutine(WhileRoutine.FACE, name, FaceRoutine.SETS,
        ValueRules(FACE_RULES.rules.map { ValueRule(FaceRoutine.values(it.value), it.rule) }, FaceRoutine.values(FACE_RULES.otherwise)), on = true)

    /** "Watch sound" from sound rules: quiet is both settings off, otherwise [mine]. */
    fun soundRoutine(rules: ValueRules<String>, mine: Map<String, String>, name: String): WhileRoutine {
        fun values(v: String) = if (v == WatchSound.QUIET) WatchSound.SETTINGS.associateWith { WatchSound.OFF } else mine
        val s = SubjectRoutines.Subject.SOUND
        return WhileRoutine(s.id, name, s.sets, ValueRules(rules.rules.map { ValueRule(values(it.value), it.rule) }, values(rules.otherwise)), on = true, onlyWorn = false)
    }
}

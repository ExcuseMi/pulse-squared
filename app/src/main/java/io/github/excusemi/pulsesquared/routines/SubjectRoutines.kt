package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.StepReminderRules
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WatchSound
import io.github.excusemi.pulsesquared.conditions.WatchSoundState
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import java.time.DayOfWeek

/**
 * The hourly signal, the step reminder, the watch sound and the heart rate sensor as While routines, one per subject:
 * their ready-made routines. Pure.
 */
object SubjectRoutines {
    /** A subject: its routine's [id], the catalog settings it sets, and its label of before in the App log. */
    enum class Subject(val id: String, val sets: List<String>) {
        HOURLY("hourly", listOf("hourly_signal")),
        STEP("step", listOf("step_reminder")),
        SOUND("sound", WatchSound.SETTINGS),
        HR("hr", listOf(HrSensor.KEY));

        companion object {
            fun of(id: String): Subject? = entries.firstOrNull { it.id == id }
        }
    }

    /** The App log's label of a moved subject's routine: the words of before, so existing greps and Remote help stay valid. */
    fun label(s: Subject, watch: String): String = when (s) {
        Subject.HOURLY -> "Hourly signal ($watch)"
        Subject.STEP -> "Step reminder ($watch)"
        Subject.SOUND -> "Watch sound ($watch)"
        Subject.HR -> "Heart rate sensor (auto)"
    }

    // ---- Ready-made routines ----

    /** The ready-made routines of the four subjects, in their order per subject (a case of an earlier one goes above). */
    enum class Template(val key: String, val subject: Subject) {
        HOURLY_OFF_ASLEEP("hourly_off_asleep", Subject.HOURLY),
        HOURLY_DAYTIME("hourly_daytime", Subject.HOURLY),
        STEP_WORK_HOURS("step_work_hours", Subject.STEP),
        STEP_DAYTIME("step_daytime", Subject.STEP),
        SOUND_QUIET_DND("sound_quiet_dnd", Subject.SOUND),
        SOUND_QUIET_ASLEEP("sound_quiet_asleep", Subject.SOUND),
        HR_NIGHT("hr_night", Subject.HR);

        companion object {
            fun of(key: String): Template? = entries.firstOrNull { it.key == key }
        }
    }

    private val WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    private val ASLEEP = Rule(listOf(Condition.Asleep()))
    private val DAYTIME = Rule(listOf(Condition.TimeWindow(8 * 60, 21 * 60)))
    private val QUIET = WatchSound.SETTINGS.associateWith { WatchSound.OFF }

    /** The cases [t] adds, in their order. */
    fun cases(t: Template): List<ValueRule<Map<String, String>>> = when (t) {
        Template.HOURLY_OFF_ASLEEP -> listOf(ValueRule(mapOf("hourly_signal" to "off"), ASLEEP))
        Template.HOURLY_DAYTIME -> listOf(ValueRule(mapOf("hourly_signal" to "on"), DAYTIME))
        Template.STEP_WORK_HOURS -> listOf(ValueRule(mapOf("step_reminder" to "on"), Rule(listOf(Condition.Days(WEEKDAYS), Condition.TimeWindow(9 * 60, 17 * 60)))))
        Template.STEP_DAYTIME -> listOf(ValueRule(mapOf("step_reminder" to "on"), DAYTIME))
        Template.SOUND_QUIET_DND -> listOf(ValueRule(QUIET, Rule(listOf(Condition.Dnd()))))
        Template.SOUND_QUIET_ASLEEP -> listOf(ValueRule(QUIET, ASLEEP))
        Template.HR_NIGHT -> HrSensor.DEFAULT_RULES.rules.map { ValueRule(mapOf(HrSensor.KEY to it.value), it.rule) }
    }

    /**
     * A new routine's Otherwise for [t]: the opposite of its case where that is plain (off outside the hours, on while
     * awake, workouts only by day), else the watch's values [now] (the sound and vibration on when not read).
     */
    fun otherwise(t: Template, now: Map<String, String>): Map<String, String> = when (t) {
        // "Only while awake": on the rest of the time.
        Template.HOURLY_OFF_ASLEEP -> mapOf("hourly_signal" to "on")
        Template.HOURLY_DAYTIME -> mapOf("hourly_signal" to "off")
        Template.STEP_WORK_HOURS, Template.STEP_DAYTIME -> mapOf("step_reminder" to "off")
        Template.SOUND_QUIET_DND, Template.SOUND_QUIET_ASLEEP ->
            WatchSound.SETTINGS.associateWith { s -> now[s]?.takeIf { it.isNotEmpty() && it != WatchSound.OFF } ?: "on" }
        Template.HR_NIGHT -> mapOf(HrSensor.KEY to HrSensor.DEFAULT_RULES.otherwise)
    }

    /** The routine that sets [s] on this watch: ours, else one that is on and sets its first setting, else any that does. */
    fun owner(all: List<WhileRoutine>, s: Subject): WhileRoutine? =
        all.firstOrNull { it.id == s.id } ?: all.firstOrNull { it.on && s.sets.first() in it.sets } ?: all.firstOrNull { s.sets.first() in it.sets }

    private fun sameRule(a: Rule, b: Rule) = a.groups.map { it.toSet() }.toSet() == b.groups.map { it.toSet() }.toSet()

    /** The template a case is (its conditions are one of a template's of [s]), else null. */
    fun templateOf(rule: Rule, s: Subject): Template? =
        Template.entries.firstOrNull { t -> t.subject == s && cases(t).any { sameRule(it.rule, rule) } }

    /** Whether [t] is there already: the subject's routine has its cases. */
    fun done(t: Template, all: List<WhileRoutine>): Boolean {
        val o = owner(all, t.subject) ?: return false
        return cases(t).all { c -> o.cases.rules.any { sameRule(it.rule, c.rule) } }
    }

    /**
     * [t] made real in [all]: a new routine ([name], on) with its cases and [otherwise], or its cases added to the routine
     * that sets the subject, after the cases of the templates before it (a case the person made keeps its place above).
     */
    fun apply(t: Template, all: List<WhileRoutine>, now: Map<String, String>, name: String): LightRoutine.Applied {
        val add = cases(t)
        val owner = owner(all, t.subject)
            ?: return LightRoutine.Applied(WhileRoutine(t.subject.id, name, t.subject.sets, ValueRules(add, otherwise(t, now)), on = true, onlyWorn = false), true, 0)
        val missing = add.filter { c -> owner.cases.rules.none { sameRule(it.rule, c.rule) } }
        val at = owner.cases.rules.indexOfLast { r -> templateOf(r.rule, t.subject)?.let { it.ordinal < t.ordinal } == true } + 1
        val list = owner.cases.rules.toMutableList().apply {
            addAll(at, missing.map { c -> ValueRule(owner.sets.associateWith { c.value[it] ?: SettingValue.LEAVE }, c.rule) })
        }
        return LightRoutine.Applied(owner.copy(cases = owner.cases.copy(rules = list), on = true), false, at)
    }
}

package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.conditions.ConditionKind.ASLEEP
import io.github.excusemi.pulsesquared.conditions.ConditionKind.AWAY
import io.github.excusemi.pulsesquared.conditions.ConditionKind.DARK
import io.github.excusemi.pulsesquared.conditions.ConditionKind.DAYS
import io.github.excusemi.pulsesquared.conditions.ConditionKind.DND
import io.github.excusemi.pulsesquared.conditions.ConditionKind.DRIVING
import io.github.excusemi.pulsesquared.conditions.ConditionKind.FREE_DAY
import io.github.excusemi.pulsesquared.conditions.ConditionKind.IN_AREA
import io.github.excusemi.pulsesquared.conditions.ConditionKind.NIGHT_WINDOW
import io.github.excusemi.pulsesquared.conditions.ConditionKind.PROVIDER_FACT
import io.github.excusemi.pulsesquared.conditions.ConditionKind.TIME
import java.time.DayOfWeek

/**
 * A feature a "When" rule can drive, and the conditions it may use (the approved matrix). A [gate] feature switches no
 * watch setting: its rule always applies (no switch of its own) and says when the feature's message may go out.
 */
enum class WhenFeature(val allowed: Set<ConditionKind>, val gate: Boolean = false) {
    /** A gate ([gate]): the phone apps' notifications go to the watch while the rule holds, else they stay on the phone. */
    NOTIFICATIONS(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY, DND, PROVIDER_FACT), gate = true),
    STEP_REMINDER(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY)),
    HOURLY_SIGNAL(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DND)),
    /** The value rules of auto light (on or off, each with its light duration). */
    AUTO_LIGHT(setOf(ASLEEP, DARK, TIME, DAYS, FREE_DAY, DRIVING, IN_AREA, AWAY, NIGHT_WINDOW)),
    /** A gate ([gate]): a calendar reminder that is due goes out while the rule holds, else waits until the event starts. */
    CALENDAR_REMINDERS(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY, DND, PROVIDER_FACT), gate = true),
    /** A gate ([gate]): a notification source's message goes out while its rule holds (scope "src:<key>"). */
    SOURCE(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY, DND, PROVIDER_FACT), gate = true),
    /** A gate ([gate]): a binding's actions run when its trigger fires while its rule holds (scope "bind:<id>"); else skipped. */
    BINDING(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY, DND, PROVIDER_FACT, ConditionKind.SLEEP_LEFT), gate = true),
    /**
     * A gate ([gate]): one step of a watch's button list runs at a press while its rule holds, else it is skipped
     * (scope "step:<step>", [io.github.excusemi.pulsesquared.watchbutton.ButtonStepRules]). Never set: it runs every time.
     */
    BUTTON_STEP(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY, DND, PROVIDER_FACT, ConditionKind.SLEEP_LEFT), gate = true),
    /** The value rules of the automatic watch face (which face, first rule that holds). No presets. */
    AUTO_FACE(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY, DND, DARK, PROVIDER_FACT, NIGHT_WINDOW,
        ConditionKind.AFTER_WAKING, ConditionKind.STEP_GOAL, ConditionKind.NIGHT_READ, ConditionKind.HEART_RATE_HIGH, ConditionKind.TIDE_PORT)),
    /** The value rules of the heart rate sensor's Automatic (always, workouts only, off). */
    HR_SENSOR(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY, NIGHT_WINDOW, ConditionKind.NIGHT_READ, ConditionKind.AFTER_WAKING)),
    /** The value rules of the watch's own notification sound and vibration (as set, or silent). */
    WATCH_SOUND(setOf(TIME, DAYS, FREE_DAY, ASLEEP, DRIVING, IN_AREA, AWAY, DND, NIGHT_WINDOW, PROVIDER_FACT)),
    /**
     * The cases of a While routine (watch settings kept a certain way): every condition auto light and the face allow,
     * but heart rate high and near a tide port, which only the face's own facts know ([ROUTINE_FACE]). No presets.
     */
    ROUTINE(AUTO_LIGHT.allowed + AUTO_FACE.allowed - setOf(ConditionKind.HEART_RATE_HIGH, ConditionKind.TIDE_PORT)),
    /** The cases of a While routine that sets the face: its runner knows heart rate high and near a tide port too. */
    ROUTINE_FACE(AUTO_LIGHT.allowed + AUTO_FACE.allowed),
}

/** A gate whose run is skipped, not held back, while its rule does not hold: a routine or one step of the watch button. */
val WhenFeature.skips: Boolean get() = this == WhenFeature.BINDING || this == WhenFeature.BUTTON_STEP

/** A feature whose rules pick a value ([ValueRules]): its rules live on its own page, never in [WhenStore]. */
val WhenFeature.valueRules: Boolean get() = this in setOf(WhenFeature.AUTO_FACE, WhenFeature.HR_SENSOR, WhenFeature.AUTO_LIGHT, WhenFeature.WATCH_SOUND, WhenFeature.ROUTINE, WhenFeature.ROUTINE_FACE)

/** Why a rule is not valid for a feature. */
sealed class RuleProblem {
    data class NotAllowed(val condition: Condition) : RuleProblem()
    data class BadTime(val condition: Condition.TimeWindow) : RuleProblem()
    data class NoDays(val condition: Condition.Days) : RuleProblem()
    data class NoAreaId(val condition: Condition.InArea) : RuleProblem()
    data class NoFactKey(val condition: Condition.Fact) : RuleProblem()
}

/** A ready-made rule for a feature. [id] is the key for its title and the stored choice. */
data class WhenPreset(val id: String, val feature: WhenFeature, val rule: Rule)

object WhenPresets {
    private val WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

    val all: List<WhenPreset> = listOf(
        // Step reminder
        WhenPreset("work_hours", WhenFeature.STEP_REMINDER, Rule(listOf(Condition.Days(WEEKDAYS), Condition.TimeWindow(9 * 60, 17 * 60)))),
        WhenPreset("daytime", WhenFeature.STEP_REMINDER, Rule(listOf(Condition.TimeWindow(8 * 60, 21 * 60)))),
        WhenPreset("not_free_days", WhenFeature.STEP_REMINDER, Rule(listOf(Condition.FreeDay(Mode.NOT_WHEN)))),
        // Hourly signal
        WhenPreset("daytime", WhenFeature.HOURLY_SIGNAL, Rule(listOf(Condition.TimeWindow(8 * 60, 21 * 60)))),
        WhenPreset("not_asleep", WhenFeature.HOURLY_SIGNAL, Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))),
        WhenPreset("not_free_days", WhenFeature.HOURLY_SIGNAL, Rule(listOf(Condition.FreeDay(Mode.NOT_WHEN)))),
        // Calendar reminders (the first is the default)
        WhenPreset("not_asleep_driving", WhenFeature.CALENDAR_REMINDERS, Rule(listOf(Condition.Asleep(Mode.NOT_WHEN), Condition.Driving(Mode.NOT_WHEN)))),
        WhenPreset("awake", WhenFeature.CALENDAR_REMINDERS, Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))),
        // At home and awake: arriving home makes it true.
        WhenPreset("home_awake", WhenFeature.CALENDAR_REMINDERS, Rule(listOf(Condition.InArea(io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID), Condition.Asleep(Mode.NOT_WHEN)))),
        // Notification sources (the first is a new source's default; an urgent one starts on Always).
        WhenPreset("not_asleep_driving", WhenFeature.SOURCE, Rule(listOf(Condition.Asleep(Mode.NOT_WHEN), Condition.Driving(Mode.NOT_WHEN)))),
        WhenPreset("awake", WhenFeature.SOURCE, Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))),
        WhenPreset("home_awake", WhenFeature.SOURCE, Rule(listOf(Condition.InArea(io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID), Condition.Asleep(Mode.NOT_WHEN)))),
        // Bindings: Always first (a binding never set runs at its trigger, as the watch button did), then the others.
        WhenPreset(ALWAYS, WhenFeature.BINDING, Rule(emptyList())),
        WhenPreset("awake", WhenFeature.BINDING, Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))),
        WhenPreset("home_awake", WhenFeature.BINDING, Rule(listOf(Condition.InArea(io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID), Condition.Asleep(Mode.NOT_WHEN)))),
        // A step of the watch button: Always first (a step never set runs at every press), then not at home, awake.
        WhenPreset(ALWAYS, WhenFeature.BUTTON_STEP, Rule(emptyList())),
        WhenPreset("not_home", WhenFeature.BUTTON_STEP, Rule(listOf(Condition.InArea(io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.HOME_ID, Mode.NOT_WHEN)))),
        WhenPreset("awake", WhenFeature.BUTTON_STEP, Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))),
    ) + WhenFeature.entries.filter { it != WhenFeature.BINDING && it != WhenFeature.BUTTON_STEP && !it.valueRules }.map { WhenPreset(ALWAYS, it, Rule(emptyList())) }

    /** No conditions: the feature is always on, a gate's message goes out at its time (the watch worn and connected). */
    const val ALWAYS = "always"

    fun of(feature: WhenFeature): List<WhenPreset> = all.filter { it.feature == feature }

    /** What is wrong with [rule] for [feature]; empty when it is valid. */
    fun validate(feature: WhenFeature, rule: Rule): List<RuleProblem> = rule.all.mapNotNull { c ->
        when {
            c.kind !in feature.allowed -> RuleProblem.NotAllowed(c)
            c is Condition.TimeWindow && (c.startMinute !in 0 until 1440 || c.endMinute !in 0 until 1440 || c.startMinute == c.endMinute) ->
                RuleProblem.BadTime(c)
            c is Condition.Days && c.days.isEmpty() -> RuleProblem.NoDays(c)
            c is Condition.InArea && c.id.isBlank() -> RuleProblem.NoAreaId(c)
            c is Condition.Fact && c.key.isBlank() -> RuleProblem.NoFactKey(c)
            else -> null
        }
    }
}

package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.autoface.Face
import io.github.excusemi.pulsesquared.autoface.FaceRules
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules

/**
 * The routine "Watch face": the automatic face's rules as a While routine that sets
 * the face and the Custom face's item. Its cases run through the face's own runner
 * ([io.github.excusemi.pulsesquared.autoface.AutoFaceRunner]: its facts, the pin, the faces that cannot be shown now,
 * a face waiting for the watch, the tide port). Pure.
 */
object FaceRoutine {
    const val FACE = "watch_face"
    const val ITEM = "custom_slot"
    val SETS = listOf(FACE, ITEM)

    /** A face as the routine's values; "Leave the face as it is" ([FaceRules.KEEP]) leaves both. */
    fun values(f: Face): Map<String, String> =
        if (f == FaceRules.KEEP) mapOf(FACE to SettingValue.LEAVE, ITEM to SettingValue.LEAVE)
        else mapOf(FACE to f.face, ITEM to (f.item ?: SettingValue.LEAVE))

    /** The routine's values as a face: the face left as it is is [FaceRules.KEEP]; the item only with a face. */
    fun face(v: Map<String, String>): Face {
        val face = v[FACE]?.takeIf { it.isNotEmpty() && it != SettingValue.LEAVE } ?: return FaceRules.KEEP
        return Face(face, v[ITEM]?.takeIf { it.isNotEmpty() && it != SettingValue.LEAVE })
    }

    /** [r]'s cases as the face rules the runner reads. */
    fun rules(r: WhileRoutine): ValueRules<Face> =
        ValueRules(r.cases.rules.map { ValueRule(face(it.value), it.rule) }, face(r.cases.otherwise))

    /** The routine that sets the face on this watch: the one that is on, else ours, else any. */
    fun owner(all: List<WhileRoutine>): WhileRoutine? =
        all.firstOrNull { it.on && FACE in it.sets } ?: all.firstOrNull { it.id == WhileRoutine.FACE } ?: all.firstOrNull { FACE in it.sets }

    /** Whether [r] runs through the face's runner: it sets the face. */
    fun isFace(r: WhileRoutine) = FACE in r.sets

    /**
     * The face's ready-made routines, in their fixed order (the precedence of before): each a case of "Watch face";
     * [DAY] only sets Otherwise.
     */
    enum class Template(val key: String) {
        DRIVING("face_driving"),
        HR_HIGH("face_hr_high"),
        TIDE("face_tide"),
        NIGHT("face_night"),
        WAKING("face_waking"),
        EVENING("face_evening"),
        DAY("face_day"),
    }

    /** The case of [t] (none for [Template.DAY]). */
    fun case(t: Template): ValueRule<Face>? = when (t) {
        Template.DRIVING -> ValueRule(Face(Face.TIME_ONLY), Rule(listOf(Condition.Driving())))
        Template.HR_HIGH -> ValueRule(Face.CUSTOM_HR, Rule(listOf(Condition.HeartRateHigh(120, 105), Condition.Asleep(Mode.NOT_WHEN))))
        Template.TIDE -> ValueRule(Face(Face.TIDE), Rule(listOf(Condition.NearTidePort())))
        // Asleep and the sun down: a nap by day keeps the face of the day.
        Template.NIGHT -> ValueRule(Face(Face.TIME_ONLY), Rule(listOf(Condition.Asleep(), Condition.Dark())))
        Template.WAKING -> ValueRule(Face(Face.CUSTOM, "sleep_score_and_level"), Rule(listOf(Condition.AfterWaking(60), Condition.NightRead())))
        Template.EVENING -> ValueRule(Face.CUSTOM_HR, Rule(listOf(Condition.TimeWindow(FaceRules.EVENING_MIN, 0))))
        Template.DAY -> null
    }

    /** The template a case is (by what its conditions read), else null: a case the person made. */
    fun templateOf(rule: Rule): Template? {
        val all = rule.all
        fun has(k: (Condition) -> Boolean) = all.any { it.mode == Mode.ONLY_WHEN && k(it) }
        return when {
            has { it is Condition.Driving } -> Template.DRIVING
            all.any { it is Condition.HeartRateHigh } -> Template.HR_HIGH
            has { it is Condition.NearTidePort || it is Condition.InArea } -> Template.TIDE
            has { it is Condition.Asleep } -> Template.NIGHT
            has { it is Condition.AfterWaking } -> Template.WAKING
            has { it is Condition.TimeWindow && it.startMinute == FaceRules.EVENING_MIN } -> Template.EVENING
            else -> null
        }
    }

    /**
     * Whether [t] is there already. [Template.DAY] counts as there while no face case exists, or Otherwise is a face
     * already (only "Leave as it is" asks for one).
     */
    fun done(t: Template, all: List<WhileRoutine>): Boolean {
        val o = owner(all)
        if (t == Template.DAY) return o == null || o.cases.rules.isEmpty() || face(o.cases.otherwise) != FaceRules.KEEP
        return o?.cases?.rules?.any { templateOf(it.rule) == t } == true
    }

    /**
     * [t] made real in [all]: a new routine "Watch face" ([name]) on, its Otherwise the face shown now ([now], left as it
     * is when not read), or its case added to the routine that sets the face at its place in the fixed order.
     * [Template.DAY]: Otherwise becomes [day], the face the person picked (Custom with Steps first).
     */
    fun apply(t: Template, all: List<WhileRoutine>, now: Map<String, String>, name: String, day: Face = Face.CUSTOM_STEPS): LightRoutine.Applied {
        val owner = owner(all)
        if (t == Template.DAY) {
            val base = owner ?: WhileRoutine(WhileRoutine.FACE, name, SETS, ValueRules(emptyList(), values(FaceRules.KEEP)))
            return LightRoutine.Applied(base.copy(cases = base.cases.copy(otherwise = base.cases.otherwise + values(day)), on = true), owner == null, -1)
        }
        val c = case(t)!!
        val value = values(c.value)
        if (owner == null) {
            val otherwise = SETS.associateWith { now[it]?.takeIf { v -> v.isNotEmpty() } ?: SettingValue.LEAVE }
            return LightRoutine.Applied(WhileRoutine(WhileRoutine.FACE, name, SETS, ValueRules(listOf(ValueRule(value, c.rule)), otherwise), on = true), true, 0)
        }
        // After the last case of a template before it in the order; a case the person made keeps its place above.
        val at = owner.cases.rules.indexOfLast { r -> templateOf(r.rule)?.let { it.ordinal < t.ordinal } == true } + 1
        val list = owner.cases.rules.toMutableList().apply { add(at, ValueRule(owner.sets.associateWith { value[it] ?: SettingValue.LEAVE }, c.rule)) }
        return LightRoutine.Applied(owner.copy(cases = owner.cases.copy(rules = list), on = true), false, at)
    }
}

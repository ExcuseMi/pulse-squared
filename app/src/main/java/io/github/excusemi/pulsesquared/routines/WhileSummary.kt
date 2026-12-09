package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.conditions.Rule

/** The words a routine's one line is made of, in the app's language; tests give their own. */
interface SummaryWords {
    /** The short word of a setting ("Light"); null: its value says it alone (light duration: "long"). */
    fun subject(setting: String): String?
    /** A value in words, lower case ("on", "long"). */
    fun value(setting: String, raw: String): String
    /** A case's conditions, lower case ("dark", "asleep"). */
    fun conditions(rule: Rule): String
    /** "<values> while <conditions>". */
    fun whileCase(values: String, conditions: String): String
    /** "otherwise <values>". */
    fun otherwise(values: String): String
    /** "otherwise left as it is". */
    fun otherwiseLeft(): String
    /** "+2": more cases. */
    fun more(n: Int): String
}

/**
 * A routine's one line on the routine list, Active now and Activity: "Light off while asleep; on, long while dark;
 * otherwise off". A case says what differs from Otherwise (else its first setting); the short word of a setting is
 * said once. More than two cases: the first two, "+N", then Otherwise. Pure.
 */
object WhileSummary {
    /** The values said: the Custom face is named by its item ("heart rate", not "custom, heart rate"); its item alone only with it. */
    fun shown(v: Map<String, String>): Map<String, String> = lightShown(v).let { l -> when {
        l[FaceRoutine.FACE] == "custom" && l[FaceRoutine.ITEM] != null -> l - FaceRoutine.FACE
        FaceRoutine.FACE in l -> l - FaceRoutine.ITEM
        else -> l
    } }

    /** The light off says no duration ("Light off", not "Light off, short"); the stored duration stays as it is. */
    fun lightShown(v: Map<String, String>): Map<String, String> =
        if (v.any { (k, x) -> lightOff(k, x) }) v.filterKeys { !it.endsWith("light_duration") } else v

    /** Whether [key] is the auto light and [value] has it off. */
    fun lightOff(key: String, value: String?): Boolean = key.endsWith("auto_light") && (value == "off" || value == "false")

    fun line(r: WhileRoutine, w: SummaryWords): String {
        val said = HashSet<String>()
        fun item(s: String, raw: String): String {
            val v = w.value(s, raw)
            val subject = w.subject(s) ?: return v
            return if (said.add(subject)) "$subject $v" else v
        }
        val other = r.values(-1)
        val shown = r.cases.rules.indices.take(2)
        val parts = shown.map { i ->
            val v = r.values(i)
            val set = shown(v.filterValues { it != SettingValue.LEAVE && it.isNotEmpty() })
            // The first setting (the subject: "Light off") always, then what differs from Otherwise.
            val first = set.keys.firstOrNull()
            val items = set.filter { (k, x) -> k == first || !other[k].equals(x, ignoreCase = true) }
            w.whileCase(items.map { (k, x) -> item(k, x) }.joinToString(", "), w.conditions(r.cases.rules[i].rule))
        }.toMutableList()
        if (r.cases.rules.size > 2) parts += w.more(r.cases.rules.size - 2)
        val first = shown(other.filterValues { it != SettingValue.LEAVE && it.isNotEmpty() }).entries.firstOrNull()
        parts += if (first == null) w.otherwiseLeft() else w.otherwise(item(first.key, first.value))
        return parts.joinToString("; ")
    }
}

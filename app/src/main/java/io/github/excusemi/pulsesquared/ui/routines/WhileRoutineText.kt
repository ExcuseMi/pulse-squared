package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.conditions.conditionText
import io.github.excusemi.pulsesquared.conditions.lowerFirst
import io.github.excusemi.pulsesquared.conditions.ruleSummary
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.routines.WhileState
import io.github.excusemi.pulsesquared.ui.design.SwListRow

/**
 * [r] setting [sets]: a setting it keeps keeps its values; a new one starts from the watch's value, a switch opposite
 * in the cases. Not read from the watch: in a case the value its row shows ([SettingValue.fallback], a switch on), in
 * Otherwise "Leave as it is". Never a value shown that is not kept.
 */
fun withSets(r: WhileRoutine, sets: List<String>, seed: Map<String, String>, switches: Set<String>): WhileRoutine {
    fun fill(v: Map<String, String>, case: Boolean) = sets.associateWith { s ->
        v[s] ?: seed[s]?.takeIf { it.isNotEmpty() }?.let { x -> if (case && s in switches) (if (x == "on") "off" else "on") else x }
            ?: if (!case) SettingValue.LEAVE else if (s in switches) "on" else SettingsCatalog.find(s)?.let(SettingValue::fallback).orEmpty()
    }
    return r.copy(sets = sets, cases = r.cases.copy(rules = r.cases.rules.map { it.copy(value = fill(it.value, true)) }, otherwise = fill(r.cases.otherwise, false)))
}

/**
 * Whether [id]'s row shows for [values]: the Custom face's item only with the Custom face (in Otherwise also while the
 * face is left as it is), as on the settings page.
 */
fun shownIn(id: String, values: Map<String, String>, otherwise: Boolean): Boolean {
    // The light's duration means nothing while the light is off: no row (its value is kept).
    if (id.endsWith("light_duration")) return values.none { (k, v) -> io.github.excusemi.pulsesquared.routines.WhileSummary.lightOff(k, v) }
    if (id != io.github.excusemi.pulsesquared.routines.FaceRoutine.ITEM) return true
    val face = values[io.github.excusemi.pulsesquared.routines.FaceRoutine.FACE]
    return face == "custom" || (otherwise && (face == null || face == SettingValue.LEAVE))
}

/** "Now: Light on, long (dark)": what [r] keeps by [p] and why. */
@Composable
fun nowText(r: WhileRoutine, p: Pick<Map<String, String>>, places: List<io.github.excusemi.pulsesquared.phoneevents.Place> = emptyList(),
    facts: List<io.github.excusemi.pulsesquared.conditions.FactRow> = emptyList()): String {
    return stringResource(R.string.wr_now, saidText(io.github.excusemi.pulsesquared.routines.WhileSaid.of(r, p), places, facts, otherwise = p.otherwise))
}

/**
 * "Light on, long (dark)": values and the conditions that held, in the person's language. [otherwise]: Otherwise
 * applied ("no rule holds"); a winning rule without conditions says "always".
 */
@Composable
fun saidText(s: io.github.excusemi.pulsesquared.routines.WhileSaid, places: List<io.github.excusemi.pulsesquared.phoneevents.Place> = emptyList(),
    facts: List<io.github.excusemi.pulsesquared.conditions.FactRow> = emptyList(), otherwise: Boolean = false): String {
    val why = when {
        otherwise -> stringResource(R.string.wr_now_no_rule)
        s.held.isEmpty() -> stringResource(R.string.rules_always_mid)
        else -> lowerFirst(ruleSummary(io.github.excusemi.pulsesquared.conditions.Rule(s.held), places, facts))
    }
    return "${valuesWords(s.values)} ($why)"
}

/**
 * What [ui]'s routine last did, as its rule rows say it: "Otherwise: Sound per event, Vibration per event", "Dark:
 * Light on, long". The rule by the person's name for it, else by the conditions that held, else by its place; a state
 * kept without its data ([WhileState.said]) is said from the case and what it wrote. Never the stored log line.
 */
@Composable
fun lastText(ui: WhileRoutineUi, last: io.github.excusemi.pulsesquared.routines.WhileState): String {
    val r = ui.routine
    val case = last.case
    val said = last.said
    val known = case != null && (case == OTHERWISE || case in r.cases.rules.indices)
    val values = said?.values ?: last.written.takeIf { it.isNotEmpty() } ?: if (known) r.values(case!!) else emptyMap()
    val rule = when {
        case == OTHERWISE -> stringResource(R.string.rules_otherwise)
        case != null && case in r.cases.rules.indices && !r.cases.rules[case].name.isNullOrBlank() -> r.cases.rules[case].name!!
        said != null && said.held.isNotEmpty() -> ruleSummary(io.github.excusemi.pulsesquared.conditions.Rule(said.held), ui.base.places, ui.base.facts).replaceFirstChar { it.uppercase() }
        case != null && case in r.cases.rules.indices -> autoCaseName(ui, case)
        else -> null
    }
    if (rule == null && values.values.none { it != SettingValue.LEAVE && it.isNotEmpty() }) return stringResource(R.string.wr_last_some)
    return rule?.let { stringResource(R.string.wr_last_what, it, valuesWords(values)) } ?: valuesWords(values)
}

/** "Light on, long": the values of [case] (-1: Otherwise) in words. */
@Composable
fun whileValues(r: WhileRoutine, case: Int): String = valuesWords(r.values(case))

/** "Light on, long": settings' values in words, the short word of a setting said once; "Leave as it is" when none. */
@Composable
fun valuesWords(values: Map<String, String>): String {
    val w = summaryWords()
    val said = HashSet<String>()
    return io.github.excusemi.pulsesquared.routines.WhileSummary.shown(values.filterValues { it != SettingValue.LEAVE && it.isNotEmpty() }).map { (k, v) ->
        val subject = w.subject(k)
        val value = w.value(k, v)
        if (subject != null && said.add(subject)) "$subject $value" else value
    }.distinct().joinToString(", ").ifEmpty { stringResource(R.string.wr_leave) }.replaceFirstChar { it.uppercase() }
}

/**
 * A case's name from its conditions: all of them while they fit on two lines of its title ("Asleep", "Dark, driving",
 * "Within 1 h after waking up, asleep"), else the first and how many more ("In Zwembad and 2 more"). [groups]: each
 * group's conditions in words, the alternatives after the first; null when there is none.
 */
object CaseNames {
    /** Without a measure: the longest name of all conditions, about two lines of a case's title on a 360 dp phone. */
    const val MAX = 44

    fun name(groups: List<List<String>>, orJoin: String, locale: java.util.Locale = java.util.Locale.ENGLISH, fits: (String) -> Boolean = { it.length <= MAX }, more: (String, Int) -> String): String? {
        val g = groups.filter { it.isNotEmpty() }
        if (g.isEmpty()) return null
        val count = g.sumOf { it.size }
        val first = g[0][0].replaceFirstChar { it.uppercase() }
        val all = g.mapIndexed { gi, conds -> conds.mapIndexed { ci, c -> if (gi == 0 && ci == 0) first else lowerFirst(c, locale) }.joinToString(", ") }.joinToString(orJoin)
        return if (count == 1 || fits(all)) all else more(first, count - 1)
    }
}

/** Case [i]'s name: the person's own, else the one made from its conditions ([autoCaseName]). */
@Composable
fun caseName(ui: WhileRoutineUi, i: Int): String = ui.routine.cases.rules[i].name?.takeIf { it.isNotBlank() } ?: autoCaseName(ui, i)

/** Each condition of case [i] in a title's words: the night read is "night read" there, the rest as the rule says them. */
@Composable
private fun caseGroups(ui: WhileRoutineUi, i: Int): List<List<String>> = ui.routine.cases.rules[i].rule.groups.map { g ->
    g.map { c ->
        if (c is io.github.excusemi.pulsesquared.conditions.Condition.NightRead)
            stringResource(if (c.mode == io.github.excusemi.pulsesquared.conditions.Mode.ONLY_WHEN) R.string.rules_t_night_read else R.string.rules_t_not_night_read)
        else conditionText(c, met = true, ui.base.places, ui.base.facts, short = true)
    }
}

/** Case [i]'s name from its conditions ([CaseNames]) without a measure (a page's title); "No condition yet" while it has none. */
@Composable
fun autoCaseName(ui: WhileRoutineUi, i: Int): String {
    val res = androidx.compose.ui.platform.LocalContext.current.resources
    return CaseNames.name(caseGroups(ui, i), stringResource(R.string.when_or_join), androidx.compose.ui.platform.LocalConfiguration.current.locales[0]) { f, n -> res.getString(R.string.wr_case_more, f, n) }
        ?: stringResource(R.string.wr_no_condition)
}

/**
 * Rule [i]'s row title with all its conditions, and the short one ("Asleep and 2 more") the row shows in its place
 * when the long one takes more than two lines at the row's own width ([io.github.excusemi.pulsesquared.ui.design.SwListRow]'s
 * shortTitle); null when there is no shorter one (one condition, or the person's own name).
 */
@Composable
fun caseTitles(ui: WhileRoutineUi, i: Int): Pair<String, String?> {
    ui.routine.cases.rules[i].name?.takeIf { it.isNotBlank() }?.let { return it to null }
    val res = androidx.compose.ui.platform.LocalContext.current.resources
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val groups = caseGroups(ui, i)
    val join = stringResource(R.string.when_or_join)
    val more = { f: String, n: Int -> res.getString(R.string.wr_case_more, f, n) }
    val all = CaseNames.name(groups, join, locale, fits = { true }, more) ?: return stringResource(R.string.wr_no_condition) to null
    val short = CaseNames.name(groups, join, locale, fits = { false }, more)
    return all to short?.takeIf { it != all }
}

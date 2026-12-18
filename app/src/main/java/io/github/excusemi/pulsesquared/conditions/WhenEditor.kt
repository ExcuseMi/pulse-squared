package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.Place
import java.time.DayOfWeek

/**
 * Facts kept as one key per value that the editor shows as one condition with a value choice: "Rain within [15|30|60]
 * min" is the three keys `js:weather/rain_within_<m>` of the official weather plugin. The stored keys stay as they
 * are; only the editor groups them.
 */
enum class FactFamily(val prefix: String) {
    RAIN("$WEATHER_PLUGIN/rain_within_"),
    COLD("$WEATHER_PLUGIN/colder_than_"),
    /** "js:weather/pollen_high" is any kind ([ANY]), "js:weather/pollen_high_<type>" one kind. */
    POLLEN("$WEATHER_PLUGIN/pollen_high"),
    CALENDAR("app:calendar/in_event:");

    companion object {
        const val ANY = "any"

        /** The family of fact [key] and its value ("30", "0", "birch", [ANY], a calendar id); null: a fact of its own. */
        fun of(key: String): Pair<FactFamily, String>? = when {
            key.startsWith(RAIN.prefix) -> RAIN to key.removePrefix(RAIN.prefix)
            key.startsWith(COLD.prefix) -> COLD to key.removePrefix(COLD.prefix)
            key == POLLEN.prefix -> POLLEN to ANY
            key.startsWith(POLLEN.prefix + "_") -> POLLEN to key.removePrefix(POLLEN.prefix + "_")
            key.startsWith(CALENDAR.prefix) -> CALENDAR to key.removePrefix(CALENDAR.prefix)
            else -> null
        }
    }
}

/** The official weather plugin's provider: its conditions group like the app's own (families, the Weather group). */
const val WEATHER_PLUGIN = "js:weather"

/**
 * The picker's groups, in their order. [COMMON]: the feature's presets (a pick replaces the conditions); [OTHER] is one
 * group per provider (Home Assistant, each plugin), by its name.
 */
enum class PickGroup { COMMON, TIME, YOU, PLACE, CALENDAR, WEATHER, OTHER }

/**
 * One thing the picker offers: a built-in condition ([kind]; the place is [ConditionKind.IN_AREA] and also stands for
 * away), a fact family with one fact per value ([family], [facts]), or a fact of its own ([facts] holds it).
 * [provider]: the group's name for [PickGroup.OTHER].
 */
data class PickEntry(
    val id: String,
    val group: PickGroup,
    val kind: ConditionKind? = null,
    val family: FactFamily? = null,
    val facts: List<FactRow> = emptyList(),
    val provider: String? = null,
    /** A preset of the feature ([PickGroup.COMMON]): its id. */
    val preset: String? = null,
    /** Day or night (sun) is offered as two entries, by day and at night: true for the night one. */
    val night: Boolean? = null,
    /** A yes/no condition offered as two entries ([WhenPicker.TWO_PICKS]): the mode this one adds. */
    val mode: Mode? = null,
) {
    /** The single fact of a fact of its own. */
    val fact: FactRow? get() = if (kind == null && family == null && preset == null) facts.firstOrNull() else null
}

/** What the "Add a condition" picker offers and what a picked entry adds. Pure. */
object WhenPicker {
    /** Groups with more entries than this start closed, with their count. */
    const val OPEN_MAX = io.github.excusemi.pulsesquared.ui.design.Picker.OPEN_MAX

    private val TIME_KINDS = listOf(ConditionKind.TIME, ConditionKind.DAYS, ConditionKind.FREE_DAY, ConditionKind.DARK, ConditionKind.NIGHT_WINDOW)
    private val YOU_KINDS = listOf(ConditionKind.ASLEEP, ConditionKind.DRIVING, ConditionKind.DND, ConditionKind.AFTER_WAKING, ConditionKind.NIGHT_READ,
        ConditionKind.STEP_GOAL, ConditionKind.HEART_RATE_HIGH, ConditionKind.SLEEP_LEFT)
    private const val PLACE = "place"

    /** Yes/no conditions offered as two picks ("Asleep", "Awake"), so the "not" is chosen with the condition. */
    val TWO_PICKS = listOf(ConditionKind.FREE_DAY, ConditionKind.ASLEEP, ConditionKind.DRIVING, ConditionKind.DND)

    fun kindId(k: ConditionKind) = "kind:" + k.name
    /** The two picks of a [TWO_PICKS] kind: "only when" is the kind's id, "not when" that with ":not". */
    fun modeId(k: ConditionKind, mode: Mode) = kindId(k) + if (mode == Mode.NOT_WHEN) ":not" else ""
    /** The by-day and at-night entries of day or night (sun). */
    fun darkId(night: Boolean) = kindId(ConditionKind.DARK) + if (night) ":night" else ":day"
    fun familyId(f: FactFamily) = "family:" + f.name
    fun factId(key: String) = "fact:$key"
    fun presetId(id: String) = "preset:$id"

    /** The entry a condition of a rule belongs to (its row's title and value choice). */
    fun entryId(c: Condition): String = when (c) {
        is Condition.InArea, is Condition.Away -> PLACE
        is Condition.Fact -> FactFamily.of(c.key)?.let { familyId(it.first) } ?: factId(c.key)
        else -> kindId(c.kind)
    }

    /** The group of a fact by its key and provider: the weather plugin's and the tide's facts under Weather, others by provider. */
    fun groupOf(key: String): PickGroup = when {
        key.startsWith("app:calendar/") -> PickGroup.CALENDAR
        key.startsWith("$WEATHER_PLUGIN/") || key.startsWith("app:tide/") -> PickGroup.WEATHER
        else -> PickGroup.OTHER
    }

    /**
     * What [feature] may add to [rule]: the built-in conditions it allows, then the facts (families as one entry). A
     * condition that holds one value (asleep, the days) and is already in the rule is not offered again.
     */
    fun entries(feature: WhenFeature, facts: List<FactRow>, rule: Rule): List<PickEntry> = entries(feature.allowed, WhenPresets.of(feature), facts, rule)

    /** [entries] for a set of allowed kinds and presets (a value rule has no presets). [rule]: the group being added to. */
    fun entries(allowed: Set<ConditionKind>, presets: List<WhenPreset>, facts: List<FactRow>, rule: Rule): List<PickEntry> {
        val used = rule.conditions.map(::entryId).toSet()
        val out = presets.map { PickEntry(presetId(it.id), PickGroup.COMMON, preset = it.id) }.toMutableList()
        fun kinds(group: PickGroup, ks: List<ConditionKind>) = ks.filter { it in allowed && kindId(it) !in used }.forEach {
            // Day or night (sun): by day and at night as two picks, so the value is chosen with the condition.
            if (it == ConditionKind.DARK) listOf(false, true).forEach { n -> out += PickEntry(darkId(n), group, kind = it, night = n) }
            // A yes/no condition: both ways as picks; one in the rule hides both.
            else if (it in TWO_PICKS) listOf(Mode.ONLY_WHEN, Mode.NOT_WHEN).forEach { m -> out += PickEntry(modeId(it, m), group, kind = it, mode = m) }
            else out += PickEntry(kindId(it), group, kind = it)
        }
        kinds(PickGroup.TIME, TIME_KINDS)
        kinds(PickGroup.YOU, YOU_KINDS)
        if (ConditionKind.IN_AREA in allowed || ConditionKind.AWAY in allowed) out += PickEntry(PLACE, PickGroup.PLACE, kind = ConditionKind.IN_AREA)
        if (ConditionKind.TIDE_PORT in allowed && kindId(ConditionKind.TIDE_PORT) !in used) out += PickEntry(kindId(ConditionKind.TIDE_PORT), PickGroup.PLACE, kind = ConditionKind.TIDE_PORT)
        if (ConditionKind.PROVIDER_FACT in allowed) {
            val seen = mutableSetOf<String>()
            facts.forEach { row ->
                val fam = FactFamily.of(row.key)?.first
                val id = fam?.let(::familyId) ?: factId(row.key)
                if (!seen.add(id)) return@forEach
                if (fam == null && id in used) return@forEach
                val rows = if (fam == null) listOf(row) else facts.filter { FactFamily.of(it.key)?.first == fam }
                out += PickEntry(id, groupOf(row.key), family = fam, facts = rows, provider = row.provider)
            }
        }
        // In group order, each group's entries as listed.
        return out.sortedBy { it.group.ordinal }
    }

    /** The entries by group (an [PickGroup.OTHER] group per provider), in order. */
    fun groups(entries: List<PickEntry>): List<Pair<String, List<PickEntry>>> = entries.groupBy(::groupId).toList()

    fun groupId(e: PickEntry): String = if (e.group == PickGroup.OTHER) "other:" + e.provider.orEmpty() else e.group.name

    /**
     * The entries whose [texts] (name, group name, value names) contain every word of [query], case and accents aside.
     * A blank query keeps them all.
     */
    fun search(entries: List<PickEntry>, query: String, texts: (PickEntry) -> List<String>): List<PickEntry> =
        io.github.excusemi.pulsesquared.ui.design.Picker.search(entries, query, texts)

    /**
     * The condition a picked entry adds, with a sensible start: a free day, asleep, driving and Do Not Disturb as picked
     * (without a pick's mode: "not when" for a plain rule, "only when" for a case of value rules ([feature])); 09:00 to 17:00; weekdays; home
     * (or the first place, or away from all); a family's first value; day or night as picked (by day: not when dark).
     */
    fun make(e: PickEntry, places: List<Place>, feature: WhenFeature? = null): Condition? = if (e.preset != null) null else when (e.kind) {
        ConditionKind.TIME -> Condition.TimeWindow(9 * 60, 17 * 60)
        ConditionKind.DAYS -> Condition.Days(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY))
        ConditionKind.FREE_DAY -> Condition.FreeDay(e.mode ?: not(feature))
        ConditionKind.ASLEEP -> Condition.Asleep(e.mode ?: not(feature))
        ConditionKind.DRIVING -> Condition.Driving(e.mode ?: not(feature))
        ConditionKind.DND -> Condition.Dnd(e.mode ?: not(feature))
        ConditionKind.DARK -> Condition.Dark(if (e.night == false) Mode.NOT_WHEN else Mode.ONLY_WHEN)
        ConditionKind.IN_AREA, ConditionKind.AWAY -> placeChoices(places).first()
        ConditionKind.PROVIDER_FACT -> null
        ConditionKind.NIGHT_WINDOW -> Condition.NightWindow()
        ConditionKind.AFTER_WAKING -> Condition.AfterWaking(60)
        ConditionKind.STEP_GOAL -> Condition.StepGoal()
        ConditionKind.NIGHT_READ -> Condition.NightRead()
        ConditionKind.HEART_RATE_HIGH -> Condition.HeartRateHigh()
        ConditionKind.TIDE_PORT -> Condition.NearTidePort()
        ConditionKind.SLEEP_LEFT -> Condition.SleepLeft()
        null -> e.facts.firstOrNull()?.let { Condition.Fact(it.key) }
    }

    /** The start of a yes/no condition: "not when" for a plain rule, "only when" for a case of value rules. */
    private fun not(feature: WhenFeature?) = if (feature?.valueRules == true) Mode.ONLY_WHEN else Mode.NOT_WHEN

    /** The values of the place condition: home, each area, then away from all of them ("only when"). */
    fun placeChoices(places: List<Place>, mode: Mode = Mode.ONLY_WHEN): List<Condition> =
        places.sortedBy { if (it.id == PhonePlaces.HOME_ID) 0 else 1 }.map { Condition.InArea(it.id, mode) } + Condition.Away(mode)

    /** Whether [c] has a value to pick in its sheet (a place, times, minutes); one without has only its "not". */
    fun hasValue(c: Condition, f: WhenFeature): Boolean = when (c) {
        is Condition.TimeWindow, is Condition.Days, is Condition.InArea, is Condition.Away, is Condition.NightWindow,
        is Condition.AfterWaking, is Condition.SleepLeft, is Condition.HeartRateHigh -> true
        is Condition.Fact -> FactFamily.of(c.key) != null
        is Condition.Dark -> f == WhenFeature.AUTO_LIGHT
        else -> false
    }

    /** The Phone events source a condition of [k] needs (null: none). */
    fun source(k: ConditionKind?): PhoneSource? = when (k) {
        ConditionKind.ASLEEP -> PhoneSource.SLEEP
        ConditionKind.DRIVING -> PhoneSource.DRIVING
        ConditionKind.IN_AREA, ConditionKind.AWAY -> PhoneSource.HOME
        ConditionKind.DND -> PhoneSource.DND
        else -> null
    }
}

/** A condition with another mode. */
fun Condition.withMode(m: Mode): Condition = when (this) {
    is Condition.TimeWindow -> copy(mode = m)
    is Condition.Days -> copy(mode = m)
    is Condition.FreeDay -> copy(mode = m)
    is Condition.Asleep -> copy(mode = m)
    is Condition.Driving -> copy(mode = m)
    is Condition.InArea -> copy(mode = m)
    is Condition.Away -> copy(mode = m)
    is Condition.Dark -> copy(mode = m)
    is Condition.Dnd -> copy(mode = m)
    is Condition.Fact -> copy(mode = m)
    is Condition.NightWindow -> copy(mode = m)
    is Condition.AfterWaking -> copy(mode = m)
    is Condition.StepGoal -> copy(mode = m)
    is Condition.NightRead -> copy(mode = m)
    is Condition.HeartRateHigh -> copy(mode = m)
    is Condition.NearTidePort -> copy(mode = m)
    is Condition.SleepLeft -> copy(mode = m)
}

/** Rule changes by group: group 0 is [Rule.conditions], group n is the n-th alternative ("Or when"). Pure. */
object RuleGroups {
    fun group(r: Rule, g: Int): List<Condition> = r.groups.getOrElse(g) { emptyList() }

    /** [r] with group [g] now [list]; an emptied alternative goes, an emptied first group takes the next one's place. */
    fun set(r: Rule, g: Int, list: List<Condition>): Rule {
        val groups = r.groups.toMutableList()
        if (g >= groups.size) groups += list else groups[g] = list
        val kept = groups.filterIndexed { i, it -> i == 0 || it.isNotEmpty() }.toMutableList()
        if (kept[0].isEmpty() && kept.size > 1) kept.removeAt(0)
        return r.copy(conditions = kept[0], or = kept.drop(1))
    }

    fun add(r: Rule, g: Int, c: Condition): Rule = set(r, g, group(r, g) + c)
    fun remove(r: Rule, g: Int, i: Int): Rule = set(r, g, group(r, g).filterIndexed { j, _ -> j != i })
    fun replace(r: Rule, g: Int, i: Int, c: Condition): Rule = set(r, g, group(r, g).mapIndexed { j, old -> if (j == i) c else old })

    /** A new alternative with [c]: "Or when". */
    fun alternative(r: Rule, c: Condition): Rule = if (r.empty) r.copy(conditions = listOf(c)) else r.copy(or = r.groups.drop(1) + listOf(listOf(c)))

    /** Same groups, each in any order. */
    fun same(a: Rule, b: Rule): Boolean = a.base == b.base && a.groups.size == b.groups.size &&
        a.groups.zip(b.groups).all { (x, y) -> x.size == y.size && x.toSet() == y.toSet() }
}

/**
 * The editor's changes of a choice. Pure. The rows are the conditions of the rule in force (a preset's or the custom
 * one): a change makes the choice Custom, or the preset whose conditions are the same. [g]: the group (0 the first,
 * then the alternatives, "Or when").
 */
object WhenEdit {
    /** The conditions the rows show. */
    fun rule(f: WhenFeature, c: WhenChoice): Rule = c.rule(f) ?: c.custom

    /** [c] with its rule now [r]: the preset with the same conditions (in any order), else Custom. */
    fun with(f: WhenFeature, c: WhenChoice, r: Rule): WhenChoice {
        val same = WhenPresets.of(f).firstOrNull { RuleGroups.same(it.rule, r) }
        return if (same != null) c.copy(preset = same.id) else c.copy(preset = null, custom = r)
    }

    fun preset(c: WhenChoice, id: String): WhenChoice = c.copy(preset = id)

    fun add(f: WhenFeature, c: WhenChoice, cond: Condition, g: Int = 0): WhenChoice = with(f, c, RuleGroups.add(rule(f, c), g, cond))

    /** "Or when": a new alternative group with [cond]. */
    fun or(f: WhenFeature, c: WhenChoice, cond: Condition): WhenChoice = with(f, c, RuleGroups.alternative(rule(f, c), cond))

    fun remove(f: WhenFeature, c: WhenChoice, i: Int, g: Int = 0): WhenChoice = with(f, c, RuleGroups.remove(rule(f, c), g, i))

    fun replace(f: WhenFeature, c: WhenChoice, i: Int, cond: Condition, g: Int = 0): WhenChoice = with(f, c, RuleGroups.replace(rule(f, c), g, i, cond))

    fun mode(f: WhenFeature, c: WhenChoice, i: Int, m: Mode, g: Int = 0): WhenChoice =
        RuleGroups.group(rule(f, c), g).getOrNull(i)?.let { replace(f, c, i, it.withMode(m), g) } ?: c
}

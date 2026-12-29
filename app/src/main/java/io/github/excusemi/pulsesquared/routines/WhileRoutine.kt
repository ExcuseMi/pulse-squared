package io.github.excusemi.pulsesquared.routines

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.ValueRulesCodec
import io.github.excusemi.pulsesquared.watch.WatchStore

/*
 * Watch settings in routines: a "While" routine keeps a fixed group of watch
 * settings a certain way. Its cases are ordered, the first that is met wins, else its Otherwise; nothing goes back by
 * itself. Pure, Android-free: the runner ([WhileRunner]) and the pages read and keep these.
 */

/** A setting's value as kept in a routine: the catalog value as text ("on", "long", "8000"), or [LEAVE]. Pure. */
object SettingValue {
    /** "Leave as it is": only in Otherwise, the setting is not written. */
    const val LEAVE = "~leave"

    /** A catalog value as kept: a switch as "on" or "off", a number whole, any other as its text. */
    fun encode(v: Any?): String = when (v) {
        null -> ""
        is Boolean -> if (v) "on" else "off"
        is Number -> v.toInt().toString()
        else -> v.toString()
    }

    /** The catalog value of [raw] for [s] (what the catalog writes); null when it is none of its values. */
    fun decode(s: CatalogSetting, raw: String): Any? {
        if (raw.isEmpty() || raw == LEAVE) return null
        return when (val c = s.control) {
            Control.Switch -> when (raw.lowercase()) { "on", "true" -> true; "off", "false" -> false; else -> null }
            is Control.Choice -> c.values.firstOrNull { it.toString().equals(raw, ignoreCase = true) }
            is Control.Stepper -> raw.toIntOrNull()?.takeIf { it in c.range }
            is Control.Slider -> raw.toIntOrNull()?.takeIf { it in c.range }
            is Control.Number -> raw.toIntOrNull()?.takeIf { it in c.range }
            Control.Time, Control.Date -> raw
            is Control.Text -> raw.takeIf { c.problem(it) == null }
        }
    }

    /**
     * Why [raw] is not a value of [s], in English for the log ("not between 2 and 20"); null when it is one (or nothing
     * is kept). A routine kept before a setting's values narrowed can hold one.
     */
    fun problem(s: CatalogSetting, raw: String): String? {
        if (raw.isEmpty() || raw == LEAVE || decode(s, raw) != null) return null
        val range = when (val c = s.control) {
            is Control.Choice -> c.numbers
            is Control.Stepper -> c.range
            is Control.Slider -> c.range
            is Control.Number -> c.range
            else -> null
        }
        return if (range != null && raw.toIntOrNull() != null) "not between ${range.first} and ${range.last}" else "not one of its values"
    }

    /**
     * The value a row shows for [s] while none is kept, kept as it is shown: off, the first choice, the lowest number,
     * midnight. Never a value shown that is not kept.
     */
    fun fallback(s: CatalogSetting): String = when (val c = s.control) {
        Control.Switch -> "off"
        is Control.Choice -> c.values.firstOrNull()?.let(::encode).orEmpty()
        is Control.Stepper -> c.range.first.toString()
        is Control.Slider -> c.range.first.toString()
        is Control.Number -> c.range.first.toString()
        Control.Time -> "00:00"
        Control.Date, is Control.Text -> ""
    }

    /** The setting's name in the App log: "auto_light" for the classic twin too. */
    fun logName(id: String) = id.removePrefix("classic_")

    /** "auto_light on, light_duration long" (a value left as it is: "power_saving left"). */
    fun group(values: Map<String, String>): String =
        values.entries.joinToString(", ") { (k, v) -> logName(k) + " " + (if (v == LEAVE) "left" else v.lowercase()) }
}

/**
 * A While routine of one watch: [sets] the catalog ids it keeps, [cases] each a full set of values (one per setting)
 * with its conditions, first met wins, and the Otherwise (a value or [SettingValue.LEAVE] per setting). [onlyWorn]:
 * nothing is written while the watch was not worn lately (where the watch tells).
 */
data class WhileRoutine(
    val id: String,
    val name: String,
    val sets: List<String>,
    val cases: ValueRules<Map<String, String>>,
    val on: Boolean = false,
    val onlyWorn: Boolean = true,
) {
    /** The values of [case] (-1: Otherwise), one per setting; a setting it lacks is left as it is. */
    fun values(case: Int): Map<String, String> {
        val v = if (case < 0) cases.otherwise else cases.rules.getOrNull(case)?.value.orEmpty()
        return sets.associateWith { v[it] ?: SettingValue.LEAVE }
    }

    /**
     * The cases without a condition yet: passed over until they have one (a new case never changes the watch before
     * its condition is picked). "Always" is Otherwise.
     */
    val waiting: Set<Int> get() = cases.rules.indices.filter { cases.rules[it].rule.empty }.toSet()

    /** A condition of one of its cases reads the sun: it needs the phone's place. */
    val needsPlace: Boolean get() = cases.rules.any { r -> r.rule.all.any { it is Condition.Dark } }

    companion object {
        /** The routine made from auto light ([LightMigration]) and by the light templates. */
        const val LIGHT = "light"
        /** The routine of the automatic watch face (step 4 of the design). */
        const val FACE = "face"
        val ID = Regex("[a-z0-9_-]{1,40}")
    }
}

/**
 * What a routine last did on its watch: the case it last went by (-1: Otherwise), that case's conditions as kept
 * ([WhileResolver.caseKey]: a case moved or added above it is the same case), and the values it set or found set.
 */
data class WhileState(val case: Int? = null, val written: Map<String, String> = emptyMap(), val at: Long = 0, val line: String = "", val rule: String? = null,
    /** What [line] says, for the page to say it in the person's language; null in a state kept before (then [line]). */
    val said: WhileSaid? = null)

/** What a routine last did, as data: the case's values and the conditions that held (none: Otherwise or always). */
data class WhileSaid(val values: Map<String, String>, val held: List<Condition> = emptyList()) {
    companion object {
        fun of(r: WhileRoutine, p: io.github.excusemi.pulsesquared.conditions.Pick<Map<String, String>>) = WhileSaid(r.values(p.index), p.held)
    }
}

/** The While routines as kept, per watch: `while.list` (JSON), `while.state` (each routine's [WhileState]). */
class WhileStore(private val watches: WatchStore) {
    fun all(watch: String): List<WhileRoutine> = decode(runCatching { watches.get(watch, LIST)?.value }.getOrNull())

    fun get(watch: String, id: String): WhileRoutine? = all(watch).firstOrNull { it.id == id }

    fun save(watch: String, list: List<WhileRoutine>) = watches.put(watch, LIST, encode(list))

    /** Adds or replaces [r] (by id), in its place. */
    fun put(watch: String, r: WhileRoutine) {
        val list = all(watch)
        save(watch, if (list.any { it.id == r.id }) list.map { if (it.id == r.id) r else it } else list + r)
    }

    fun remove(watch: String, id: String) {
        save(watch, all(watch).filter { it.id != id })
        saveStates(watch, states(watch) - id)
    }

    /** A new id: "w1", "w2", ... */
    fun newId(watch: String): String {
        val taken = all(watch).map { it.id }.toSet()
        return generateSequence(1) { it + 1 }.map { "w$it" }.first { it !in taken }
    }

    fun states(watch: String): Map<String, WhileState> = runCatching {
        val o = JsonParser.parseString(watches.get(watch, STATE)?.value ?: return emptyMap()).asJsonObject
        o.entrySet().associate { (k, v) ->
            val s = v.asJsonObject
            k to WhileState(
                s.get("case")?.takeIf { !it.isJsonNull }?.asInt,
                s.getAsJsonObject("written")?.entrySet()?.associate { (a, b) -> a to b.asString }.orEmpty(),
                s.get("at")?.asLong ?: 0, s.get("line")?.asString.orEmpty(),
                s.get("rule")?.takeIf { !it.isJsonNull }?.asString,
                s.getAsJsonObject("said")?.let { o ->
                    WhileSaid(o.getAsJsonObject("values")?.entrySet()?.associate { (a, b) -> a to b.asString }.orEmpty(),
                        io.github.excusemi.pulsesquared.conditions.RuleCodec.decode(o.get("held")?.asString)?.conditions.orEmpty())
                },
            )
        }
    }.getOrDefault(emptyMap())

    fun state(watch: String, id: String): WhileState = states(watch)[id] ?: WhileState()

    /** Keeps [s]; a check that changed nothing writes nothing (the store would see a new value: it keeps the time with it). */
    fun saveState(watch: String, id: String, s: WhileState) {
        val all = states(watch)
        if (all[id] != s) saveStates(watch, all + (id to s))
    }

    private fun saveStates(watch: String, all: Map<String, WhileState>) = watches.put(watch, STATE, JsonObject().apply {
        all.forEach { (id, s) ->
            add(id, JsonObject().apply {
                s.case?.let { addProperty("case", it) }
                add("written", JsonObject().apply { s.written.forEach { (k, v) -> addProperty(k, v) } })
                addProperty("at", s.at)
                addProperty("line", s.line)
                s.rule?.let { addProperty("rule", it) }
                s.said?.let { said -> add("said", JsonObject().apply {
                    add("values", JsonObject().apply { said.values.forEach { (k, v) -> addProperty(k, v) } })
                    addProperty("held", io.github.excusemi.pulsesquared.conditions.RuleCodec.encode(Rule(said.held)))
                }) }
            })
        }
    }.toString())

    /**
     * Whether [what] is set by its routine on [watch] ("moved"): its own runner does nothing there (the routine does
     * it, or nothing does while the routine is off).
     */
    fun movedAway(watch: String, what: String): Boolean = watches.get(watch, MOVED + what)?.value == MOVED_DONE

    companion object {
        const val LIST = "while.list"
        const val STATE = "while.state"
        const val MOVED = "while.moved."
        /** The mark of [movedAway]. */
        const val MOVED_DONE = "moved"

        private fun encodeValues(v: Map<String, String>) = JsonObject().apply { v.forEach { (k, x) -> addProperty(k, x) } }.toString()

        private fun decodeValues(s: String): Map<String, String>? = runCatching {
            JsonParser.parseString(s).asJsonObject.entrySet().associate { (k, v) -> k to v.asString }
        }.getOrNull()

        fun encode(list: List<WhileRoutine>): String = JsonArray().apply {
            list.forEach { r ->
                add(JsonObject().apply {
                    addProperty("id", r.id)
                    addProperty("name", r.name)
                    add("sets", JsonArray().apply { r.sets.forEach(::add) })
                    addProperty("cases", ValueRulesCodec.encode(r.cases, ::encodeValues))
                    addProperty("on", r.on)
                    addProperty("onlyWorn", r.onlyWorn)
                })
            }
        }.toString()

        /** The list kept as [encode]; a routine that does not read is left out, never the others. */
        fun decode(text: String?): List<WhileRoutine> {
            val arr = runCatching { JsonParser.parseString(text ?: return emptyList()).asJsonArray }.getOrNull() ?: return emptyList()
            return arr.mapNotNull { e ->
                runCatching {
                    val o = e.asJsonObject
                    val cases = ValueRulesCodec.decode(o.get("cases").asString, ::decodeValues) ?: return@runCatching null
                    WhileRoutine(o.get("id").asString, o.get("name")?.asString.orEmpty(), o.getAsJsonArray("sets").map { it.asString }, cases,
                        // Kept without its switch (hand-made, or written before it had one): off, as new things start.
                        o.get("on")?.asBoolean ?: false, o.get("onlyWorn")?.asBoolean ?: true)
                }.getOrNull()
            }.distinctBy { it.id }
        }
    }
}

/** The rules across routines: one owner per setting, and the hints of a routine's page. Pure. */
object WhileRules {
    /**
     * The settings of [r] the While runner writes itself: not the face and its item (the face's runner writes those,
     * at the face's facts), not those a "When" rule switches ([ruled], the hourly signal). Second: those left out for a rule.
     */
    fun runnerSets(r: WhileRoutine, ruled: Set<String>): Pair<List<String>, List<String>> {
        val rest = if (FaceRoutine.isFace(r)) r.sets - FaceRoutine.SETS.toSet() else r.sets
        return rest.partition { it !in ruled }
    }

    /** Per setting the routine that is on and sets it: the first in the list (a later one is off for it). */
    fun owners(all: List<WhileRoutine>): Map<String, WhileRoutine> {
        val out = LinkedHashMap<String, WhileRoutine>()
        all.filter { it.on }.forEach { r -> r.sets.forEach { s -> out.putIfAbsent(s, r) } }
        return out
    }

    /** The setting of [r] another routine that is on sets already, with that routine; null when none. */
    fun clash(r: WhileRoutine, all: List<WhileRoutine>): Pair<String, WhileRoutine>? = r.sets.firstNotNullOfOrNull { s ->
        all.firstOrNull { o -> o.id != r.id && o.on && s in o.sets }?.let { s to it }
    }

    /** The routine (other than [except]) that sets [setting], on or not; null when none. */
    fun ownerOf(setting: String, all: List<WhileRoutine>, except: String? = null): WhileRoutine? =
        all.firstOrNull { it.id != except && setting in it.sets && it.on } ?: all.firstOrNull { it.id != except && setting in it.sets }

    /**
     * Cases that never win: per case, the earlier case that is met whenever it is (the same conditions). A case
     * without a condition yet is passed over ([WhileRoutine.waiting]): it hides nothing and is not hidden.
     */
    fun neverWins(r: WhileRoutine): Map<Int, Int> {
        val out = LinkedHashMap<Int, Int>()
        r.cases.rules.forEachIndexed { i, c ->
            if (c.rule.empty) return@forEachIndexed
            (0 until i).firstOrNull { j -> !r.cases.rules[j].rule.empty && sameRule(r.cases.rules[j].rule, c.rule) }?.let { out[i] = it }
        }
        return out
    }

    /** The cases whose values are those of Otherwise: nothing would change. */
    fun sameAsOtherwise(r: WhileRoutine): List<Int> = r.cases.rules.indices.filter { i -> r.values(i) == r.values(-1) }

    private fun sameRule(a: Rule, b: Rule) = a.groups.map { it.toSet() }.toSet() == b.groups.map { it.toSet() }.toSet()

    /**
     * A new case on top or at the end: one value per setting, from [seed] (the watch's values now), else Otherwise's,
     * else the value its row shows ([SettingValue.fallback]). No condition yet: it waits for one.
     */
    fun newCase(r: WhileRoutine, seed: Map<String, String>, switches: Set<String>): ValueRule<Map<String, String>> =
        ValueRule(r.sets.associateWith { s ->
            val v = seed[s]?.takeIf { it.isNotEmpty() } ?: r.cases.otherwise[s]?.takeIf { it != SettingValue.LEAVE && it.isNotEmpty() }
                ?: io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(s)?.let(SettingValue::fallback).orEmpty()
            // A switch starts as the opposite of the watch's value: a case that changes nothing is no case.
            if (s in switches) (if (v == "on") "off" else "on") else v
        })
}

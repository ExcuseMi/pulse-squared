package io.github.excusemi.pulsesquared.conditions

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * "<value> only when <rule>": the rule may have alternatives ("Or when"); no conditions: always. [name]: the person's
 * own name for it (a While routine's case), null for the name made from its conditions.
 */
data class ValueRule<T>(val value: T, val rule: Rule = Rule(emptyList()), val name: String? = null)

/**
 * Anything that picks one value over time: an ordered list of rules, the first that holds wins, else [otherwise].
 * The automatic watch face, the heart rate sensor, auto light, the watch's notification sound; the step reminder and
 * the hourly signal show their rule this way too.
 */
data class ValueRules<T>(val rules: List<ValueRule<T>>, val otherwise: T) {
    fun move(i: Int, by: Int): ValueRules<T> {
        val j = i + by
        if (i !in rules.indices || j !in rules.indices) return this
        val list = rules.toMutableList()
        list[i] = rules[j].also { list[j] = rules[i] }
        return copy(rules = list)
    }

    fun set(i: Int, r: ValueRule<T>) = copy(rules = rules.mapIndexed { j, old -> if (j == i) r else old })
    fun remove(i: Int) = copy(rules = rules.filterIndexed { j, _ -> j != i })
    fun add(r: ValueRule<T>) = copy(rules = rules + r)
}

/**
 * The value now: [index] the rule that holds (-1: [ValueRules.otherwise]), [held] its group that holds (empty for
 * otherwise or a rule without conditions), and per rule above it why it did not ([passed]).
 */
data class Pick<T>(val value: T, val index: Int, val held: List<Condition> = emptyList(), val passed: List<Passed> = emptyList()) {
    val otherwise: Boolean get() = index < 0
}

/** Why a rule above the winner did not win: its conditions not met, a fact not known, or its value not usable now. */
data class Passed(val index: Int, val why: Why, val parts: List<Condition> = emptyList()) {
    enum class Why { NOT_MET, UNKNOWN, UNUSABLE }
}

/** The pick and its log text. Pure. */
object ValueRulesEval {
    /**
     * The first rule of [r] that holds at [s] (a rule holds when one of its groups has every condition met; a fact not
     * known counts as not holding, never as false). A value that [usable] refuses now is passed over (a heart rate face
     * while the watch does not measure all day); an unusable otherwise gives [fallback] when there is one.
     */
    fun <T> pick(r: ValueRules<T>, s: ConditionsSnapshot, usable: (T) -> Boolean = { true }, fallback: T? = null, skip: Set<Int> = emptySet()): Pick<T> {
        val passed = ArrayList<Passed>()
        r.rules.forEachIndexed { i, vr ->
            // A rule its feature sets aside now ([skip]): as a value that cannot be used.
            if (i in skip) { passed += Passed(i, Passed.Why.UNUSABLE); return@forEachIndexed }
            val groups = vr.rule.groups.filter { it.isNotEmpty() }
            val met = if (groups.isEmpty()) emptyList<Condition>() else groups.map { When.group(it, s) }.firstOrNull { it.value }?.reason?.parts
            if (met == null) {
                val evals = groups.map { When.group(it, s) }
                val unknown = evals.firstOrNull { it.reason.kind == ReasonKind.UNKNOWN }
                passed += if (unknown != null) Passed(i, Passed.Why.UNKNOWN, unknown.reason.parts) else Passed(i, Passed.Why.NOT_MET, evals.first().reason.parts)
                return@forEachIndexed
            }
            if (!usable(vr.value)) { passed += Passed(i, Passed.Why.UNUSABLE); return@forEachIndexed }
            return Pick(vr.value, i, met, passed)
        }
        val v = if (!usable(r.otherwise) && fallback != null) fallback else r.otherwise
        return Pick(v, -1, emptyList(), passed)
    }

    /**
     * The App log text of a pick: "rule 3 (night) holds: 00:00 to 05:00" or "otherwise (day face), no rule holds";
     * the rules passed over with why, so a value that did not come can be explained.
     */
    fun <T> logText(p: Pick<T>, name: (T) -> String, r: ValueRules<T>): String {
        val head = if (p.otherwise) "otherwise ${name(p.value)}, no rule holds"
        else "rule ${p.index + 1} (${name(p.value)}) holds: " + (if (p.held.isEmpty()) "always" else WhenRunner.describe(Rule(p.held)))
        val passed = p.passed.joinToString("; ") { q ->
            val v = r.rules.getOrNull(q.index)?.value?.let(name) ?: "?"
            "rule ${q.index + 1} ($v) " + when (q.why) {
                Passed.Why.NOT_MET -> "not: " + Reason(ReasonKind.NOT_MET, q.parts).logText(false).removePrefix("off: ")
                Passed.Why.UNKNOWN -> "not known: " + q.parts.joinToString(", ") { (it as? Condition.Fact)?.key ?: it.kind.name.lowercase() }
                Passed.Why.UNUSABLE -> "cannot be shown now"
            }
        }
        return if (passed.isEmpty()) head else "$head ($passed)"
    }

    /** The whole set of rules in one log line: "1. time only: driving; 2. ...; otherwise steps". */
    fun <T> describe(r: ValueRules<T>, name: (T) -> String): String =
        (r.rules.mapIndexed { i, vr -> "${i + 1}. ${vr.name?.let { "\"$it\" " }.orEmpty()}${name(vr.value)}: ${WhenRunner.describe(vr.rule).replace("no conditions", "always")}" } +
            "otherwise ${name(r.otherwise)}").joinToString("; ")

    /** The next moment a clock condition of any rule may change (a time window's edge, midnight for days). */
    fun <T> nextEdge(r: ValueRules<T>, now: java.time.LocalDateTime, nightSpans: List<io.github.excusemi.pulsesquared.utils.NightGuard.Span>? = null): java.time.LocalDateTime? =
        r.rules.mapNotNull { RuleRunner.nextEdge(it.rule, now, nightSpans) }.minOrNull()
}

/**
 * Value rules as kept: JSON, each value by the feature's own [enc]/[dec]. An unknown value drops its rule (logged once).
 * Pure apart from [log].
 */
object ValueRulesCodec {
    /** Where a dropped rule or a kept text that did not read is told: the App log (a test sets its own). */
    @Volatile var log: (String) -> Unit = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }

    /** The key a kept text that did not read is set aside under ([read]). */
    const val BACKUP = ".unread"

    private val told = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun once(line: String) { if (told.add(line)) log(line) }

    /**
     * The rules kept under [key] in [kv]; null when none are kept (they may be made from the settings of before). A
     * kept text that does not read gives null too but is never to be rebuilt over: it is set aside under [key]+[BACKUP]
     * and logged once; [kept] tells the two apart.
     */
    fun <T : Any> read(kv: io.github.excusemi.pulsesquared.watch.KeyValueStore, key: String, dec: (String) -> T?): ValueRules<T>? {
        val text = kv.get(key) ?: return null
        decode(text, dec)?.let { return it }
        if (kv.get(key + BACKUP) != text) {
            runCatching { kv.put(key + BACKUP, text) }
            log("Value rules: $key did not read, kept as it is (and as $key$BACKUP), the rules of before are used: $text")
        }
        return null
    }

    /** Whether rules are kept under [key] (read or not): then they are never made again from the settings of before. */
    fun kept(kv: io.github.excusemi.pulsesquared.watch.KeyValueStore, key: String): Boolean = kv.get(key) != null

    fun <T> encode(r: ValueRules<T>, enc: (T) -> String): String = JsonObject().apply {
        add("rules", JsonArray().apply {
            r.rules.forEach { vr -> add(JsonObject().apply { addProperty("value", enc(vr.value)); addProperty("rule", RuleCodec.encode(vr.rule)); vr.name?.let { addProperty("name", it) } }) }
        })
        addProperty("otherwise", enc(r.otherwise))
    }.toString()

    fun <T : Any> decode(text: String?, dec: (String) -> T?): ValueRules<T>? = runCatching {
        val o = JsonParser.parseString(text ?: return null).asJsonObject
        val otherwise = dec(o.get("otherwise").asString) ?: return null
        val rules = o.getAsJsonArray("rules")?.mapNotNull { e ->
            runCatching {
                val r = e.asJsonObject
                val raw = r.get("value").asString
                val v = dec(raw) ?: run {
                    once("Value rules: a rule with the unknown value \"$raw\" left out (${r.get("rule")?.asString.orEmpty()})")
                    return@runCatching null
                }
                ValueRule(v, RuleCodec.decode(r.get("rule")?.asString) ?: Rule(emptyList()),
                    r.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() })
            }.getOrNull()
        }.orEmpty()
        ValueRules(rules, otherwise)
    }.getOrNull()
}

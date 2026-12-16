package io.github.excusemi.pulsesquared.conditions

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.DayOfWeek

/** A rule as kept: JSON of its base and conditions. Pure. An unknown condition is dropped, never guessed. */
object RuleCodec {
    fun encode(r: Rule): String = JsonObject().apply {
        addProperty("base", r.base)
        add("conditions", JsonArray().apply { r.conditions.forEach { add(condition(it)) } })
        // Alternatives only when there are some: a rule of one group is kept exactly as before.
        val alternatives = r.or.filter { it.isNotEmpty() }
        if (alternatives.isNotEmpty()) add("or", JsonArray().apply {
            alternatives.forEach { g -> add(JsonArray().apply { g.forEach { add(condition(it)) } }) }
        })
    }.toString()

    private fun condition(c: Condition) = JsonObject().apply {
        addProperty("kind", c.kind.name)
        addProperty("mode", c.mode.name)
        when (c) {
            is Condition.TimeWindow -> { addProperty("start", c.startMinute); addProperty("end", c.endMinute) }
            is Condition.Days -> add("days", JsonArray().apply { c.days.sorted().forEach { add(it.name) } })
            is Condition.InArea -> addProperty("id", c.id)
            is Condition.Fact -> addProperty("key", c.key)
            // Kept only when set: a dark condition of before reads the same.
            is Condition.Dark -> if (c.offsetMin != 0) addProperty("offset", c.offsetMin)
            is Condition.NightWindow -> { addProperty("before", c.beforeMin); addProperty("after", c.afterMin) }
            is Condition.AfterWaking -> addProperty("minutes", c.minutes)
            // The recent reading only when set: a condition of before reads the same.
            is Condition.HeartRateHigh -> { addProperty("high", c.high); addProperty("back", c.back); if (c.recentMin > 0) addProperty("recent", c.recentMin) }
            is Condition.SleepLeft -> addProperty("minutes", c.minutes)
            else -> Unit
        }
    }

    fun decode(text: String?): Rule? = runCatching {
        val o = JsonParser.parseString(text ?: return null).asJsonObject
        fun list(a: JsonArray?) = a?.mapNotNull { e -> runCatching { condition(e.asJsonObject) }.getOrNull() }.orEmpty()
        val or = o.getAsJsonArray("or")?.mapNotNull { g -> runCatching { list(g.asJsonArray) }.getOrNull()?.takeIf { it.isNotEmpty() } }.orEmpty()
        Rule(list(o.getAsJsonArray("conditions")), o.get("base")?.asBoolean ?: true, or)
    }.getOrNull()

    private fun condition(o: JsonObject): Condition? {
        val mode = Mode.valueOf(o.get("mode").asString)
        return when (ConditionKind.valueOf(o.get("kind").asString)) {
            ConditionKind.TIME -> Condition.TimeWindow(o.get("start").asInt, o.get("end").asInt, mode)
            ConditionKind.DAYS -> Condition.Days(o.getAsJsonArray("days").map { DayOfWeek.valueOf(it.asString) }.toSet(), mode)
            ConditionKind.FREE_DAY -> Condition.FreeDay(mode)
            ConditionKind.ASLEEP -> Condition.Asleep(mode)
            ConditionKind.DRIVING -> Condition.Driving(mode)
            ConditionKind.IN_AREA -> Condition.InArea(o.get("id").asString, mode)
            ConditionKind.AWAY -> Condition.Away(mode)
            ConditionKind.DARK -> Condition.Dark(mode, o.get("offset")?.asInt ?: 0)
            ConditionKind.DND -> Condition.Dnd(mode)
            ConditionKind.PROVIDER_FACT -> o.get("key")?.asString?.takeIf { it.isNotBlank() }?.let { Condition.Fact(it, mode) }
            ConditionKind.NIGHT_WINDOW -> Condition.NightWindow(o.get("before")?.asInt ?: 0, o.get("after")?.asInt ?: 0, mode)
            ConditionKind.AFTER_WAKING -> Condition.AfterWaking(o.get("minutes")?.asInt ?: 60, mode)
            ConditionKind.STEP_GOAL -> Condition.StepGoal(mode)
            ConditionKind.NIGHT_READ -> Condition.NightRead(mode)
            ConditionKind.HEART_RATE_HIGH -> Condition.HeartRateHigh(o.get("high")?.asInt ?: 120, o.get("back")?.asInt ?: 105, mode, (o.get("recent")?.asInt ?: 0).coerceAtLeast(0))
            ConditionKind.TIDE_PORT -> Condition.NearTidePort(mode)
            ConditionKind.SLEEP_LEFT -> Condition.SleepLeft(o.get("minutes")?.asInt ?: io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.DEFAULT_MINUTES, mode)
        }
    }
}

/**
 * The person's choice for one feature of one watch: whether the rule runs, and which: a preset ([preset], its id)
 * or their own ([custom], with [preset] null).
 */
data class WhenChoice(val on: Boolean = false, val preset: String? = null, val custom: Rule = Rule(emptyList())) {
    /** The rule in force; a preset id that no longer exists gives none. */
    fun rule(feature: WhenFeature): Rule? =
        if (preset != null) WhenPresets.of(feature).firstOrNull { it.id == preset }?.rule else custom

    companion object {
        /** A new choice: the feature's first preset. */
        fun first(feature: WhenFeature) = WhenChoice(preset = WhenPresets.of(feature).firstOrNull()?.id)
    }
}

/** The person changed the setting while the rule ran: [value] holds until the rule's own value ([ruleValue]) changes. */
data class ManualHold(val value: Boolean, val ruleValue: Boolean, val at: Long)

/**
 * A rule's state on one watch. [value]: what the watch should hold now (the rule's last switch, or the person's
 * change while it holds); [evaluated]: the rule's value at the last check, with its [reason] (the log text);
 * [waitUntil]: a switch waiting for the minimum dwell.
 */
data class RuleState(
    val value: Boolean? = null,
    val switchedAt: Long? = null,
    val hold: ManualHold? = null,
    val evaluated: Boolean? = null,
    val reason: String? = null,
    val waitUntil: Long? = null,
    /** [reason] for the screens: its kind and its conditions ([RuleCodec]); null before a check that kept them. */
    val reasonKind: ReasonKind? = null,
    val reasonParts: String? = null,
) {
    /** The reason of the last check as the screens word it; null when none was kept. */
    fun why(): Reason? = reasonKind?.let { k -> Reason(k, RuleCodec.decode(reasonParts)?.conditions.orEmpty()) }
}

/** One check: the new state, the value to write (null: nothing) and the log line (null: nothing new to say). */
data class RuleStep(val state: RuleState, val write: Boolean? = null, val log: String? = null)

/** Who sets a feature's watch setting: its rule, a JS plugin that may write it, or the person alone. */
enum class Owner { RULE, PLUGIN, MANUAL }

/** The rule's decisions, apart from Android. Pure. */
object RuleRunner {
    /**
     * Checks [rule] at [s] against [st]: a manual change holds while the rule's value stays the one it had then; the
     * first change of that value ends the hold. A switch sooner than the minimum dwell after the last one waits.
     */
    fun step(rule: Rule, s: ConditionsSnapshot, st: RuleState, now: Long, minDwellMs: Long = When.MIN_DWELL_MS): RuleStep =
        step(When.evaluate(rule, s), st, now, minDwellMs)

    /** [step] of a value already found ([e]): the step reminder's value rules ([StepReminderRules.evaluation]). */
    fun step(e: Evaluation, st: RuleState, now: Long, minDwellMs: Long = When.MIN_DWELL_MS): RuleStep {
        val why = e.reason.logText(e.value)
        var cur = st.copy(evaluated = e.value, reason = why, reasonKind = e.reason.kind, reasonParts = RuleCodec.encode(Rule(e.reason.parts)))
        val said = mutableListOf<String>()
        val hold = st.hold
        if (hold != null) {
            if (e.value == hold.ruleValue) return RuleStep(cur)
            cur = cur.copy(hold = null)
            said += "your change (${word(hold.value)}) held until the rule changed"
        }
        return when (val d = When.dwell(cur.switchedAt, cur.value ?: !e.value, e.value, now, minDwellMs)) {
            When.Dwell.Same -> RuleStep(cur.copy(waitUntil = null), null, said.takeIf { it.isNotEmpty() }?.let { (it + "stays ${word(e.value)}, $why").joinToString("; ") })
            is When.Dwell.Hold -> {
                val first = st.waitUntil != d.until
                RuleStep(cur.copy(waitUntil = d.until), null,
                    if (first) (said + "$why, waits ${minutes(d.until - now)} min for the minimum dwell").joinToString("; ") else null)
            }
            When.Dwell.Switch -> RuleStep(cur.copy(value = e.value, switchedAt = now, waitUntil = null), e.value, (said + why).joinToString("; "))
        }
    }

    /**
     * A change of the watch setting to [v] that the rule did not make: the hold it starts, or null when it is none.
     * Not a manual change: the rule has not set anything yet, [v] is what it wants, or its own value is still
     * [waiting] for the watch (the watch's old value seen before the waiting change reaches it).
     */
    fun manual(st: RuleState, v: Boolean, waiting: Boolean?, now: Long): RuleState? {
        val wanted = st.value ?: return null
        if (v == wanted) return null
        if (waiting != null && waiting == wanted) return null
        return st.copy(value = v, switchedAt = now, hold = ManualHold(v, st.evaluated ?: wanted, now), waitUntil = null)
    }

    /**
     * The state after a switch the watch did not take ([step]'s [after], [before] the state before the check): the
     * rule's view is kept, the switch is not, so the next check writes it again.
     */
    fun notWritten(after: RuleState, before: RuleState): RuleState = after.copy(value = before.value, switchedAt = before.switchedAt)

    /** Who sets the setting: the rule while it is on, else a JS plugin that may write it ([writers]), else the person. */
    fun owner(ruleOn: Boolean, writers: List<String>): Owner = when {
        ruleOn -> Owner.RULE
        writers.isNotEmpty() -> Owner.PLUGIN
        else -> Owner.MANUAL
    }

    /** A plugin's write is refused only while the rule owns the setting. */
    fun refusesPlugin(owner: Owner): Boolean = owner == Owner.RULE

    /** The next moment after [now] at which a clock condition of [rule] may change: a window's edge, or midnight for days. */
    fun nextEdge(rule: Rule, now: java.time.LocalDateTime, nightSpans: List<io.github.excusemi.pulsesquared.utils.NightGuard.Span>? = null): java.time.LocalDateTime? {
        val dayMin = 24 * 60
        val minutes = rule.all.flatMap { c ->
            when (c) {
                is Condition.TimeWindow -> listOf(c.startMinute, c.endMinute)
                is Condition.Days -> listOf(0)
                // The night window ([nightSpans]) with its minutes before and after: its start, its end (the minute after
                // its last), and those moved by the condition's minutes.
                is Condition.NightWindow -> nightSpans.orEmpty().flatMap { s ->
                    listOf(s.start, (s.end + 1) % dayMin, (s.start - c.beforeMin % dayMin + dayMin) % dayMin, (s.end + 1 + c.afterMin) % dayMin)
                }
                else -> emptyList()
            }
        }.distinct()
        val day = now.toLocalDate()
        return minutes.flatMap { m -> listOf(day.atStartOfDay().plusMinutes(m.toLong()), day.plusDays(1).atStartOfDay().plusMinutes(m.toLong())) }
            .filter { it.isAfter(now) }.minOrNull()
    }

    private fun word(v: Boolean) = if (v) "on" else "off"
    private fun minutes(ms: Long) = (ms + 59_999) / 60_000
}

/** The choice and the state of each feature's rule, per watch, in the watch store. */
class WhenStore(private val watches: WatchStore) {
    private val gson = Gson()

    /** The choice for [f] on [watch], off when none was made. [scope]: one of several rules of the feature on a watch. */
    fun choice(watch: String, f: WhenFeature, scope: String? = null): WhenChoice = saved(watch, f, scope) ?: WhenChoice()

    /** The choice kept for [f] (and [scope]), null when none was made. */
    fun saved(watch: String, f: WhenFeature, scope: String? = null): WhenChoice? {
        val o = watches.get(watch, name(f, scope))?.value?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() } ?: return null
        return WhenChoice(
            on = o.get("on")?.asBoolean ?: false,
            preset = o.get("preset")?.takeIf { !it.isJsonNull }?.asString,
            custom = RuleCodec.decode(o.get("custom")?.asString) ?: Rule(emptyList()),
        )
    }

    fun saveChoice(watch: String, f: WhenFeature, c: WhenChoice, scope: String? = null) = watches.put(watch, name(f, scope), JsonObject().apply {
        addProperty("on", c.on)
        addProperty("preset", c.preset)
        addProperty("custom", RuleCodec.encode(c.custom))
    }.toString())

    fun state(watch: String, f: WhenFeature): RuleState =
        watches.get(watch, name(f) + ".state")?.value?.let { runCatching { gson.fromJson(it, RuleState::class.java) }.getOrNull() } ?: RuleState()

    fun saveState(watch: String, f: WhenFeature, s: RuleState) = watches.put(watch, name(f) + ".state", gson.toJson(s))

    fun clearState(watch: String, f: WhenFeature) = watches.delete(watch, name(f) + ".state")

    /** Drops the choice of [f] and [scope] (what it was for is gone). */
    fun deleteChoice(watch: String, f: WhenFeature, scope: String) = watches.delete(watch, name(f, scope))

    /** The choice of [f] kept under [from] goes to [to] (what it is for got a new key); none kept: nothing changes. */
    fun moveChoice(watch: String, f: WhenFeature, from: String, to: String) {
        if (from == to) return
        val c = saved(watch, f, from) ?: return
        saveChoice(watch, f, c, to)
        deleteChoice(watch, f, from)
    }

    private fun name(f: WhenFeature, scope: String? = null) = "when." + f.name.lowercase() + (scope?.let { "@$it" } ?: "")
}

package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.ValueRulesEval
import io.github.excusemi.pulsesquared.conditions.WhenRunner

/** Why a routine does nothing now, before any case is looked at. */
enum class WhileGuard(val log: String) {
    NO_PERMISSION("no location permission, nothing is done"),
    NO_LOCATION("no location yet, nothing is done"),
    NOT_WORN("not worn lately, nothing is done"),
    NO_WATCH("no watch connected, checked again later"),
    NO_SETTING("this watch has none of its settings, nothing is done"),
    NO_CONDITION("none of its cases has a condition yet, nothing is done"),
}

/**
 * One check of a routine: the case that holds ([pick]), whether it changed since the last check, the values to write
 * now, the ones held by a change by hand, the ones left as they are, and the state to keep once the writes are done.
 */
data class WhileDecision(
    val pick: Pick<Map<String, String>>,
    val caseChanged: Boolean,
    val writes: Map<String, String>,
    /** Settings changed by hand (or by something else) since this case set them: they hold until the case changes. */
    val held: List<String>,
    val left: List<String>,
    /** The values of the case that are on the watch already or written now: what the routine last set. */
    val target: Map<String, String>,
    /** The case's key ([WhileResolver.caseKey]), kept so a case moved or added above it is the same case. */
    val key: String = "",
)

/**
 * What a While routine does at one check. Nothing goes back by itself: the case that holds (else Otherwise) gives the
 * values. A value is written when the case changed (or was never set, or the person changed the routine) and the
 * watch holds another; within the same case a value the watch holds differently from what the routine last set was
 * changed by hand and holds until the case changes. "Leave as it is" writes nothing. Pure.
 */
object WhileResolver {
    /**
     * [r] just made, with only cases that have no condition yet: nothing is done. Its Otherwise alone would undo what the
     * person sets by hand, before they said when the routine is to do anything.
     */
    fun unfinished(r: WhileRoutine): WhileGuard? =
        WhileGuard.NO_CONDITION.takeIf { r.cases.rules.isNotEmpty() && r.waiting.size == r.cases.rules.size }

    /** The case that holds at [s]; a case without a condition yet is passed over and not named ([WhileRoutine.waiting]). */
    fun pick(r: WhileRoutine, s: ConditionsSnapshot): Pick<Map<String, String>> {
        val skip = r.waiting
        val p = ValueRulesEval.pick(r.cases, s, skip = skip)
        return if (skip.isEmpty()) p else p.copy(passed = p.passed.filter { it.index !in skip })
    }

    /** What makes a case the same case: its conditions as kept ("otherwise" for Otherwise), not its place in the list. */
    fun caseKey(r: WhileRoutine, p: Pick<Map<String, String>>): String =
        if (p.otherwise) "otherwise" else r.cases.rules.getOrNull(p.index)?.rule?.let(io.github.excusemi.pulsesquared.conditions.RuleCodec::encode) ?: "case ${p.index}"

    /**
     * [held]: the watch's values now by catalog id (encoded; null: not read, then it is written when due);
     * [last]: the routine's state of the last check.
     */
    fun decide(r: WhileRoutine, pick: Pick<Map<String, String>>, held: Map<String, String?>, last: WhileState): WhileDecision {
        val key = caseKey(r, pick)
        // The same conditions are the same case wherever it moved (a state of before has only the place).
        val changed = if (last.rule != null) last.rule != key else last.case != pick.index
        val values = r.values(pick.index)
        val writes = LinkedHashMap<String, String>()
        val byHand = ArrayList<String>()
        val left = ArrayList<String>()
        val target = LinkedHashMap<String, String>()
        values.forEach { (k, v) ->
            if (v == SettingValue.LEAVE || v.isEmpty()) { left += k; return@forEach }
            target[k] = v
            val now = held[k]
            when {
                now != null && now.equals(v, ignoreCase = true) -> Unit
                // Set by this case before and changed since: a change by hand, it holds until the case changes.
                // (Not read: nothing is known of a change, and it was written.)
                !changed && last.written[k].equals(v, ignoreCase = true) -> if (now != null) byHand += k
                else -> writes[k] = v
            }
        }
        return WhileDecision(pick, changed, writes, byHand, left, target, key)
    }

    /** The longest a routine whose case stays and whose values are set goes without reading the watch, by day. */
    const val READ_EVERY_MS = 3_600_000L

    /**
     * Whether a check of [r] reads the watch's values. Not while nothing can come of it: the case [pick] is the one
     * of the last check ([last]) and each of its values was written then, or waits for the watch with that value
     * ([waiting]: the waiting changes, encoded by id). Such a check writes nothing whatever the watch holds; the read
     * only notices a change made by hand on the watch, so it comes once in [READ_EVERY_MS] ([lastReadMs]: the last
     * read, null for none in this process) and never in the quiet night ([quiet]). An older change of another value
     * that waits is looked at by day (it is dropped against what the watch holds, [staleWaiting]).
     * Field 0.1.520: the check after each health read read 0x13 and 0x42, 3 to 4 times an hour all night.
     */
    /** Under this the time of a routine's last read of [watch] is kept: each link ([link]: its number, null without one) has its own, so the first check on a new link reads (the watch may have been changed or reset while away). */
    fun readKey(watch: String, routine: String, link: Int?): String = "$watch/$routine/${link ?: "-"}"

    fun readsWatch(r: WhileRoutine, pick: Pick<Map<String, String>>, last: WhileState, waiting: Map<String, String>, quiet: Boolean, lastReadMs: Long?, nowMs: Long): Boolean {
        if (last.rule != caseKey(r, pick) || last.line.isBlank()) return true
        val target = r.values(pick.index).filterValues { it != SettingValue.LEAVE && it.isNotEmpty() }
        if (target.any { (k, v) -> !last.written[k].equals(v, ignoreCase = true) && !waiting[k].equals(v, ignoreCase = true) }) return true
        if (quiet) return false
        if (target.any { (k, v) -> waiting[k]?.equals(v, ignoreCase = true) == false }) return true
        return lastReadMs == null || nowMs < lastReadMs || nowMs - lastReadMs >= READ_EVERY_MS
    }

    /**
     * The state after [d], with the writes of [failed] not done (failed, refused for now, or waiting for the watch):
     * they are not counted as set, so the next check tries them again and never takes them for a change by hand.
     */
    fun after(d: WhileDecision, last: WhileState, failed: Set<String>, at: Long, line: String = last.line, said: WhileSaid? = last.said): WhileState {
        val written = LinkedHashMap(last.written)
        d.target.forEach { (k, v) -> if (k in failed) written.remove(k) else written[k] = v }
        return WhileState(d.pick.index, written, at, line, d.key, said)
    }

    /**
     * The waiting changes ([waiting]: encoded value by id) that [d]'s case makes stale: the watch holds the case's value
     * already ([held]) while an older change of another value waits (an earlier case's, held for the quiet night). Left
     * in the queue it would go out later and undo the case that holds now. A value not read ([held] null) says nothing.
     */
    fun staleWaiting(d: WhileDecision, held: Map<String, String?>, waiting: Map<String, String>): Set<String> =
        d.target.filter { (k, v) -> held[k]?.equals(v, ignoreCase = true) == true && waiting[k]?.equals(v, ignoreCase = true) == false }.keys

    /** "case 2 (auto_light on, light_duration long) holds: dark (case 1 (...) not: asleep)", as the value rules say it with "case". */
    fun logText(r: WhileRoutine, p: Pick<Map<String, String>>): String =
        ValueRulesEval.logText(p, { v -> SettingValue.group(r.sets.associateWith { v[it] ?: SettingValue.LEAVE }) }, r.cases)
            .replace("rule ", "case ")

    /** The routine's cases in one log line: "1. auto_light off, light_duration short: asleep; ...; otherwise ...". */
    fun describe(r: WhileRoutine): String = describe(r.cases, r.sets)

    fun describe(cases: ValueRules<Map<String, String>>, sets: List<String>): String =
        ValueRulesEval.describe(cases) { v -> SettingValue.group(sets.associateWith { v[it] ?: SettingValue.LEAVE }) }

    /** The next clock edge of a case's conditions (a time window, midnight for days); the sun is checked by the job. */
    fun nextEdge(r: WhileRoutine, now: java.time.LocalDateTime, nightSpans: List<io.github.excusemi.pulsesquared.utils.NightGuard.Span>? = null) =
        ValueRulesEval.nextEdge(r.cases, now, nightSpans)

    /** "auto_light on, light_duration long": the values of [case] (-1: Otherwise). */
    fun describeValues(r: WhileRoutine, case: Int): String = SettingValue.group(r.values(case))

    /** The conditions of [p]'s case in the log's words ("asleep", "always"). */
    fun why(p: Pick<Map<String, String>>): String = if (p.held.isEmpty()) (if (p.otherwise) "no case holds" else "always")
        else WhenRunner.describe(io.github.excusemi.pulsesquared.conditions.Rule(p.held))
}

package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.watch.WatchStore

/**
 * The step reminder as value rules ("On · Only when weekdays 09:00 to 17:00", "Otherwise: Off"), kept per watch in the
 * watch store. Without rules it is set by hand: the watch's own value, which Otherwise shows. With rules, the value set
 * by hand is Otherwise: [WhenRunner] writes the first rule that holds, else Otherwise, and the person's change of the
 * setting while Otherwise holds becomes the new Otherwise. Pure apart from the store.
 */
object StepReminderRules {
    const val KEY = "step_reminder.rules"
    val VALUES = listOf(true, false)

    /** No rules: set by hand. */
    val NONE = ValueRules<Boolean>(emptyList(), false)

    private fun enc(v: Boolean) = if (v) "on" else "off"
    private fun dec(s: String): Boolean? = when (s) { "on" -> true; "off" -> false; else -> null }

    fun encode(r: ValueRules<Boolean>): String = ValueRulesCodec.encode(r, ::enc)
    fun decode(text: String?): ValueRules<Boolean>? = ValueRulesCodec.decode(text, ::dec)

    /** The rules of [watch]; none kept: set by hand. A kept text that does not read gives none and stays as it is ([log] says so). */
    fun rules(store: WatchStore, watch: String, log: (String) -> Unit = {}): ValueRules<Boolean> {
        if (watch.isBlank()) return NONE
        val text = store.get(watch, KEY)?.value ?: return NONE
        return decode(text) ?: NONE.also { log("Step reminder ($watch): the kept rules did not read, set by hand until they are set again: $text") }
    }

    fun save(store: WatchStore, watch: String, r: ValueRules<Boolean>) = store.put(watch, KEY, encode(r))

    /** Rules run: at least one rule. */
    fun active(r: ValueRules<Boolean>): Boolean = r.rules.isNotEmpty()

    fun name(v: Boolean) = if (v) "on" else "off"

    fun describe(r: ValueRules<Boolean>): String = ValueRulesEval.describe(r, ::name)

    /**
     * The pick as the runner's evaluation: a rule that holds with its conditions, or Otherwise with why the first rule
     * did not hold (its conditions not met, or a fact not known).
     */
    fun evaluation(p: Pick<Boolean>): Evaluation {
        if (!p.otherwise) return Evaluation(p.value, if (p.held.isEmpty()) Reason(ReasonKind.NO_CONDITIONS) else Reason(ReasonKind.MET, p.held))
        val q = p.passed.firstOrNull { it.why != Passed.Why.UNUSABLE } ?: return Evaluation(p.value, Reason(ReasonKind.NO_CONDITIONS))
        return Evaluation(p.value, Reason(if (q.why == Passed.Why.UNKNOWN) ReasonKind.UNKNOWN else ReasonKind.NOT_MET, q.parts))
    }
}

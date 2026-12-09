package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.watch.KeyValueStore

/** What one run did with readiness or the week's insights, for [InsightLog]. */
sealed interface InsightOutcome {
    /** On the watch; [detail] says what went. */
    data class Sent(val detail: String) : InsightOutcome

    /** Not now, maybe later this morning (the night not read yet, the wake-up still running, no watch). */
    data class Wait(val reason: String) : InsightOutcome

    /** Not today, whatever comes later this morning (too little history, nothing to say). */
    data class Final(val reason: String) : InsightOutcome

    /** The cut-off passed without it; [now] is why it is not there now (null: the reason kept from before is enough). */
    data class Late(val cutoff: String, val now: String?) : InsightOutcome
}

/**
 * The App log lines of readiness ([label] "Readiness") or the week's insights ("Week insights"), one day at a time
 * ([date], the morning's or the Monday's ISO date): what was sent, or why not. A reason that may change later in the
 * morning is said once per day ("not sent yet"); a final one once ("not sent"); at the first run after the cut-off
 * "not sent today" with the last reason. A day left without its last line (no run after its cut-off) gets it at the
 * next run of a later day. Kept in [kv] under [key]. Pure apart from [kv].
 */
class InsightLog(private val kv: KeyValueStore, private val key: String, private val label: String) {
    private class State(val date: String, val done: Boolean, val sent: Boolean, val reasons: List<String>)

    private fun load(): State? {
        val p = kv.get(key)?.split(SEP) ?: return null
        if (p.size < 3) return null
        return State(p[0], p[1] == "1", p[2] == "1", p.drop(3).filter { it.isNotBlank() })
    }

    private fun save(s: State) = kv.put(key, (listOf(s.date, if (s.done) "1" else "0", if (s.sent) "1" else "0") + s.reasons).joinToString(SEP))

    /** The last line of an earlier day that never got one; null when there is none. Forgets that day. */
    fun closeBefore(date: String): String? {
        val s = load() ?: return null
        if (s.date >= date) return null
        kv.delete(key)
        if (s.done) return null
        return "$label of ${s.date}: not sent: ${s.reasons.lastOrNull() ?: "no run before the cut-off"} (no run after the cut-off that day)"
    }

    /** The line of [outcome] for [date]; null when it was said already today. */
    fun line(date: String, outcome: InsightOutcome): String? {
        val s = load()?.takeIf { it.date == date } ?: State(date, done = false, sent = false, reasons = emptyList())
        if (s.sent) return null
        return when (outcome) {
            is InsightOutcome.Sent -> { save(State(date, true, true, s.reasons)); "$label of $date: sent (${outcome.detail})" }
            is InsightOutcome.Final ->
                if (s.done) null else { save(State(date, true, false, s.reasons + outcome.reason)); "$label of $date: not sent: ${outcome.reason}" }
            is InsightOutcome.Wait ->
                if (s.done || outcome.reason in s.reasons) null
                else { save(State(date, false, false, s.reasons + outcome.reason)); "$label of $date: not sent yet: ${outcome.reason}" }
            is InsightOutcome.Late -> {
                if (s.done) return null
                save(State(date, true, false, s.reasons))
                val why = outcome.now ?: s.reasons.lastOrNull() ?: "no run before ${outcome.cutoff} (no watch read this morning)"
                "$label of $date: not sent today (cut-off ${outcome.cutoff}): $why"
            }
        }
    }

    companion object {
        private const val SEP = "\u001F"
        const val READINESS_KEY = "log.readiness"
        const val WEEK_KEY = "log.week"
    }
}

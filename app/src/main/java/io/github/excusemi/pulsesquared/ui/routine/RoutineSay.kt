package io.github.excusemi.pulsesquared.ui.routine

import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.engine.Run
import io.github.excusemi.pulsesquared.routine.engine.RunEnd
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Problem
import io.github.excusemi.pulsesquared.routine.model.ProblemKind
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog

/** A sentence's parts: its words, and the `{param}` places a chip goes. */
sealed interface Piece {
    data class Words(val text: String) : Piece
    data class Param(val id: String) : Piece
}

object Sentence {
    private val PLACE = Regex("""\{([a-z0-9_]{1,40})\}""")
    private val LEAD = Regex("""^(if|when|als|wanneer|wenn|falls)\s+""", RegexOption.IGNORE_CASE)

    fun pieces(s: String): List<Piece> {
        val out = mutableListOf<Piece>()
        var at = 0
        for (m in PLACE.findAll(s)) {
            if (m.range.first > at) out += Piece.Words(s.substring(at, m.range.first))
            out += Piece.Param(m.groupValues[1])
            at = m.range.last + 1
        }
        if (at < s.length) out += Piece.Words(s.substring(at))
        return out
    }

    fun params(s: String): Set<String> = PLACE.findAll(s).map { it.groupValues[1] }.toSet()

    /** A trigger's sentence without its own "If" or "Als": the page puts its own word in front. */
    fun clause(s: String): String = s.trim().replace(LEAD, "")
}

/**
 * A routine in words, in the language of [res]: args as their labels, durations and times as the app writes them,
 * the trigger as "When ...". [patterns]: the alert patterns (id to label). Used by the pages and their view models.
 */
class RoutineSay(private val res: Resources, private val hour24: Boolean = true, private val patterns: List<Option> = emptyList()) {
    private val locale get() = res.configuration.locales[0] ?: java.util.Locale.getDefault()

    /** The words of a message step's fields, by its way of sending. */
    val send by lazy { SendRows.words(res) }

    fun duration(m: Int): String = io.github.excusemi.pulsesquared.conditions.durationText(res, m)

    fun clock(hhmm: String): String = io.github.excusemi.pulsesquared.i18n.ClockText.time(hhmm, hour24, locale)

    fun time(ms: Long, now: Long = System.currentTimeMillis()): String {
        val zone = java.time.ZoneId.systemDefault()
        val t = java.time.Instant.ofEpochMilli(ms).atZone(zone)
        val clock = io.github.excusemi.pulsesquared.i18n.ClockText.time(t.hour, t.minute, hour24, locale)
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return if (t.toLocalDate() == today) clock
        else t.format(java.time.format.DateTimeFormatter.ofPattern(if (locale.language == "de") "EEE d. MMM" else "EEE d MMM", locale)) + " " + clock
    }

    /** "a or b or c" for several picks of one param: any of them. */
    fun or(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> res.getString(R.string.rp_or, items.dropLast(1).joinToString(", "), items.last())
    }

    /** "a, b and c" for several values that all hold (lead times: a reminder at each). */
    fun and(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> res.getString(R.string.rp_and, items.dropLast(1).joinToString(", "), items.last())
    }

    /**
     * Days in words. [adverb]: as a time trigger says them ("every day", "on weekdays", "at the weekend", "on Monday
     * or Friday"), else as a condition does ("a weekday", "the weekend", "Monday or Friday").
     */
    fun days(ids: List<String>, labels: (String) -> String, adverb: Boolean): String {
        val set = ids.toSet()
        val all = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.DAY_IDS
        return when (set) {
            all.toSet() -> res.getString(if (adverb) R.string.rp_days_every else R.string.rp_days_n_every)
            all.take(5).toSet() -> res.getString(if (adverb) R.string.rp_days_weekdays else R.string.rp_days_n_weekdays)
            all.drop(5).toSet() -> res.getString(if (adverb) R.string.rp_days_weekend else R.string.rp_days_n_weekend)
            else -> or(all.filter { it in set }.map(labels)).let { if (adverb) res.getString(R.string.rp_days_on, it) else it }
        }
    }

    /** [p]'s arg in [call] in words, as [call]'s sentence needs it (a time trigger's days: "every day"). */
    fun arg(p: ParamSpec, call: Call): String? = place(p, call) ?: arg(p, Params.of(call, p), adverb = call.key == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.TIME_AT)

    /** The places of an arrival, a leaving or "at", with their word before them: "thuis of bij Werk", "von zu Hause". */
    private fun place(p: ParamSpec, call: Call): String? {
        val (one, home) = PLACE_WORDS[call.key] ?: return null
        val refs = ((Params.of(call, p) as? Arg.Refs)?.v ?: return null).filter { it.kind == io.github.excusemi.pulsesquared.routine.model.RefKinds.PLACE }
        return or(refs.map { if (it.id == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.HOME) res.getString(home) else res.getString(one, it.label) }).ifEmpty { null }
    }

    /** What a place with nothing in it says: [empty], with "at" before it where the sentence needs it. */
    fun emptyArg(p: ParamSpec, call: Call, empty: String): String =
        if ((p.type as? ParamType.Refs)?.kind == io.github.excusemi.pulsesquared.routine.model.RefKinds.PLACE) PLACE_WORDS[call.key]?.let { res.getString(it.first, if (empty == UNSET) empty else res.getString(R.string.rp_a_place)) } ?: empty else empty

    /** [a] of [p] in words; null when it holds nothing. [adverb]: days as a time trigger says them. */
    fun arg(p: ParamSpec, a: Arg?, adverb: Boolean = false): String? {
        if (p.type == ParamType.Callers) return callers(io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.callersOf(a))
        if (a == null || Params.empty(p.type, a)) return null
        return when (val t = p.type) {
            is ParamType.Enum -> if (a is Arg.Refs) or(a.v.map { it.label })
                else if (t.options.map { it.id } == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.DAY_IDS)
                    days(Params.ids(a), { id -> t.options.first { it.id == id }.label }, adverb)
                else or(Params.ids(a).map { id -> t.options.firstOrNull { it.means(id) }?.label ?: id })
            // A lead before a start: "10 min and 1 h before" (one "before"), 0 "at the start": "at the start, 10 min before".
            is ParamType.Duration -> Params.minutes(a).sorted().let { ms ->
                if (!t.lead) and(ms.map(::duration))
                else listOfNotNull(res.getString(R.string.rt_v_at_start).takeIf { 0 in ms },
                    ms.filter { it > 0 }.takeIf { it.isNotEmpty() }?.let { res.getString(R.string.rt_v_before, and(it.map(::duration))) }).joinToString(", ")
            }
            is ParamType.Number -> Params.text(a).orEmpty() + (t.unit?.let { " $it" } ?: "")
            ParamType.Time -> Params.text(a)?.let(::clock)
            is ParamType.Text -> Params.text(a)
            ParamType.Switch -> res.getString(if (Params.switch(a)) R.string.rt_p_on else R.string.rt_p_off)
            is ParamType.Refs -> or((a as? Arg.Refs)?.v?.map { it.label } ?: a.texts)
            ParamType.Callers -> null
            ParamType.AlertPattern -> Params.text(a)?.let { id -> patterns.firstOrNull { it.means(id) }?.label ?: id }
            ParamType.WatchSettings -> io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep
                .values(mapOf(io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep.F_SETTINGS to Params.text(a).orEmpty())).size
                .let { res.getQuantityString(R.plurals.rp_settings_n, it, it) }
        }
    }

    /** Whose calls: "Everyone", "Ann or Bob", and the words that must or must not be there. */
    private fun callers(f: io.github.excusemi.pulsesquared.notifications.AppFilter): String = listOfNotNull(
        or(f.people).ifEmpty { res.getString(R.string.pnf_everyone) },
        f.only.takeIf { it.isNotEmpty() }?.let { res.getString(R.string.pnf_only_words) + ": " + it.joinToString(", ") },
        f.never.takeIf { it.isNotEmpty() }?.let { res.getString(R.string.pnf_never_words) + ": " + it.joinToString(", ") },
    ).joinToString("\n")

    /** A sentence with its places filled by [call]'s args (a place with nothing in it: [empty]). */
    fun fill(sentence: String, params: List<ParamSpec>, call: Call, empty: String = UNSET): String =
        Sentence.pieces(sentence).joinToString("") { p ->
            when (p) {
                is Piece.Words -> p.text
                is Piece.Param -> params.firstOrNull { it.id == p.id }?.let { arg(it, call) } ?: params.firstOrNull { it.id == p.id }?.let { emptyArg(it, call, empty) } ?: empty
            }
        }

    /** "When an event in Work starts in 10 min". */
    fun trigger(r: Routine, catalog: RoutineCatalog): String? = catalog.trigger(r.trigger.key)?.let { t ->
        res.getString(R.string.rp_when, fill(Sentence.clause(t.sentence), t.params, r.trigger))
    }

    /** "I am not asleep", as the routine has it, to follow "Only if" ("je niet slaapt"). */
    fun condition(c: ConditionCall, catalog: RoutineCatalog): String? = catalog.condition(c.call.key)?.let { d ->
        fill(if (c.not) d.notSentence else d.sentence, d.params, c.call)
    }

    /** The condition standing alone, as a row says it ("Je slaapt niet"). */
    fun conditionLine(c: ConditionCall, catalog: RoutineCatalog): String? = catalog.condition(c.call.key)?.let { d ->
        fill(d.line(c.not), d.params, c.call)
    }

    /** [r] in words for search: "When ...", its conditions, and the summary kept while its plugin is gone. */
    fun sentence(r: Routine, catalog: RoutineCatalog): String =
        (listOf(trigger(r, catalog) ?: r.summary) + r.conditions.mapNotNull { condition(it, catalog) }).filter { it.isNotBlank() }.joinToString(", ")

    /** What the list and the top bar call [r]: its own name, else its sentence, else the one it had when saved. */
    fun title(r: Routine, catalog: RoutineCatalog): String =
        r.name?.takeIf { it.isNotBlank() } ?: trigger(r, catalog) ?: r.summary.ifBlank { res.getString(R.string.rp_title) }

    /** A string of the app in the page's language. */
    fun text(id: Int): String = res.getString(id)

    fun group(g: Group): String = res.getString(when (g) {
        Group.AGENDA -> R.string.rp_g_agenda
        Group.WEATHER -> R.string.rp_g_weather
        Group.HEALTH -> R.string.rp_g_health
        Group.PLACES -> R.string.rp_g_places
        Group.PHONE_NOTIFICATIONS -> R.string.rp_g_phone
        Group.MESSAGES -> R.string.rp_g_messages
        Group.WATCH -> R.string.rp_g_watch
        Group.SLEEP -> R.string.rp_g_sleep
        Group.OTHER -> R.string.rp_g_other
    })

    /** A problem of [r] in words. [providerName]: a provider's name by its id. */
    fun problem(r: Routine, p: Problem, catalog: RoutineCatalog, providerName: (String) -> String?): String {
        val spec = p.param?.let { SendRows.spec(r, ArgPath(p.part, it), catalog, send) }
        val label = spec?.label ?: p.param.orEmpty()
        val key = RoutineEdit.call(r, p.part)?.key.orEmpty()
        return when (p.kind) {
            ProblemKind.REF_GONE -> res.getString(R.string.rp_p_ref_gone, label, p.ref?.label.orEmpty())
            ProblemKind.PROVIDER_OFF -> res.getString(R.string.rp_p_provider_off, providerName(key.substringBeforeLast('/')) ?: key.substringBeforeLast('/'))
            ProblemKind.PROVIDER_MISSING -> res.getString(R.string.rp_p_provider_missing)
            ProblemKind.SPEC_GONE -> res.getString(R.string.rp_p_spec_gone)
            ProblemKind.PARAM_MISSING -> res.getString(R.string.rp_p_param_missing, label)
            ProblemKind.PARAM_BAD -> res.getString(R.string.rp_p_param_bad, label)
            ProblemKind.STEP_SHAPE -> res.getString(R.string.rp_p_step_shape)
            ProblemKind.NO_STEPS -> res.getString(R.string.rp_p_no_steps)
            ProblemKind.VALUE_GONE -> res.getString(R.string.rp_p_value_gone, label, p.ref?.id?.let { valueName(it, catalog) }.orEmpty())
        }
    }

    /**
     * A trigger, condition or step whose provider is not here (a plugin not installed or not running), readable:
     * its provider's name (else its id in words) and its own id in words, "Weather: precipitation" for
     * "js:weather/precipitation". [providerName]: a provider's name by its id.
     */
    fun missing(key: String, providerName: (String) -> String? = { null }): String {
        fun words(id: String) = id.replace('_', ' ').replace('-', ' ').trim()
        val provider = key.substringBeforeLast('/', "")
        val name = providerName(provider)?.takeIf { it.isNotBlank() } ?: words(provider.substringAfter(':')).replaceFirstChar { it.uppercase() }
        val id = words(key.substringAfterLast('/'))
        return if (name.isEmpty()) id else res.getString(R.string.rp_missing_call, name, id)
    }

    /** A value's name ("Start time") from whichever trigger declares it; the bare key when none does. */
    fun valueName(id: String, catalog: RoutineCatalog): String =
        catalog.triggers().asSequence().flatMap { it.values.asSequence() }.firstOrNull { it.id == id }?.label ?: id

    /** How a run ended, in words: the condition that held it back named by its sentence. */
    fun run(r: Routine?, run: Run, catalog: RoutineCatalog): String {
        val cond = (run.part as? Part.Condition)?.let { r?.conditions?.getOrNull(it.index) }?.let { condition(it, catalog) }.orEmpty()
        return when (run.end) {
            RunEnd.FIRED -> res.getString(R.string.rp_r_fired)
            RunEnd.HELD -> res.getString(R.string.rp_r_held, cond)
            // What was so at that moment, the condition the other way round: "Skipped: you're asleep or resting".
            RunEnd.SKIPPED -> (run.part as? Part.Condition)?.let { r?.conditions?.getOrNull(it.index) }?.let { conditionLine(it.copy(not = !it.not), catalog) }
                ?.let { res.getString(R.string.rp_r_skipped, io.github.excusemi.pulsesquared.i18n.MidSentence.first(it, locale)) } ?: res.getString(R.string.rp_r_skipped_plain)
            RunEnd.EXPIRED -> res.getString(R.string.rp_r_expired)
            RunEnd.MISSED -> res.getString(R.string.rp_r_missed)
            RunEnd.BROKEN -> res.getString(R.string.rp_r_broken)
            RunEnd.FAILED_STEP -> run.steps.firstNotNullOfOrNull { io.github.excusemi.pulsesquared.routine.live.StepFail.ofCode(it.code) }
                ?.let { res.getString(R.string.rp_r_failed_why, res.getString(it.words)) } ?: res.getString(R.string.rp_r_failed)
            RunEnd.CUT_OFF -> res.getString(R.string.rp_r_cut_off)
            RunEnd.RATE -> res.getString(R.string.rp_r_rate)
            RunEnd.TOO_DEEP -> res.getString(R.string.rp_r_deep)
        }
    }

    /** A step's result code in words ("sent+queued_for_link": each). */
    fun stepCode(code: String): String = code.split('+').distinct().joinToString(", ") { c ->
        io.github.excusemi.pulsesquared.routine.live.StepFail.ofCode(c)?.let { res.getString(R.string.rp_s_failed_why, res.getString(it.words)) } ?: res.getString(when (c) {
            "sent" -> R.string.rp_s_sent
            "queued_for_link", "queued", "waits_for_watch" -> R.string.rp_s_queued
            "paused" -> R.string.rp_s_paused
            "forwarded" -> R.string.rp_s_forwarded
            "updated" -> R.string.rp_s_updated
            "not_run" -> R.string.rp_s_not_run
            "sent_unknown" -> R.string.msg_sent_unknown
            "cut_off" -> R.string.rp_s_cut_off
            "no_watch" -> R.string.rp_s_no_watch
            "notification_gone" -> R.string.rp_s_gone
            "already_forwarded" -> R.string.rp_s_already
            "failed", "no_hub", "action_gone", "step_gone", "expired" -> R.string.rp_s_failed
            else -> if (c.startsWith("thrown:")) R.string.rp_s_failed else R.string.rp_s_done
        })
    }
}

/** How a place is said in an arrival, a leaving and "at": the word before a place's name, and Home's own words. */
private val PLACE_WORDS = mapOf(
    io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.ARRIVED to (R.string.rt_place_at to R.string.rt_place_at_home),
    io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.AT to (R.string.rt_place_at to R.string.rt_place_at_home),
    io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.LEFT to (R.string.rt_place_from to R.string.rt_place_from_home),
)

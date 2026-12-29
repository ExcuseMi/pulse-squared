package io.github.excusemi.pulsesquared.ui.routine

import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessagePlaceholders
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.messages.Phone
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.engine.RoutineText
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.ValueSpec

/**
 * The fields of "Send a message" by its way of sending: a web link's method and body only for a web link, the subject
 * only where it is sent, and "To" with that way's name and help (a topic, a number). Another step, or a way not known
 * (a plugin's), keeps every field; with none picked yet the fields that depend on it stay away, "To" without help. The one source of a field's words: its row
 * ([shown]) and its problem ([spec]) all ask here. Pure but for [words].
 */
object SendRows {
    /**
     * Per way of sending, "To"'s label and help; email keeps the declared ones. [title]: the subject where it is sent as
     * a title. [places]: what the app fills in a text when it sends; [message]: the message itself, in a web link's body.
     */
    data class Words(val to: Map<ChannelKind, Pair<String, String>> = emptyMap(), val title: String? = null,
        val places: List<ValueSpec> = emptyList(), val message: ValueSpec? = null)

    fun words(res: Resources) = Words(
        to = mapOf(
            ChannelKind.NTFY to (R.string.msg_to_ntfy to R.string.msg_to_ntfy_about),
            ChannelKind.HA to (R.string.msg_to_ha to R.string.msg_to_ha_about),
            ChannelKind.SMS to (R.string.msg_to_sms to R.string.msg_to_sms_about),
            ChannelKind.TELEGRAM to (R.string.msg_to_telegram to R.string.msg_to_telegram_about),
            ChannelKind.NCTALK to (R.string.msg_to_talk to R.string.msg_to_talk_about),
            ChannelKind.WEB to (R.string.msg_to_web to R.string.msg_to_web_about),
        ).mapValues { (_, w) -> res.getString(w.first) to res.getString(w.second) },
        title = res.getString(R.string.msg_f_title),
        places = listOf(
            ValueSpec(MessagePlaceholders.NEAR, res.getString(R.string.msg_ph_near)),
            ValueSpec(MessagePlaceholders.DISTANCE, res.getString(R.string.msg_ph_far)),
        ),
        message = ValueSpec("text", res.getString(R.string.msg_ph_message)),
    )

    /** The way of sending a channel id is ("email:<account>" is email); null for one not known. */
    fun kind(channel: String?): ChannelKind? = channel?.substringBefore(':')?.let(ChannelKind::of)

    /** The channel id of [call], a "Send a message" with these [params]; null for another step or none picked. */
    fun channel(call: Call, params: List<ParamSpec>): String? = if (call.key != BuiltinRoutines.SEND) null
        else params.firstOrNull { it.id == MessageStep.CHANNEL }?.let { p -> Params.ids(Params.of(call, p)).firstOrNull() }

    fun shown(call: Call, params: List<ParamSpec>, words: Words = Words()): List<ParamSpec> =
        if (call.key != BuiltinRoutines.SEND) params
        else kind(channel(call, params)).let { k -> params.filter { !Params.waits(call, it, params) }.mapNotNull { field(it, k, words) } }

    /** [r] with its last step, a new "Send a message", on the only way that is set up ([ways]); with none or several the person picks. */
    fun preselect(r: Routine, ways: Set<String>): Routine {
        val s = r.steps.lastOrNull()?.takeIf { it.call.key == BuiltinRoutines.SEND } ?: return r
        return ways.singleOrNull()?.let { RoutineEdit.set(r, ArgPath(Part.Step(s.id), MessageStep.CHANNEL), Arg.Ids(listOf(it))) } ?: r
    }

    /** The spec of the arg at [path], as its row shows it. */
    fun spec(r: Routine, path: ArgPath, catalog: RoutineCatalog, words: Words): ParamSpec? {
        val own = RoutineEdit.spec(r, path, catalog) ?: return null
        val call = RoutineEdit.call(r, path.part)?.takeIf { it.key == BuiltinRoutines.SEND } ?: return own
        val channel = RoutineEdit.spec(r, path.copy(param = MessageStep.CHANNEL), catalog)
        return field(own, kind(channel(call, listOfNotNull(channel))), words) ?: own
    }

    /** One field for [kind]; null: that way does not send it. */
    private fun field(p: ParamSpec, kind: ChannelKind?, words: Words): ParamSpec? = when (p.id) {
        // A plugin's way: "To" without the email help, which may not be what it takes.
        MessageStep.TO -> if (kind == null) p.copy(help = null) else words.to[kind]?.let { (label, help) -> p.copy(label = label, help = help) } ?: p
        MessageStep.METHOD -> p.takeIf { kind == null || kind == ChannelKind.WEB }
        MessageStep.BODY -> lines(p).takeIf { kind == null || kind == ChannelKind.WEB }
        MessageStep.SUBJECT -> if (kind == null || kind == ChannelKind.EMAIL) p else words.title?.let { p.copy(label = it) }.let { it ?: p }.takeIf { kind.subject }
        MessageStep.TEXT -> lines(p)
        else -> p
    }

    /** A text of several lines. */
    private fun lines(p: ParamSpec) = (p.type as? ParamType.Text)?.let { p.copy(type = it.copy(lines = 3)) } ?: p

    /** The values the field [param] of [call] takes: the [trigger]'s, and in a message's texts those the app fills in when it sends. */
    fun values(call: Call, param: String, trigger: List<ValueSpec>, words: Words): List<ValueSpec> {
        if (call.key != BuiltinRoutines.SEND || param !in TEXTS) return trigger
        val own = if (param == MessageStep.BODY) listOfNotNull(words.message) else emptyList()
        // The message comes before a start's own "text" (it is kept in the body); a start's own value before the app's.
        val given = trigger.filter { t -> own.none { it.id == t.id } }
        return given + own + words.places.filter { p -> given.none { it.id == p.id } }
    }

    private val TEXTS = setOf(MessageStep.TEXT, MessageStep.SUBJECT, MessageStep.BODY)

    /**
     * The recipients of [text] that [kind] cannot send to; one with a value of the start is known only when it runs
     * ([open]: the start's values are known only then, so any {name} may be one).
     */
    fun wrong(kind: ChannelKind?, text: String?, trigger: List<ValueSpec>, open: Boolean = false): List<String> =
        kind?.recipients(text).orEmpty().filter { !kind!!.valid(it) && ValueTokens.tokens(it, trigger).isEmpty() && !(open && RoutineText.names(it)) }

    /** Who [to] is by the [name] kept with it: "Bin night (ab12cd)", the real address always with it; null where a name is not used. */
    fun named(kind: ChannelKind?, to: String?, name: String?): String? =
        if (kind?.named != true || to.isNullOrBlank() || name.isNullOrBlank()) null else "$name ($to)"

    /** [text] with a contact's [number] after the numbers there already; one that is there stays once. */
    fun addNumber(text: String?, number: String): String {
        // What follows a pause in a contact's number is dialled later, never part of where an SMS goes.
        val n = number.substringBefore(',').substringBefore(';').trim()
        val there = ChannelKind.SMS.recipients(text)
        return if (n.isEmpty() || there.any { Phone.clean(it) == Phone.clean(n) }) text.orEmpty() else (there + n).joinToString(", ")
    }

    /** [r] with [a] at [path]; a picked recipient's [name] goes with it, and goes when another is set or typed. */
    fun set(r: Routine, path: ArgPath, a: Arg?, name: String? = null): Routine {
        val next = RoutineEdit.set(r, path, a)
        if (RoutineEdit.call(r, path.part)?.key != BuiltinRoutines.SEND || path.param !in setOf(MessageStep.TO, MessageStep.CHANNEL)) return next
        if (name == null && RoutineEdit.get(r, path) == a) return next
        return RoutineEdit.set(next, path.copy(param = MessageStep.TO_NAME), name?.takeIf { it.isNotBlank() }?.let { Arg.Scalar(it) })
    }

    /**
     * Whether what is typed at [at] of [r] is not to be stored yet: a run in that moment would send to half a number or
     * address ("047" passes for a number), or find the step without what it needs. An emptied field and a recipient wait
     * until the field is left; a complete recipient also only until the keyboard or the app goes ([Typed.RESTED]).
     */
    fun waits(r: Routine, at: ArgPath, now: Typed, catalog: RoutineCatalog): Boolean {
        val text = Params.text(RoutineEdit.get(r, at)).orEmpty()
        if (now == Typed.LEFT) return false
        if (text.isBlank()) return true
        if (at.param != MessageStep.TO) return false
        if (now == Typed.PAUSED) return true
        val call = RoutineEdit.call(r, at.part) ?: return false
        val kind = kind(channel(call, listOfNotNull(RoutineEdit.spec(r, at.copy(param = MessageStep.CHANNEL), catalog)))) ?: return false
        val trigger = catalog.trigger(r.trigger.key)
        return kind.recipients(text).isEmpty() || wrong(kind, text, trigger?.values.orEmpty(), trigger?.openValues == true).isNotEmpty()
    }

    /** [r] with the arg at [at] as [before] has it, a recipient with its name. */
    fun back(r: Routine, before: Routine, at: ArgPath): Routine = listOfNotNull(at, at.copy(param = MessageStep.TO_NAME).takeIf { at.param == MessageStep.TO })
        .fold(r) { o, p -> RoutineEdit.set(o, p, RoutineEdit.get(before, p)) }

    /** The app's own values (where I am, the distance) in what [call] sends; [trigger]'s own of that name are not the app's. */
    fun places(call: Call, shown: List<ParamSpec>, trigger: List<ValueSpec>): Set<String> = if (call.key != BuiltinRoutines.SEND) emptySet()
        else shown.filter { it.id in TEXTS }.flatMap { MessagePlaceholders.tokens(Params.text(Params.of(call, it))) }
            .filterTo(LinkedHashSet()) { it in MessagePlaceholders.NAMES && trigger.none { t -> t.id == it } }

    /** The fields the person types in, directly in the step. */
    val TYPED = setOf(MessageStep.TO, MessageStep.SUBJECT, MessageStep.TEXT, MessageStep.BODY)

    /**
     * The step's fields as they go into the message on the page, for its preview and "Send a test". A value only a real
     * start gives is by its name ("[Title]"; with [open] values any {name} is one); [title]: the routine's, an email's
     * subject when it has none.
     */
    fun fields(call: Call, shown: List<ParamSpec>, trigger: List<ValueSpec>, open: Boolean = false, title: String = ""): Map<String, String> {
        val args = shown.mapNotNull { p -> p.default?.let { p.id to it } }.toMap() + call.args
        val out = args.mapValues { (k, a) ->
            val v = when (a) { is Arg.Scalar -> a.v; is Arg.Ids -> a.v.joinToString(","); is Arg.Refs -> a.v.joinToString(",") { it.id } }
            if (k !in TYPED) return@mapValues v
            val keep = if (k == MessageStep.BODY) RoutineText.BODY_KEEP else emptySet()
            val named = trigger.filterNot { it.id in keep }.fold(v) { t, s -> t.replace("{${s.id}}", "[${s.label}]") }
            if (open) RoutineText.unknown(named, emptyList()).filterNot { it in keep || (k == MessageStep.TO && it in RoutineText.BODY_KEEP) }.fold(named) { t, n -> t.replace("{$n}", "[$n]") } else named
        }
        return if (kind(channel(call, shown)) == ChannelKind.EMAIL && out[MessageStep.SUBJECT].isNullOrBlank()) out + (MessageStep.SUBJECT to title) else out
    }

    /** [fields] for "Send a test", null while the step is not complete: a way there is, only recipients it can send to, and a text where one is needed. */
    fun test(call: Call, shown: List<ParamSpec>, trigger: List<ValueSpec>, open: Boolean = false, title: String = ""): Map<String, String>? {
        val id = channel(call, shown) ?: return null
        val kind = kind(id) ?: return null
        if ((shown.first { it.id == MessageStep.CHANNEL }.type as? ParamType.Enum)?.options?.none { it.id == id } != false) return null
        fun text(param: String) = shown.firstOrNull { it.id == param }?.let { Params.text(Params.of(call, it)) }.orEmpty()
        val to = kind.recipients(text(MessageStep.TO))
        if (to.isEmpty() || to.any { !kind.valid(it) || ValueTokens.tokens(it, trigger).isNotEmpty() }) return null
        if (kind.needsText && text(MessageStep.TEXT).isBlank() && text(MessageStep.LOCATION) != "true") return null
        return fields(call, shown, trigger, open, title)
    }
}

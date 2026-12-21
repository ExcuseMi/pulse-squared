package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.Params

/**
 * The rows of "Send a message" by its way of sending: a web link's method and body only for a web link, the subject
 * only where it is sent, and "To" with that way's name and help (a topic, a number). Another step, or a way not known
 * (none picked yet, a plugin's), keeps every row, "To" without help. Pure.
 */
object SendRows {
    /** Per way of sending, "To"'s label and help; email keeps the declared ones. */
    data class Words(val to: Map<ChannelKind, Pair<String, String>> = emptyMap())

    /** The way of sending a channel id is ("email:<account>" is email); null for one not known. */
    fun kind(channel: String?): ChannelKind? = channel?.substringBefore(':')?.let(ChannelKind::of)

    fun shown(call: Call, params: List<ParamSpec>, words: Words = Words()): List<ParamSpec> {
        if (call.key != BuiltinRoutines.SEND) return params
        val channel = params.firstOrNull { it.id == MessageStep.CHANNEL }?.let { p -> Params.ids(Params.of(call, p)).firstOrNull() ?: Params.text(Params.of(call, p)) }
        // No way picked, or a plugin's: "To" without the email help, which may not be what it takes.
        val kind = kind(channel) ?: return params.map { if (it.id == MessageStep.TO) it.copy(help = null) else it }
        return params.mapNotNull { p ->
            when (p.id) {
                MessageStep.METHOD, MessageStep.BODY -> p.takeIf { kind == ChannelKind.WEB }
                MessageStep.SUBJECT -> p.takeIf { kind.subject }
                MessageStep.TO -> words.to[kind]?.let { (label, help) -> p.copy(label = label, help = help) } ?: p
                else -> p
            }
        }
    }
}

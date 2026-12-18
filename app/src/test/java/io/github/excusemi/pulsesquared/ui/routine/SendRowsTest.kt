package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/**
 * Audit 12-18 T16: "Send a message" showed Method and Body (a web link's) under an email or SMS step, and "To" without
 * what it takes. P4: a number param's range is said with its decimals, and not at all for a spec without one.
 */
class SendRowsTest {
    private val params = listOf(
        ParamSpec(MessageStep.CHANNEL, "Send with", ParamType.Enum(listOf(Option("email:work", "Email: work"), Option("web", "Web link"), Option("sms", "SMS")))),
        ParamSpec(MessageStep.TO, "To", ParamType.Text(2000, true), help = "Email addresses, separated by commas"),
        ParamSpec(MessageStep.SUBJECT, "Subject", ParamType.Text(2000, true)),
        ParamSpec(MessageStep.TEXT, "Text", ParamType.Text(2000, true)),
        ParamSpec(MessageStep.METHOD, "Method", ParamType.Enum(listOf(Option("post", "POST"), Option("get", "GET")))),
        ParamSpec(MessageStep.BODY, "Web request body", ParamType.Text(2000, true)),
    )
    private val words = SendRows.Words(mapOf(ChannelKind.SMS to ("Phone number" to "One or more numbers, separated by commas")))
    private fun send(channel: String?) = Call(BuiltinRoutines.SEND, channel?.let { mapOf(MessageStep.CHANNEL to Arg.Ids(listOf(it))) } ?: emptyMap())
    private fun ids(channel: String?) = SendRows.shown(send(channel), params, words).map { it.id }

    @Test fun webShowsItsMethodAndBodyNoSubject() =
        assertEquals(listOf(MessageStep.CHANNEL, MessageStep.TO, MessageStep.TEXT, MessageStep.METHOD, MessageStep.BODY), ids("web"))

    @Test fun emailHasNoMethodOrBody() =
        assertEquals(listOf(MessageStep.CHANNEL, MessageStep.TO, MessageStep.SUBJECT, MessageStep.TEXT), ids("email:work"))

    @Test fun smsSaysWhatToTakes() {
        val to = SendRows.shown(send("sms"), params, words).first { it.id == MessageStep.TO }
        assertEquals("Phone number" to "One or more numbers, separated by commas", to.label to to.help)
        assertEquals(listOf(MessageStep.CHANNEL, MessageStep.TO, MessageStep.TEXT), ids("sms"))
    }

    @Test fun aWayNotKnownKeepsEveryRow() {
        assertEquals(params.map { it.id }, ids("plugin:x"))
        assertNull("no email help for a plugin's way", SendRows.shown(send("plugin:x"), params, words).first { it.id == MessageStep.TO }.help)
        assertNull("nor before a way is picked", SendRows.shown(send(null), params, words).first { it.id == MessageStep.TO }.help)
        assertEquals(params.map { it.id }, SendRows.shown(Call(BuiltinRoutines.MESSAGE), params, words).map { it.id })
    }

    @Test fun numberRange() {
        assertEquals("30" to "220", NumberRange.text(ParamType.Number(30.0, 220.0), Locale.ROOT))
        assertEquals("0,5" to "10,0", NumberRange.text(ParamType.Number(0.5, 10.0, 0.5), Locale.forLanguageTag("nl")))
        assertNull("a provider's open field", NumberRange.text(ParamType.Number(-1e9, 1e9), Locale.ROOT))
    }
}

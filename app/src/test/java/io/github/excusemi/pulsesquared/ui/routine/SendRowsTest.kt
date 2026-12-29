package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/**
 * Audit 12-18 T16: "Send a message" showed Method and Body (a web link's) under an email or SMS step, and "To" without
 * what it takes. P4: a number param's range is said with its decimals, and not at all for a spec without one.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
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
        assertEquals(params.map { it.id }, SendRows.shown(Call(BuiltinRoutines.MESSAGE), params, words).map { it.id })
    }

    /** The window took the declared field ("To", the email help) while the row said "Phone number". */
    @Test fun theWindowHasTheRowsWordsForEveryWay() {
        val c = org.robolectric.RuntimeEnvironment.getApplication()
        val all = SendRows.words(c.resources)
        val catalog = SetupFixtures(c).catalog
        for (way in ChannelKind.entries.map { it.id } + "plugin:x") {
            val r = SetupFixtures(c).send(way)
            val step = r.steps.single().call
            for (row in SendRows.shown(step, catalog.step(step.key)!!.params, all))
                assertEquals("$way ${row.id}", row, SendRows.spec(r, ArgPath(io.github.excusemi.pulsesquared.routine.model.Part.Step("s1"), row.id), catalog, all))
        }
    }

    @Test fun aContactJoinsTheNumbersThere() {
        assertEquals("+32 470 00 00 01", SendRows.addNumber(null, "+32 470 00 00 01"))
        assertEquals("+32470000001, 0470 00 00 02", SendRows.addNumber("+32470000001", "0470 00 00 02"))
        assertEquals("not twice", "+32470000001", SendRows.addNumber("+32470000001", "+32 470 00 00 01"))
        assertEquals("no pause and extension", "+32470000001", SendRows.addNumber("", "+32470000001,,12"))
    }

    @Test fun wrongRecipientsAreNamedAndAValueOfTheStartIsNot() {
        val from = listOf(ValueSpec("from", "Sender"))
        assertEquals(listOf("home"), SendRows.wrong(ChannelKind.SMS, "+32470000001, home", emptyList()))
        assertEquals(listOf("bob"), SendRows.wrong(ChannelKind.EMAIL, "ann@example.org, bob", emptyList()))
        assertEquals(emptyList<String>(), SendRows.wrong(ChannelKind.EMAIL, "{from}", from))
        assertEquals("a way not known has no check", emptyList<String>(), SendRows.wrong(null, "x", emptyList()))
    }

    @Test fun aTestIsForAWholeStepOnly() {
        fun step(vararg f: Pair<String, String>) = Call(BuiltinRoutines.SEND, mapOf(MessageStep.CHANNEL to Arg.Ids(listOf("sms"))) + f.associate { (k, v) -> k to Arg.Scalar(v) })
        val title = listOf(ValueSpec("title", "Title"))
        fun test(c: Call) = SendRows.test(c, SendRows.shown(c, params + ParamSpec(MessageStep.LOCATION, "Add my location", ParamType.Switch), words), title)
        val to = MessageStep.TO to "+32470000001"
        assertNull("no text", test(step(to)))
        assertNull("no number", test(step(MessageStep.TEXT to "Hi")))
        assertNull("a wrong number", test(step(MessageStep.TO to "home", MessageStep.TEXT to "Hi")))
        assertNull("a number only the start knows", test(step(MessageStep.TO to "{title}", MessageStep.TEXT to "Hi")))
        assertNull("a way that is gone", test(step(to, MessageStep.TEXT to "Hi").let { it.copy(args = it.args + (MessageStep.CHANNEL to Arg.Ids(listOf("telegram")))) }))
        assertEquals("[Title] at {near}", test(step(to, MessageStep.TEXT to "{title} at {near}"))!![MessageStep.TEXT])
        assertEquals("only the location", "true", test(step(to, MessageStep.LOCATION to "true"))!![MessageStep.LOCATION])
    }

    @Test fun numberRange() {
        assertEquals("30" to "220", NumberRange.text(ParamType.Number(30.0, 220.0), Locale.ROOT))
        assertEquals("0,5" to "10,0", NumberRange.text(ParamType.Number(0.5, 10.0, 0.5), Locale.forLanguageTag("nl")))
        assertNull("a provider's open field", NumberRange.text(ParamType.Number(-1e9, 1e9), Locale.ROOT))
    }
}

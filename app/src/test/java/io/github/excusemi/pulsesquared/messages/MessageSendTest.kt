package io.github.excusemi.pulsesquared.messages

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "Send a message" step: the buzz on the watch after it where its switches say (once sent, twice failed), the location link, the one log line. */
class MessageSendTest {
    private class Fake(var result: SendResult = SendResult.Sent) : MessageChannel {
        override val id = "email:a1"
        override val label = "Email: Work"
        override val logLabel = "email Work"
        val sent = mutableListOf<OutMessage>()
        override suspend fun send(message: OutMessage): SendResult { sent += message; return result }
    }

    private val ch = Fake()
    private val buzzes = mutableListOf<Int>()
    private val lines = mutableListOf<String>()
    private var place: String? = "https://www.openstreetmap.org/?mlat=52.37000&mlon=4.89000#map=17/52.37000/4.89000"
    private var connected = true
    private val send = MessageSend({ id -> ch.takeIf { it.id == id } }, { place }, { r -> buzzes += if (r.ok) 1 else 2; connected }, { lines += it })
    private val params = mapOf(MessageStep.CHANNEL to "email:a1", MessageStep.TO to "bob@example.org, carl@example.net", MessageStep.SUBJECT to "Help",
        MessageStep.TEXT to "Secret words", MessageStep.LOCATION to "false")

    /** Neither pattern: the watch would say "sent" or "not sent", and neither is known. */
    @Test fun notKnownBuzzesNothingAndSaysSo() = runBlocking {
        ch.result = SendResult.Unknown("no answer from the phone in time")
        assertEquals(SendOutcome(ch.result, 2, null), send.run(params, "At a time"))
        assertEquals(emptyList<Int>(), buzzes)
        assertEquals("Send a message (At a time): email Work, 2 recipients: not known whether it was sent (no answer from the phone in time); watch not told (not known)", lines.single())
    }

    @Test fun sentBuzzesOnceAndLogsOneLineWithoutTextOrAddresses() = runBlocking {
        val o = send.run(params, "Watch button")
        assertEquals(SendOutcome(SendResult.Sent, 2, true), o)
        assertEquals(listOf(1), buzzes)
        assertEquals(listOf(OutMessage(listOf("bob@example.org", "carl@example.net"), "Help", "Secret words")), ch.sent)
        assertEquals(listOf("Send a message (Watch button): email Work, 2 recipients: sent; watch buzzed (sent pattern)"), lines)
        assertFalse(lines.single().contains("Secret") || lines.single().contains("@"))
    }

    @Test fun failedBuzzesTwiceWithTheReasonAndNoAddress() = runBlocking {
        ch.result = SendResult.Failed(SendFailure.ADDRESS, "RCPT 550 5.1.1 no such user: <carl@example.net>")
        val o = send.run(params, "Watch button")
        assertFalse(o.result.ok)
        assertEquals(listOf(2), buzzes)
        assertEquals("Send a message (Watch button): email Work, 2 recipients: address refused (RCPT 550 5.1.1 no such user: <<address>>); watch buzzed (not sent pattern)", lines.single())
        ch.result = SendResult.Failed(SendFailure.AUTH, "AUTH 535 5.7.8")
        send.run(params, "Watch button")
        assertEquals(listOf(2, 2), buzzes)
        assertTrue(lines.last().contains(": login refused (AUTH 535 5.7.8); watch buzzed (not sent pattern)"))
    }

    @Test fun nothingToSendWithFailsBeforeSendingAndStillBuzzesTwice() = runBlocking {
        send.run(params + (MessageStep.CHANNEL to "email:gone"), "Watch button")
        send.run(params + (MessageStep.TO to " "), "Watch button")
        send.run(params + (MessageStep.TO to "bob@example.org, not an address"), "Watch button")
        assertTrue(ch.sent.isEmpty())
        assertEquals(listOf(2, 2, 2), buzzes)
        assertEquals("Send a message (Watch button): no way to send, 2 recipients: not set up (no way to send chosen); watch buzzed (not sent pattern)", lines[0])
        assertTrue(lines[1], lines[1].contains("0 recipients: not set up (no recipient)"))
        assertTrue(lines[2], lines[2].contains("address refused (3 not an address)"))
    }

    @Test fun theLocationIsAMapLinkUnderTheTextOrSkippedWithoutAccess() = runBlocking {
        send.run(params + (MessageStep.LOCATION to "true"), "Watch button")
        assertEquals("Secret words\n\n$place", ch.sent.last().text)
        assertTrue(lines.last().contains("2 recipients, location added: sent"))
        place = null
        send.run(params + (MessageStep.LOCATION to "true"), "Watch button")
        assertEquals("Secret words", ch.sent.last().text)
        assertTrue(lines.last().contains("location not available: sent"))
        assertEquals("https://www.openstreetmap.org/?mlat=52.37000&mlon=4.89000#map=17/52.37000/4.89000", MapLink.of(52.37, 4.89))
    }

    @Test fun theSwitchesKeepTheWatchOutOfASendOrAFailure() = runBlocking {
        val quiet = params + (MessageStep.TELL_SENT to "false") + (MessageStep.TELL_FAILED to "true")
        assertEquals(SendOutcome(SendResult.Sent, 2, null), send.run(quiet, "Watch button"))
        assertTrue(buzzes.isEmpty())
        assertEquals("Send a message (Watch button): email Work, 2 recipients: sent; watch not told (sent)", lines.last())
        ch.result = SendResult.Failed(SendFailure.AUTH, "AUTH 535 5.7.8")
        send.run(quiet, "Watch button")
        assertEquals(listOf(2), buzzes)
        send.run(quiet + (MessageStep.TELL_FAILED to "false"), "Watch button")
        assertEquals(listOf(2), buzzes)
        assertTrue(lines.last().endsWith("; watch not told (not sent)"))
        // An older step's switch that is off reads as the choice None.
        assertEquals(io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE, MessageStep.shown(quiet)[MessageStep.SENT_PATTERN])
        assertEquals(io.github.excusemi.pulsesquared.notifications.BuzzPattern.IMPORTANT, MessageStep.shown(quiet)[MessageStep.FAILED_PATTERN])
    }

    @Test fun nonePatternKeepsTheWatchOutAndAPickedPatternTellsIt() = runBlocking {
        val none = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE
        val quiet = MessageStep.choose(params, MessageStep.SENT_PATTERN, none)
        assertEquals(SendOutcome(SendResult.Sent, 2, null), send.run(quiet, "Watch button"))
        assertTrue(buzzes.isEmpty())
        assertTrue(lines.last().endsWith("; watch not told (sent)"))
        // Picking a pattern drops an older switch that was off: told again.
        val told = MessageStep.choose(params + (MessageStep.TELL_SENT to "false"), MessageStep.SENT_PATTERN, io.github.excusemi.pulsesquared.notifications.BuzzPattern.URGENT)
        assertFalse(MessageStep.TELL_SENT in told)
        assertTrue(MessageStep.tells(told, true))
        assertEquals(io.github.excusemi.pulsesquared.notifications.BuzzPattern.URGENT, MessageStep.patternOf(told, true))
        // A failure with None: not told either.
        ch.result = SendResult.Failed(SendFailure.AUTH, "AUTH 535 5.7.8")
        send.run(MessageStep.choose(quiet, MessageStep.FAILED_PATTERN, none), "Watch button")
        assertTrue(buzzes.isEmpty())
        assertTrue(lines.last().endsWith("; watch not told (not sent)"))
    }

    @Test fun aNewStepTellsOnlyAFailure() {
        val A = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
        val spec = A.provider(object : io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.Words { override fun t(key: String) = key }).actions.first { it.id == A.SEND }
        val fresh = spec.fields.mapNotNull { f -> f.default?.let { f.id to it } }.toMap()
        assertFalse(MessageStep.tells(fresh, true))
        assertTrue(MessageStep.tells(fresh, false))
    }

    @Test fun aWatchNotConnectedIsSaidAndATestDoesNotBuzz() = runBlocking {
        connected = false
        assertEquals(false, send.run(params, "Watch button").buzzed)
        assertTrue(lines.last().endsWith("sent; watch not buzzed (not connected)"))
        val test = send.run(params + (MessageStep.SUBJECT to ""), "test", feedback = false)
        assertNull(test.buzzed)
        assertEquals(listOf(1), buzzes)
        // No subject: the trigger's name.
        assertEquals("test", ch.sent.last().subject)
        assertEquals("Send a message (test): email Work, 2 recipients: sent", lines.last())
    }

    @Test fun recipientsAreSplitAndChecked() {
        assertEquals(listOf("a@x.org", "b@y.org", "c@z.org"), Recipients.split("a@x.org, b@y.org;c@z.org\na@x.org"))
        assertTrue(Recipients.valid("ann.de-vries+watch@example.co.uk"))
        assertFalse(Recipients.valid("ann@localhost"))
        assertFalse(Recipients.valid("<ann@x.org>"))
        assertEquals("550 <<address>> unknown", Recipients.hide("550 <ann@x.org> unknown"))
    }

    /** An SMS of only the location, and none to be had: it says there was nothing to send, not that it is not set up. */
    @Test fun onlyALocationThatIsNotThereIsNoMessage() = runBlocking {
        val sent = mutableListOf<OutMessage>()
        val sms = object : MessageChannel {
            override val id = "sms"; override val label = "SMS"; override val logLabel = "SMS"; override val kind = ChannelKind.SMS
            override suspend fun send(message: OutMessage): SendResult { sent += message; return SendResult.Sent }
        }
        val send = MessageSend({ sms }, { null }, { true }, { })
        val p = mapOf(MessageStep.CHANNEL to "sms", MessageStep.TO to "+32470000001", MessageStep.LOCATION to "true")
        assertEquals(SendFailure.NO_TEXT, (send.run(p, "test").result as SendResult.Failed).failure)
        assertEquals(SendResult.Sent, send.run(p + (MessageStep.TEXT to "Hello"), "test").result)
        assertEquals("the text goes alone", "Hello", sent.single().text)
    }
}

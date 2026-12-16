package io.github.excusemi.pulsesquared.messages

import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Messages: the location link's age, the web body, an empty text and distances. */
class MessageReviewTest {
    /** "Add location": a position from this morning is not sent as where the phone is; a recent one says its age. */
    @Test fun theLocationLinkGoesByTheAgeOfThePosition() {
        val words = { m: Long -> "(position of $m min ago)" }
        val link = MapLink.of(52.37, 4.89)
        assertEquals(link, MessageLocation.text(52.37, 4.89, 30_000L, words))
        assertEquals(link, MessageLocation.text(52.37, 4.89, null, words))
        assertEquals("$link\n(position of 10 min ago)", MessageLocation.text(52.37, 4.89, 10 * 60_000L - 5_000L, words))
        assertNull(MessageLocation.text(52.37, 4.89, 6 * 3_600_000L, words))
    }

    /** A body template that starts with {text} is text, not JSON. */
    @Test fun aWebBodyLedByTheTextIsPlainText() {
        val text = "Running late, \"sorry\"\n\nhttps://www.openstreetmap.org/?mlat=1"
        val bare = WebSend.request("https://hook.example.org/x", "POST", "{text}", text)
        assertEquals(text, bare.body)
        assertTrue(bare.contentType, bare.contentType.startsWith("text/plain"))
        val tail = WebSend.request("https://hook.example.org/x", "POST", "{text} (from my watch)", text)
        assertEquals("$text (from my watch)", tail.body)
        assertTrue(tail.contentType.startsWith("text/plain"))
        val json = WebSend.request("https://hook.example.org/x", "POST", """[{"msg":"{text}"}]""", "Say \"hi\"")
        assertEquals("""[{"msg":"Say \"hi\""}]""", json.body)
        assertTrue(json.contentType.startsWith("application/json"))
    }

    private class Fake : MessageChannel {
        override val id = "ntfy:a"
        override val label = "ntfy"
        override val logLabel = "ntfy"
        override val kind = ChannelKind.NTFY
        val sent = mutableListOf<OutMessage>()
        override suspend fun send(message: OutMessage): SendResult { sent += message; return SendResult.Sent }
    }

    /** Every clause needs the location and there is none: nothing is sent, with its own reason. */
    @Test fun aTextLeftEmptyByThePlaceholdersIsNotSent() = runBlocking {
        val ch = Fake()
        val lines = mutableListOf<String>()
        var link: String? = null
        val send = MessageSend({ ch }, { link }, { true }, { lines += it }, { null })
        val params = mapOf(MessageStep.CHANNEL to "ntfy:a", MessageStep.TO to "topic", MessageStep.TEXT to "Still {distance} to go.")
        assertEquals("", MessagePlaceholders.fill("Still {distance} to go.", emptyMap()))
        val r = send.run(params, "Watch button")
        assertEquals(SendFailure.NO_TEXT, (r.result as SendResult.Failed).failure)
        assertTrue(ch.sent.isEmpty())
        assertTrue(lines.last(), lines.last().contains("placeholders left out (no location): nothing to send"))
        assertFalse(lines.last().contains("Still"))
        // With "Add location" and a position the link alone goes.
        link = MapLink.of(52.0, 4.0)
        send.run(params + (MessageStep.LOCATION to "true"), "Watch button")
        assertEquals(link, ch.sent.single().text)
    }

    /** The clause that is now first starts the sentence. */
    @Test fun aDroppedFirstClauseLeavesACapitalStart() {
        assertEquals("Still 3 km, see you.", MessagePlaceholders.fill("I'm in {near}, still {distance}, see you.", mapOf("distance" to "3 km")))
        assertEquals("Still 3 km.", MessagePlaceholders.fill("{near}, still {distance}.", mapOf("distance" to "3 km")))
        assertEquals("on my way, 3 km to go.", MessagePlaceholders.fill("on my way, {near}, {distance} to go.", mapOf("distance" to "3 km")))
    }

    @Test fun distancesAreRoundedBeforeTheUnitIsPicked() {
        val uk = Locale.UK
        assertEquals("1.0 km", MessagePlaceholders.distanceText(0.96, false, uk))
        assertEquals("10 km", MessagePlaceholders.distanceText(9.96, false, uk))
        assertEquals("40 m", MessagePlaceholders.distanceText(0.04, false, uk))
        assertEquals("10 m", MessagePlaceholders.distanceText(0.0, false, uk))
        assertEquals("800 m", MessagePlaceholders.distanceText(0.8, false, uk))
        assertEquals("3.2 km", MessagePlaceholders.distanceText(3.2, false, uk))
        assertEquals("10 mi", MessagePlaceholders.distanceText(9.97 * io.github.excusemi.pulsesquared.utils.Distance.KM_PER_MILE, true, uk))
        assertEquals("2.0 mi", MessagePlaceholders.distanceText(2.0 * io.github.excusemi.pulsesquared.utils.Distance.KM_PER_MILE, true, uk))
    }

    private val home = Place(PhonePlaces.HOME_ID, "Home", 52.0, 5.0, 100)
    private fun inputs(fix: Pair<Double, Double>, accuracyM: Double? = null) =
        MessagesRunner.PlaceholderInputs(fix, home, "Utrecht", locale = Locale.UK, accuracyM = accuracyM)

    /** Approximate location only (2 km doubt): the distance in whole km. */
    @Test fun aCoarsePositionGivesWholeKilometres() {
        assertEquals("3.3 km", MessagesRunner.placeholderValues(inputs(52.03 to 5.0, accuracyM = 20.0), null)!!["distance"])
        assertEquals("3 km", MessagesRunner.placeholderValues(inputs(52.03 to 5.0, accuracyM = 2000.0), null)!!["distance"])
    }
}

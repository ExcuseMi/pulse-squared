package io.github.excusemi.pulsesquared.messages

import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import java.time.LocalTime
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** {near}, {distance} and {eta}: the area (a place of the person's, else the town), never the street; a missing one drops its clause. */
class MessagePlaceholdersTest {
    private val home = Place(PhonePlaces.HOME_ID, "Home", 52.3700, 4.8900, 150)
    private val office = Place("area:1", "Office", 52.3743, 4.8774, 300)
    private val places = listOf(home, office)
    private val text = "On my way home, {near}, about {distance} away."
    private val noon = LocalTime.of(12, 0)

    @Test fun insideAnAreaItsNameIsTheArea() {
        assertEquals("Office", MessagePlaceholders.near(52.3747, 4.8776, places, "home", AreaName("Sampletown", "Old Town")))
        assertEquals("home", MessagePlaceholders.near(52.3701, 4.8901, places, "home", null))
        assertEquals(1.0, MessagePlaceholders.distanceKm(52.3747, 4.8776, home.lat, home.lon), 0.05)
        val v = MessagePlaceholders.values(Whereabouts("Office", 1.0, driving = false), noon, miles = false, hour24 = true, locale = Locale.UK)
        assertEquals("On my way home, Office, about 1.0 km away.", MessagePlaceholders.fill(text, v))
        // 1.0 km on foot (5 km/h): 12 minutes.
        assertEquals("12:12", v["eta"])
    }

    @Test fun outsideThePlacesTheTownOrDistrictOnly() {
        assertEquals("Sampletown", MessagePlaceholders.near(52.5, 5.1, places, "home", AreaName("Sampletown", "Old Town")))
        assertEquals("Old Town", MessagePlaceholders.near(52.5, 5.1, places, "home", AreaName(null, "Old Town")))
        assertNull(MessagePlaceholders.near(52.5, 5.1, places, "home", AreaName(" ", null)))
        // No street, number or coordinates: only these two names are ever read.
        val v = MessagePlaceholders.values(Whereabouts("Sampletown", 12.4, driving = true), noon, miles = false, hour24 = true, locale = Locale.UK)
        assertEquals("On my way home, Sampletown, about 12 km away.", MessagePlaceholders.fill(text, v))
        // 12.4 km straight, about 16.1 km by road, by car (50 km/h): 20 minutes.
        assertEquals("12:20", v["eta"])
    }

    @Test fun noFixLeavesTheClausesOutAndTheSentenceReadable() {
        val none = MessagePlaceholders.values(null, noon, false, true)
        assertEquals("On my way home.", MessagePlaceholders.fill(text, none))
        // A known distance without a town: only {near}'s clause goes.
        val noTown = MessagePlaceholders.values(Whereabouts(null, 3.2), noon, false, true, Locale.UK)
        assertEquals("On my way home, about 3.2 km away.", MessagePlaceholders.fill(text, noTown))
        assertEquals("Leaving now. See you", MessagePlaceholders.fill("Leaving now. Home by {eta}. See you", none))
        assertEquals("Plain text, no placeholders.", MessagePlaceholders.fill("Plain text, no placeholders.", none))
    }

    @Test fun milesAndATwelveHourClock() {
        assertEquals("2.0 mi", MessagePlaceholders.distanceText(3.2, miles = true, locale = Locale.US))
        assertEquals("12 mi", MessagePlaceholders.distanceText(20.0, miles = true, locale = Locale.US))
        assertEquals("800 m", MessagePlaceholders.distanceText(0.8, miles = false))
        assertEquals("3,2 km", MessagePlaceholders.distanceText(3.2, miles = false, locale = Locale.forLanguageTag("nl-BE")))
        assertEquals("6:10 PM", MessagePlaceholders.eta(LocalTime.of(17, 50), 12.5, driving = true, hour24 = false, locale = Locale.US))
    }

    @Test fun theStepFillsThemWhenSendingAndTheLogSaysHowWithoutTheText() = runBlocking {
        val sent = mutableListOf<OutMessage>()
        val lines = mutableListOf<String>()
        val ch = object : MessageChannel {
            override val id = "sms"
            override val label = "SMS"
            override val logLabel = "SMS"
            override val kind = ChannelKind.SMS
            override suspend fun send(message: OutMessage): SendResult { sent += message; return SendResult.Sent }
        }
        var values: Map<String, String>? = MessagePlaceholders.values(Whereabouts("Sampletown", 12.4, true), noon, false, true, Locale.UK)
        var asked = 0
        val send = MessageSend({ ch }, { null }, { true }, { lines += it }, { asked++; values })
        val params = mapOf(MessageStep.CHANNEL to "sms", MessageStep.TO to "+32 470 12 34 56", MessageStep.TEXT to text)
        send.run(params, "Watch button")
        assertEquals("On my way home, Sampletown, about 12 km away.", sent.last().text)
        assertEquals(listOf("+32 470 12 34 56"), sent.last().to)
        assertTrue(lines.last(), lines.last().contains("1 recipient, placeholders filled: sent"))
        values = null
        send.run(params, "Watch button")
        assertEquals("On my way home.", sent.last().text)
        assertTrue(lines.last(), lines.last().contains("placeholders left out (no location)"))
        assertFalse(lines.any { "Sampletown" in it || "470" in it })
        // A text without placeholders never asks for the location.
        send.run(params + (MessageStep.TEXT to "Hi"), "Watch button")
        assertEquals(2, asked)
    }

    /** The preview: the real values where the phone knows them, marks for the rest, never a made-up area. */
    @Test fun previewUsesRealValuesElseMarks() {
        val marks = mapOf("near" to "[buurt]", "distance" to "[afstand]", "eta" to "[tijd]")
        val text = "Onderweg naar huis, {near}, nog {distance}, rond {eta}."
        val known = MessagePlaceholders.values(Whereabouts("Zwembad", 3.2, driving = true), LocalTime.of(17, 0), miles = false, hour24 = true, Locale.forLanguageTag("nl"))
        assertEquals("Onderweg naar huis, Zwembad, nog 3,2 km, rond 17:05.", MessagePlaceholders.fill(text, MessagePlaceholders.preview(known, marks)))
        // Nothing known (no location yet): each part marked, so nothing reads as real.
        assertEquals("Onderweg naar huis, [buurt], nog [afstand], rond [tijd].", MessagePlaceholders.fill(text, MessagePlaceholders.preview(null, marks)))
        // A place known but no Home: the area real, the rest marked.
        val partial = MessagePlaceholders.values(Whereabouts("Oakvale"), LocalTime.of(17, 0), miles = false, hour24 = true)
        assertEquals("Onderweg naar huis, Oakvale, nog [afstand], rond [tijd].", MessagePlaceholders.fill(text, MessagePlaceholders.preview(partial, marks)))
    }
}

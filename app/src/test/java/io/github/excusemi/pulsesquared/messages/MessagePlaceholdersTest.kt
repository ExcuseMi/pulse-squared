package io.github.excusemi.pulsesquared.messages

import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** {near} and {distance}: the area (a place of the person's, else the town), never the street; a missing one drops its clause. */
class MessagePlaceholdersTest {
    private val home = Place(PhonePlaces.HOME_ID, "Home", 52.3700, 4.8900, 150)
    private val office = Place("area:1", "Office", 52.3743, 4.8774, 300)
    private val places = listOf(home, office)
    private val text = "On my way home, {near}, about {distance} away."

    @Test fun insideAnAreaItsNameIsTheArea() {
        assertEquals("Office", MessagePlaceholders.near(52.3747, 4.8776, places, "home", AreaName("Sampletown", "Old Town")))
        assertEquals("home", MessagePlaceholders.near(52.3701, 4.8901, places, "home", null))
        assertEquals(1.0, MessagePlaceholders.distanceKm(52.3747, 4.8776, home.lat, home.lon), 0.05)
        val v = MessagePlaceholders.values(Whereabouts("Office", 1.0), miles = false, locale = Locale.UK)
        assertEquals("On my way home, Office, about 1.0 km away.", MessagePlaceholders.fill(text, v))
    }

    @Test fun outsideThePlacesTheTownOrDistrictOnly() {
        assertEquals("Sampletown", MessagePlaceholders.near(52.5, 5.1, places, "home", AreaName("Sampletown", "Old Town")))
        assertEquals("Old Town", MessagePlaceholders.near(52.5, 5.1, places, "home", AreaName(null, "Old Town")))
        assertNull(MessagePlaceholders.near(52.5, 5.1, places, "home", AreaName(" ", null)))
        // No street, number or coordinates: only these two names are ever read.
        val v = MessagePlaceholders.values(Whereabouts("Sampletown", 12.4), miles = false, locale = Locale.UK)
        assertEquals("On my way home, Sampletown, about 12 km away.", MessagePlaceholders.fill(text, v))
    }

    @Test fun noFixLeavesTheClausesOutAndTheSentenceReadable() {
        val none = MessagePlaceholders.values(null, false)
        assertEquals("On my way home.", MessagePlaceholders.fill(text, none))
        // A known distance without a town: only {near}'s clause goes.
        val noTown = MessagePlaceholders.values(Whereabouts(null, 3.2), false, Locale.UK)
        assertEquals("On my way home, about 3.2 km away.", MessagePlaceholders.fill(text, noTown))
        assertEquals("Plain text, no placeholders.", MessagePlaceholders.fill("Plain text, no placeholders.", none))
    }

    /** "{eta}" (the arrival time, no longer a placeholder) or any other unknown one is never sent as typed: its clause goes. */
    @Test fun anUnknownPlaceholderDropsItsClause() {
        val v = MessagePlaceholders.values(Whereabouts("Sampletown", 12.4), false, Locale.UK)
        assertEquals("Leaving now. See you", MessagePlaceholders.fill("Leaving now. Home by {eta}. See you", v))
        assertEquals("On my way, about 12 km away.", MessagePlaceholders.fill("On my way, about {distance} away, home at {eta}.", v))
        assertEquals("Back soon.", MessagePlaceholders.fill("{eta}, back soon.", emptyMap()))
        assertEquals("", MessagePlaceholders.fill("Home at {eta}.", v))
        assertTrue(MessagePlaceholders.uses("Home at {eta}."))
        // A web body's "{text}" is the message, kept for the web link; JSON braces are no placeholders.
        assertEquals("""{"msg":"{text}"}""", MessagePlaceholders.fill("""{"msg":"{text}"}""", v, setOf("text")))
        assertFalse(MessagePlaceholders.uses("""{"msg":"{text}"}""", setOf("text")))
    }

    @Test fun miles() {
        assertEquals("2.0 mi", MessagePlaceholders.distanceText(3.2, miles = true, locale = Locale.US))
        assertEquals("12 mi", MessagePlaceholders.distanceText(20.0, miles = true, locale = Locale.US))
        assertEquals("800 m", MessagePlaceholders.distanceText(0.8, miles = false))
        assertEquals("3,2 km", MessagePlaceholders.distanceText(3.2, miles = false, locale = Locale.forLanguageTag("nl-BE")))
    }

    private fun channel(sent: MutableList<OutMessage>) = object : MessageChannel {
        override val id = "sms"
        override val label = "SMS"
        override val logLabel = "SMS"
        override val kind = ChannelKind.SMS
        override suspend fun send(message: OutMessage): SendResult { sent += message; return SendResult.Sent }
    }

    @Test fun theStepFillsThemWhenSendingAndTheLogSaysHowWithoutTheText() = runBlocking {
        val sent = mutableListOf<OutMessage>()
        val lines = mutableListOf<String>()
        val ch = channel(sent)
        var values: Map<String, String>? = MessagePlaceholders.values(Whereabouts("Sampletown", 12.4), false, Locale.UK)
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

    /** A text written with {eta}: that part is left out, never sent as "{eta}"; the location is not asked for it alone. */
    @Test fun aKeptEtaIsLeftOutWhenSending() = runBlocking {
        val sent = mutableListOf<OutMessage>()
        val lines = mutableListOf<String>()
        var asked = 0
        val send = MessageSend({ channel(sent) }, { null }, { true }, { lines += it }, { asked++; MessagePlaceholders.values(Whereabouts("Sampletown", 3.2), false, Locale.UK) })
        val base = mapOf(MessageStep.CHANNEL to "sms", MessageStep.TO to "+32 470 12 34 56")
        send.run(base + (MessageStep.TEXT to "On my way, {distance} to go, home at {eta}."), "Watch button")
        assertEquals("On my way, 3.2 km to go.", sent.last().text)
        assertTrue(lines.last(), lines.last().contains("eta left out (not known)"))
        send.run(base + (MessageStep.TEXT to "Leaving now, home at {eta}."), "Watch button")
        assertEquals("Leaving now.", sent.last().text)
        assertEquals(1, asked)
        assertFalse(sent.any { "{" in it.text })
    }

    /** Each step keeps its own place: the morning one to Work, the night one to Home, none kept still Home. */
    @Test fun twoStepsKeepTheirOwnPlaceForTheDistance() = runBlocking {
        val sent = mutableListOf<OutMessage>()
        val asked = mutableListOf<String?>()
        // 10 km north of Home's centre; Work 4 km north of Home.
        val fix = 52.3700 + 10 / 111.2 to 4.8900
        val work = Place("area:work", "Work", 52.3700 + 4 / 111.2, 4.8900, 300)
        val all = listOf(home, work)
        val send = MessageSend({ channel(sent) }, { null }, { true }, {}, { zone ->
            asked += zone
            MessagesRunner.placeholderValues(MessagesRunner.PlaceholderInputs(fix, MessagesRunner.zoneOf(all, zone), null, locale = Locale.UK), null)
        })
        val base = mapOf(MessageStep.CHANNEL to "sms", MessageStep.TO to "+32 470 12 34 56", MessageStep.TEXT to "Still {distance} to go.")
        val boss = base + (MessageStep.ZONE to work.id)
        val partner = base + (MessageStep.ZONE to PhonePlaces.HOME_ID)
        send.run(boss, "Morning")
        send.run(partner, "Night")
        send.run(base, "Older step")
        assertEquals(listOf("Still 6.0 km to go.", "Still 10 km to go.", "Still 10 km to go."), sent.map { it.text })
        assertEquals(listOf(work.id, PhonePlaces.HOME_ID, null), asked)
    }

    /** The distance is to the picked place's centre; a removed place or none reads as Home; no Home: no distance. */
    @Test fun theDistanceToAnArea() {
        val work = Place("area:work", "Work", 52.0, 5.0, 500)
        val all = listOf(home, work)
        assertEquals(work, MessagesRunner.zoneOf(all, work.id))
        assertEquals(home, MessagesRunner.zoneOf(all, null))
        assertEquals(home, MessagesRunner.zoneOf(all, "area:gone"))
        assertNull(MessagesRunner.zoneOf(listOf(work), null))
        val lines = mutableListOf<String>()
        val v = MessagesRunner.placeholderValues(MessagesRunner.PlaceholderInputs(52.03 to 5.0, work, "Utrecht", locale = Locale.UK), lines::add)!!
        assertEquals("3.3 km", v[MessagePlaceholders.DISTANCE])
        // The log says "a place" for an area, never its name.
        assertEquals("Message placeholders: 3.3 km straight to a place", lines.single())
        val none = MessagesRunner.placeholderValues(MessagesRunner.PlaceholderInputs(52.03 to 5.0, null, "Utrecht"), lines::add)!!
        assertEquals("", none[MessagePlaceholders.DISTANCE])
        assertEquals("Message placeholders: no place set: no distance", lines.last())
    }

    /** The preview: the real values where the phone knows them, marks for the rest, never a made-up area. */
    @Test fun previewUsesRealValuesElseMarks() {
        val marks = mapOf("near" to "[buurt]", "distance" to "[afstand]")
        val text = "Onderweg naar huis, {near}, nog {distance}."
        val known = MessagePlaceholders.values(Whereabouts("Zwembad", 3.2), miles = false, Locale.forLanguageTag("nl"))
        assertEquals("Onderweg naar huis, Zwembad, nog 3,2 km.", MessagePlaceholders.fill(text, MessagePlaceholders.preview(known, marks)))
        // Nothing known (no location yet): each part marked, so nothing reads as real.
        assertEquals("Onderweg naar huis, [buurt], nog [afstand].", MessagePlaceholders.fill(text, MessagePlaceholders.preview(null, marks)))
        // A place known but no Home: the area real, the rest marked.
        val partial = MessagePlaceholders.values(Whereabouts("Oakvale"), miles = false)
        assertEquals("Onderweg naar huis, Oakvale, nog [afstand].", MessagePlaceholders.fill(text, MessagePlaceholders.preview(partial, marks)))
    }
}

package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.notifications.Glance.Input
import io.github.excusemi.pulsesquared.notifications.Glance.Kind
import io.github.excusemi.pulsesquared.notifications.Glance.Shown
import java.time.LocalTime
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two lines the watch's pop-up shows (app field, title field) and the detail text, for each kind of sender. */
class GlanceTest {
    private val own = listOf("Pulse Squared")
    private val inMin: (Int) -> String = { "in $it min" }

    private fun of(kind: Kind, source: String, title: String, text: String) = Glance.of(Input(kind, source, title, text, ownNames = own))

    @Test fun ntfyReleaseNoteShowsTheVersionOnTheSecondLine() {
        val text = "0.1.295: Alert pattern on every notification page, Home Assistant notify, each ntfy topic"
        val s = of(Kind.NTFY, "pulse-squared", "Pulse Squared", text)
        assertEquals("Pulse Squared", s.line1)
        assertTrue(s.line2, s.line2.startsWith("0.1.295: Alert pattern"))
        assertEquals(text, s.text)
    }

    @Test fun ntfyWithoutTitleShowsTheTopicAsAName() {
        assertEquals(Shown("Server alerts", "Backup failed on nas: disk full", ""),
            of(Kind.NTFY, "server-alerts", "", "Backup failed on nas: disk full"))
    }

    @Test fun ntfyTitleFirstAndItsRepeatDropped() {
        val s = of(Kind.NTFY, "home-lab", "Backup failed", "Backup failed: nas disk full at 03:10")
        assertEquals("Backup failed", s.line1)
        assertEquals("nas disk full at 03:10", s.line2)
        // The two lines already say it all: no text that repeats them.
        assertEquals("", s.text)
    }

    @Test fun aTextThatRepeatsTheSecondLineIsSentOnce() {
        // A plugin whose title is its own name: the name on the first line, the message once.
        assertEquals(Shown("Forecast", "Hail at 16:40", ""), of(Kind.PLUGIN, "Forecast", "Forecast", "Hail at 16:40"))
        // A phone app with the same title and text.
        val out = Glance.phone(phone(NotificationType.GENERIC, "Forecast", "Hail at 16:40", "Hail at 16:40"), null, own)
        assertEquals("Forecast", out.app)
        assertEquals("Hail at 16:40", out.title)
        assertEquals("", out.text)
        // A text that starts with the whole second line keeps only what follows it.
        assertEquals("", Glance.once("Hail at 16:40", "Forecast", "Hail at 16:40", whole = true))
        assertEquals("until 17:00", Glance.once("Hail at 16:40: until 17:00", "Forecast", "Hail at 16:40", whole = true))
        // A second line cut on the watch's size: the text stays whole.
        assertEquals("Hail at 16:40: until 17:00", Glance.once("Hail at 16:40: until 17:00", "Forecast", "Hail at 16:40", whole = false))
        assertEquals("Wind from the west", Glance.once("Wind from the west", "Forecast", "Hail at 16:40", whole = true))
    }

    @Test fun ntfyBodyStartingWithTheTopicLosesIt() {
        assertEquals("0.1.296 is out", of(Kind.NTFY, "pulse-squared", "", "Pulse Squared 0.1.296 is out").line2)
    }

    @Test fun emailSenderFirstSubjectWithoutReplyMarks() {
        val s = of(Kind.EMAIL, "Work", "Anna de Vries", "Re: Fwd: Invoice 2026-114 due 12 Dec")
        assertEquals("Anna de Vries", s.line1)
        assertEquals("Invoice 2026-114 due 12 Dec", s.line2)
        assertEquals("Re: Fwd: Invoice 2026-114 due 12 Dec", s.text)
    }

    @Test fun whatsAppPersonFirstNotTheApp() {
        val n = phone(NotificationType.MESSAGE, "WhatsApp", "Mom", "Dinner at 7?")
        val out = Glance.phone(n, Who("Mom", false, null, "Mom\nDinner at 7?", named = true), own)
        assertEquals("Mom", out.app)
        assertEquals("Dinner at 7?", out.title)
        assertEquals("", out.text)
        assertEquals("key-1", out.key)
    }

    @Test fun whatsAppGroupNameFirstThenWhoWrote() {
        val n = phone(NotificationType.MESSAGE, "WhatsApp", "Family", "Dinner at 7?")
        val out = Glance.phone(n, Who("Mom", true, "Family", "", named = true), own)
        assertEquals("Family", out.app)
        assertEquals("Mom: Dinner at 7?", out.title)
        assertEquals("", out.text)
    }

    @Test fun whatsAppGroupWhoseTextAlreadyNamesTheSender() {
        val n = phone(NotificationType.MESSAGE, "WhatsApp", "Family: Mom", "Mom: Dinner at 7?")
        val out = Glance.phone(n, Who("Mom", true, "Family", "", named = true), own)
        assertEquals("Family", out.app)
        assertEquals("Mom: Dinner at 7?", out.title)
    }

    @Test fun theAppNameComesBeforeAChatsPersonOrGroupOnlyWhenOn() {
        val chat = phone(NotificationType.MESSAGE, "Signal", "Anna", "Dinner at 7?")
        val anna = Who("Anna", false, null, "", named = true)
        val off = Glance.phone(chat, anna, own)
        val on = Glance.phone(chat, anna, own, appName = true)
        assertEquals("Anna", off.app)
        // Only the first line differs.
        assertEquals(off.copy(app = "Signal: Anna"), on)
        val group = Glance.phone(phone(NotificationType.MESSAGE, "Signal", "Family", "Dinner at 7?"), Who("Anna", true, "Family", "", named = true), own, appName = true)
        assertEquals("Signal: Family", group.app)
        assertEquals("Anna: Dinner at 7?", group.title)
        // An app Android gives no message type, that names the person.
        assertEquals("Chatty: Anna", Glance.phone(phone(NotificationType.GENERIC, "Chatty", "Anna", "Hi"), anna, own, appName = true).app)
    }

    @Test fun anEmailStartsWithItsAppWhenAsked() {
        val mail = phone(NotificationType.EMAIL_SMS, "FairEmail", "Anna", "Re: Dinner at 7?")
        val who = Who("Anna", false, null, "", named = false)
        val off = Glance.phone(mail, who, own)
        assertEquals("Anna", off.app)
        // Only the first line differs.
        assertEquals(off.copy(app = "FairEmail: Anna"), Glance.phone(mail, who, own, appName = true))
        // One without a sender shows its app already.
        val bare = phone(NotificationType.EMAIL_SMS, "FairEmail", "", "3 new emails")
        assertEquals(Glance.phone(bare, null, own), Glance.phone(bare, null, own, appName = true))
    }

    @Test fun theAppNameIsNotSaidTwice() {
        fun line1(app: String, title: String) = Glance.phone(phone(NotificationType.MESSAGE, app, title, "Hi"), Who(title, false, null, "", named = true), own, appName = true).app
        assertEquals("Signal news", line1("Signal", "Signal news"))
        assertEquals("Signal", line1("Signal", "Signal"))
        assertEquals("a part of a word is not the name", "Ann: Anna", line1("Ann", "Anna"))
        // A message that names no one shows its app already.
        assertEquals("Signal", Glance.phone(phone(NotificationType.MESSAGE, "Signal", "", "Hi"), null, own, appName = true).app)
    }

    @Test fun callsEventsAndAppsThatNameNoOneKeepTheirFormWithTheAppName() {
        val anna = Who("Anna", false, null, "", named = true)
        for (t in listOf(NotificationType.PHONE_CALL, NotificationType.PHONE_CALL_URGENT, NotificationType.EMAIL, NotificationType.CALENDAR)) {
            val n = phone(t, "Example", "Anna", "Hello there")
            assertEquals("$t", Glance.phone(n, anna, own), Glance.phone(n, anna, own, appName = true))
        }
        val bank = phone(NotificationType.GENERIC, "Bank", "Payment received", "25.00")
        assertEquals(Glance.phone(bank, null, own), Glance.phone(bank, null, own, appName = true))
    }

    @Test fun theAppNameAndALongNameAreCutOnWholeCharacters() {
        val name = "é".repeat(30)
        val line = Glance.phone(phone(NotificationType.MESSAGE, "Signal", name, "Hi"), Who(name, false, null, "", named = true), own, appName = true).app
        assertEquals("Signal: " + "é".repeat(16), line)
        assertEquals(Glance.LINE_BYTES, line.toByteArray().size)
    }

    @Test fun phoneMailAppSenderFirst() {
        val n = phone(NotificationType.EMAIL_SMS, "Gmail", "Anna de Vries", "RE: Meeting moved to 15:00")
        val out = Glance.phone(n, Who("Anna de Vries", false, null, "", named = false), own)
        assertEquals("Anna de Vries", out.app)
        assertEquals("Meeting moved to 15:00", out.title)
    }

    @Test fun phoneAppNamingNoOneKeepsItsName() {
        val n = phone(NotificationType.GENERIC, "Bank", "Payment received", "€25.00 from J. Jansen")
        val out = Glance.phone(n, Who("Payment received", false, null, "", named = false), own)
        assertEquals("Bank", out.app)
        assertEquals("Payment received", out.title)
        assertEquals("€25.00 from J. Jansen", out.text)
    }

    @Test fun calendarEventFirstThenInMinutes() {
        val s = Glance.of(Input(Kind.CALENDAR, "Work", "Dentist", "14:30 · Main St 4", now = LocalTime.of(14, 20, 31), inMinutes = inMin))
        assertEquals(Shown("Dentist", "in 10 min · 14:30 · Main St 4", "14:30 · Main St 4"), s)
    }

    @Test fun calendarTwelveHourClockAndFarAheadOrAllDay() {
        assertEquals("in 45 min · 2:30 PM", Glance.soon("2:30 PM", LocalTime.of(13, 45), inMin))
        assertEquals("14:30 · Main St 4", Glance.soon("14:30 · Main St 4", LocalTime.of(8, 0), inMin))
        assertEquals("Tomorrow", Glance.soon("Tomorrow", LocalTime.of(20, 0), inMin))
        assertEquals("in 40 min · 00:30", Glance.soon("00:30", LocalTime.of(23, 50), inMin))
    }

    @Test fun rainStartsOnTheFirstLine() {
        assertEquals(Shown("Rain from 14:15", "Weather", ""), of(Kind.WEATHER, "Weather", "Weather", "Rain from 14:15"))
        val nl = of(Kind.WEATHER, "Weer", "Weer", "Regen vanaf 14:15 tot 15:30")
        assertEquals("Regen vanaf", nl.line1)
        assertEquals("14:15 tot 15:30", nl.line2)
        // The two lines say it all: the text is not sent a second time.
        assertEquals("", nl.text)
    }

    @Test fun pollenKeepsItsOwnTitle() {
        assertEquals(Shown("Pollen", "High birch pollen today", ""), of(Kind.WEATHER, "Weather", "Pollen", "High birch pollen today"))
    }

    @Test fun homeAssistantTitleElseItsName() {
        assertEquals(Shown("Laundry", "Washing machine done", ""), of(Kind.PLUGIN, "Home Assistant", "Laundry", "Washing machine done"))
        assertEquals(Shown("Home Assistant", "Washing machine done", ""), of(Kind.PLUGIN, "Home Assistant", "", "Washing machine done"))
        assertEquals("Washing machine done", of(Kind.PLUGIN, "Home Assistant", "Home Assistant", "Washing machine done").line2)
    }

    @Test fun duplicateTitleAndTextSaidOnce() {
        assertEquals(Shown("Front door open", "Home Assistant", ""), of(Kind.PLUGIN, "Home Assistant", "Front door open", "Front door open"))
    }

    @Test fun healthTitleFirstNotTheAppName() {
        val s = of(Kind.HEALTH, "Pulse Squared", "Resting HR high", "62 bpm, 8 above your usual")
        assertEquals(Shown("Resting HR high", "62 bpm, 8 above your usual", ""), s)
    }

    @Test fun whitespaceNewlinesAndBoilerplate() {
        val s = of(Kind.NTFY, "nas", "Notification: Disk", "Notification:\n  sda   at 92 %\n\nclean up")
        assertEquals("Disk", s.line1)
        assertEquals("sda at 92 % clean up", s.line2)
    }

    @Test fun linesKeepTheWatchFieldSize() {
        val s = of(Kind.PLUGIN, "Home Assistant", "Ä".repeat(30), "é".repeat(300))
        assertTrue(s.line1.toByteArray().size <= Glance.LINE_BYTES)
        assertTrue(s.line2.toByteArray().size <= Glance.LINE_BYTES)
        val n = Glance.apply(phone(NotificationType.GENERIC, "x", "", ""), Input(Kind.PLUGIN, "Home Assistant", "t", "é".repeat(300)))
        assertTrue(n.text.toByteArray().size <= 193)
    }

    @Test fun prettyTopic() {
        assertEquals("Pulse squared", Glance.pretty("pulse-squared"))
        assertEquals("My Alerts", Glance.pretty("My Alerts"))
        assertEquals("Home lab", Glance.pretty("home_lab"))
    }

    @Test fun builtInProvidersKind() {
        assertEquals(Kind.NTFY, Glance.kindOf("app:ntfy"))
        assertEquals(Kind.EMAIL, Glance.kindOf("app:email"))
        assertEquals(Kind.WEATHER, Glance.kindOf("js:weather"))
        assertEquals(Kind.ROUTINE, Glance.kindOf("app:automations"))
        assertEquals(Kind.PLUGIN, Glance.kindOf("plugin:homeassistant"))
    }

    private fun phone(type: NotificationType, app: String, title: String, text: String) =
        AppNotification(type, "20261203T101500", app, title, text, key = "key-1")
}

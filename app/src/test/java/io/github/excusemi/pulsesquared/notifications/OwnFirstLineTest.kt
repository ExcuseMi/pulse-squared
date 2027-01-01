package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.plugins.buzzNote
import io.github.excusemi.pulsesquared.routine.live.AppActions
import io.github.excusemi.pulsesquared.testnotification.TestNotificationForm
import io.github.excusemi.pulsesquared.testnotification.toSend
import io.github.excusemi.pulsesquared.ui.patterns.PatternTry
import io.github.excusemi.pulsesquared.wakeup.WatchBuzzText
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The watch's list shows only the start of a message's first line: what it is, never "Pulse Squared". */
@RunWith(RobolectricTestRunner::class)
class OwnFirstLineTest {
    private val c: Context get() = ApplicationProvider.getApplicationContext()
    private val app: String get() = c.getString(R.string.app_name)

    private fun check(what: String, n: AppNotification, title: String, text: String?) {
        assertEquals(what, Glance.cut(title, Glance.LINE_BYTES), n.app)
        if (text != null) assertEquals(what, Glance.cut(text, Glance.LINE_BYTES), n.title)
        else assertTrue("$what: ${n.title}", Regex("\\d\\d:\\d\\d").matches(n.title))
        for (line in listOf(n.app, n.title)) assertTrue("$what fits: $line", line.isNotBlank() && line.toByteArray().size <= Glance.LINE_BYTES)
        assertFalse("$what: ${n.app}", n.app.startsWith("Pulse"))
        // All of a text that is cut on its line stays in the detail view.
        if (text != null && text.toByteArray().size > Glance.LINE_BYTES) assertEquals(what, text, n.text)
    }

    private fun buzz(title: String, text: String) = buzzNote(c, 7, title, text).also {
        assertEquals(7, it.id)
        assertEquals(NotificationType.PHONE_CALL, it.type)
    }

    private fun everySender(wakeUp: String) {
        for (kind in WatchBuzzText.Kind.entries) {
            val (title, text) = WatchBuzzText.of(c, kind, "07:00")
            check("wake-up $kind", buzz(title, text), title, text)
        }
        assertEquals(wakeUp, WatchBuzzText.of(c, WatchBuzzText.Kind.ALARM, "07:00").let { buzz(it.first, it.second).app }.take(wakeUp.length))
        for (id in listOf(R.string.zones_alert_high, R.string.zones_alert_low)) {
            val text = c.getString(id, 150, 4, 3)
            check("zone alert", buzz(c.getString(R.string.zones_alert_title), text), c.getString(R.string.zones_alert_title), text)
        }
        check("routine buzz", buzz(AppActions.buzzTitle(c, "Medicine"), ""), "Medicine", null)
        check("routine buzz without a name", buzz(AppActions.buzzTitle(c, ""), ""), c.getString(R.string.bind_provider), null)
        for ((result, action) in listOf(R.string.photo_buzz_saved to R.string.photo_action, R.string.photo_buzz_failed to R.string.photo_action,
            R.string.torch_buzz_failed to R.string.torch_action, R.string.msg_buzz_sent to R.string.bind_act_send, R.string.msg_buzz_failed to R.string.bind_act_send))
            check(c.getString(result), buzz(c.getString(result), c.getString(action)), c.getString(result), c.getString(action))
    }

    private fun fields(n: AppNotification) = listOf(n.app, n.title, n.text)

    /** What the test messages send: first line, title and text all filled, so Full shows more than Simple. */
    private fun tests(buzz: List<String>, ring: List<String>, form: List<String>) {
        fun tried(id: String) = PatternTry.message(c.resources, BuzzPattern.DEFAULTS.first { it.id == id })
        assertEquals(buzz, fields(tried(BuzzPattern.NORMAL)))
        assertEquals(ring, fields(tried(BuzzPattern.RING)))
        assertEquals(form, fields(TestNotificationForm(app = app, title = c.getString(R.string.testnotif_default_title),
            text = c.getString(R.string.testnotif_default_text)).toSend(c).build()))
    }

    @Test @Config(qualifiers = "en") fun theTestMessagesFillEveryLine() = tests(
        listOf("Buzz", "Test message", "One short buzz. This is the text."),
        listOf("Ring like a call", "Test message", "Up to 20 seconds, the Light button stops it. Beeps too with the sound on for calls"),
        listOf("Test", "Message", "A test notification from the app."))
    @Test @Config(qualifiers = "nl") fun theTestMessagesFillEveryLineInDutch() = tests(
        listOf("Trillen", "Testbericht", "Trilt één keer kort. Dit is de tekst."),
        listOf("Overgaan als een oproep", "Testbericht", "Tot 20 seconden, de lichtknop stopt het. Piept ook met het geluid voor oproepen aan"),
        listOf("Test", "Bericht", "Een testmelding van de app."))
    @Test @Config(qualifiers = "de") fun theTestMessagesFillEveryLineInGerman() = tests(
        listOf("Vibrieren", "Testnachricht", "Vibriert einmal kurz. Das ist der Text."),
        listOf("Klingeln wie ein Anruf", "Testnachricht", "Bis zu 20 Sekunden, die Lichttaste beendet es. Piept auch, wenn der Ton für Anrufe an ist"),
        listOf("Test", "Nachricht", "Eine Testbenachrichtigung aus der App."))

    @Test @Config(qualifiers = "en") fun english() = everySender("Wake-up 07:00")
    @Test @Config(qualifiers = "nl") fun dutch() = everySender("Wekker 07:00")
    @Test @Config(qualifiers = "de") fun german() = everySender("Weckalarm 07:00")

    /** A wake-up buzz is the frame it was: only its texts moved up a line. */
    @Test fun aWakeUpBuzzsFrameIsTheSameButForItsTexts() {
        val (title, text) = WatchBuzzText.of(c, WatchBuzzText.Kind.ALARM, "07:00")
        fun frame(n: AppNotification) = org.avmedia.gshockapi.io.AppNotificationIO.encodeNotificationPacket(n).toList()
        val now = buzz(title, text)
        // As main made it: the app's name, the title, the text.
        val before = AppNotification.create(NotificationType.PHONE_CALL, now.timestamp, app, title, text).copy(id = 7)
        fun head(n: AppNotification) = frame(n).let { f -> f.take(f.size - listOf(n.app, n.title, n.shortText, n.text).sumOf { it.toByteArray().size + 2 }) }
        assertTrue(head(now).size >= 20)
        assertEquals(head(before), head(now))
        assertEquals(frame(before.copy(app = now.app, title = now.title, text = now.text)), frame(now))
    }

    private fun lines(title: String, text: String) = Glance.own(NotificationType.GENERIC, title, text, "Pulse Squared", timestamp = "20261231T143005").let { listOf(it.app, it.title) }

    @Test fun theAppsNameOnlyWhenThereIsNothingElse() {
        assertEquals(listOf("Pulse Squared", "14:30"), lines("", " "))
        assertEquals(listOf("Pulse Squared", "14:30"), lines("Pulse Squared", ""))
        assertEquals(listOf("Drink water", "14:30"), lines("Pulse Squared", "Drink water"))
        assertEquals(listOf("Drink water", "14:30"), lines("", "Drink water"))
        assertEquals("the same words once", listOf("Drink water", "14:30"), lines("Drink water", "drink water"))
    }

    @Test fun aLongLineIsCutOnWholeCharacters() {
        val (first, second) = lines("\u00e9".repeat(30), "\ud83d\ude00".repeat(15))
        assertEquals("\u00e9".repeat(20), first)
        assertEquals("\ud83d\ude00".repeat(10), second)
    }
}

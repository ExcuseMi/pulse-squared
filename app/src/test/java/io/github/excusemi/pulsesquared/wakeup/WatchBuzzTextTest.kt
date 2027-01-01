package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Owner 12-19: "never again that the alarm goes off and it is not visible on the watch, even for the awake check".
 * Every wake-up and awake-check buzz entry has a title and a text, in English, Dutch and German, that say what it is and to
 * use the phone, and fit the watch's fields (title 40 bytes, text 250: the GBX-H5600's 0x3D 30 answer).
 */
@RunWith(RobolectricTestRunner::class)
class WatchBuzzTextTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun check(phone: String, time: String) {
        for (kind in WatchBuzzText.Kind.entries) {
            val (title, text) = WatchBuzzText.of(context, kind, time)
            assertTrue("$kind title", title.isNotBlank())
            assertTrue("$kind text", text.isNotBlank())
            // The watch may show only the title: it names the phone as the way to answer or stop.
            assertTrue("$kind title says what to do: $title", phone in title)
            assertTrue("$kind title fits: $title", title.toByteArray(Charsets.UTF_8).size <= 40)
            assertTrue("$kind text fits", text.toByteArray(Charsets.UTF_8).size <= 250)
        }
        // The alarm's buzzes name its time.
        assertTrue(time in WatchBuzzText.of(context, WatchBuzzText.Kind.ALARM, time).first)
        assertTrue(time in WatchBuzzText.of(context, WatchBuzzText.Kind.LOUD, time).first)
    }

    @Test @Config(qualifiers = "en") fun english() {
        check("phone", "23:00")
        assertEquals("Are you awake? Answer on your phone", WatchBuzzText.of(context, WatchBuzzText.Kind.ASK, "").first)
        assertEquals("Wake-up 11:00: stop on your phone", WatchBuzzText.of(context, WatchBuzzText.Kind.ALARM, "11:00").first)
    }

    @Test @Config(qualifiers = "nl") fun dutch() {
        check("telefoon", "11:00")
        assertEquals("Ben je wakker? Antwoord op je telefoon", WatchBuzzText.of(context, WatchBuzzText.Kind.ASK, "").first)
        assertEquals("Wekker 11:00: stop op je telefoon", WatchBuzzText.of(context, WatchBuzzText.Kind.ALARM, "11:00").first)
    }

    /** The titles fit with their two byte letters. */
    @Test @Config(qualifiers = "de") fun german() {
        check("Telefon", "11:00")
        assertEquals("Bist du wach? Am Telefon antworten", WatchBuzzText.of(context, WatchBuzzText.Kind.ASK, "").first)
        assertEquals("Weckalarm 11:00: am Telefon stoppen", WatchBuzzText.of(context, WatchBuzzText.Kind.ALARM, "11:00").first)
    }

    /** Hebrew and Thai phones: the time stays 24 h ASCII and the title fits, or drops the time. */
    private fun otherLanguage(locale: java.util.Locale) {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(locale)
            val time = WatchBuzzText.time(Instant.parse("2026-12-19T22:05:00Z"), java.time.ZoneOffset.UTC)
            assertEquals("22:05", time)
            check("phone", time)
            // A long local time (a day-half word in Thai) never pushes the title past the field: no time then.
            val long = "\u0E2B\u0E25\u0E31\u0E07\u0E40\u0E17\u0E35\u0E48\u0E22\u0E07 10:05"
            val title = WatchBuzzText.of(context, WatchBuzzText.Kind.ALARM, long).first
            assertTrue(title.toByteArray(Charsets.UTF_8).size <= WatchBuzzText.TITLE_BYTES)
            assertEquals(context.getString(io.github.excusemi.pulsesquared.R.string.wakeup_watch_title_alarm_short), title)
        } finally { java.util.Locale.setDefault(before) }
    }

    @Test @Config(qualifiers = "iw") fun hebrew() = otherLanguage(java.util.Locale.forLanguageTag("he-IL"))

    @Test @Config(qualifiers = "th") fun thai() = otherLanguage(java.util.Locale.forLanguageTag("th-TH-u-nu-thai"))

    /**
     * A ring's pop-up shows the app field, then the start of the title: the first says what it is (the alarm with its
     * time), the second what to do, starting with it, on the phone. Short: one write.
     */
    private fun ringLines(phone: String, alarm: String, lines: Map<WatchBuzzText.Kind, Pair<String, String>>) {
        for (kind in WatchBuzzText.Kind.entries) {
            val (line1, line2) = WatchBuzzText.ringLines(context, kind, "11:00")
            assertTrue("$kind $line1", line1.isNotBlank() && line1.toByteArray(Charsets.UTF_8).size <= WatchBuzzText.RING_LINE_BYTES)
            assertTrue("$kind $line2", phone in line2 && line2.toByteArray(Charsets.UTF_8).size <= 24)
            lines[kind]?.let { assertEquals(it, line1 to line2) }
        }
        for (kind in listOf(WatchBuzzText.Kind.ALARM, WatchBuzzText.Kind.LOUD)) assertEquals("$alarm 11:00", WatchBuzzText.ringLines(context, kind, "11:00").first)
        // A time that does not fit the line: the alarm without it.
        assertEquals(alarm, WatchBuzzText.ringLines(context, WatchBuzzText.Kind.ALARM, "11:00 in the morning").first)
    }

    @Test @Config(qualifiers = "en") fun ringLinesEnglish() = ringLines("phone", "Wake-up", mapOf(
        WatchBuzzText.Kind.ALARM to ("Wake-up 11:00" to "Stop on your phone"), WatchBuzzText.Kind.AGAIN to ("Are you awake?" to "Answer on your phone"),
        WatchBuzzText.Kind.STILL_IN_BED to ("Still in bed?" to "Stop on your phone")))

    @Test @Config(qualifiers = "nl") fun ringLinesDutch() = ringLines("telefoon", "Wekker", mapOf(
        WatchBuzzText.Kind.ALARM to ("Wekker 11:00" to "Stop op je telefoon"), WatchBuzzText.Kind.AGAIN to ("Ben je wakker?" to "Antwoord op je telefoon"),
        WatchBuzzText.Kind.STILL_IN_BED to ("Nog in bed?" to "Stop op je telefoon")))

    @Test @Config(qualifiers = "de") fun ringLinesGerman() = ringLines("Telefon", "Weckalarm", mapOf(
        WatchBuzzText.Kind.ALARM to ("Weckalarm 11:00" to "Stopp am Telefon"), WatchBuzzText.Kind.AGAIN to ("Bist du wach?" to "Antwort am Telefon"),
        WatchBuzzText.Kind.STILL_IN_BED to ("Noch im Bett?" to "Stopp am Telefon")))

    @Test fun eachStateHasItsKind() {
        val alarm = Instant.parse("2026-12-19T10:00:00Z")
        assertEquals(WatchBuzzText.Kind.ALARM, WatchBuzzText.buzzing(WakeState.Buzzing(alarm, alarm, phone = true)))
        // Again after an unanswered question: not "Wake-up 11:00" as the first buzz, it asks.
        assertEquals(WatchBuzzText.Kind.AGAIN, WatchBuzzText.buzzing(WakeState.Buzzing(alarm, alarm, phone = true, awakeUntil = alarm.plusSeconds(3600))))
        assertEquals(WatchBuzzText.Kind.LOUD, WatchBuzzText.ringing(WakeState.Ringing(alarm, alarm, WakeUpProof.Sum(1, 2), 0, loud = true)))
        assertEquals(WatchBuzzText.Kind.STILL_IN_BED, WatchBuzzText.ringing(WakeState.Ringing(alarm, alarm, WakeUpProof.Sum(1, 2), 0, stillInBed = true)))
    }

    @Test fun everyBuzzOfTheServiceTakesItsTextFromHere() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/wakeup/WakeUpService.kt").readText()
        val uses = Regex("""WatchWakeUpBuzz\.using\(hub, ([^)]*)\)""").findAll(src).map { it.groupValues[1] }.toList()
        assertEquals(4, uses.size)
        // The question also hears when its text is on the watch.
        // The question also hears when its text is on the watch; the alarm and the phone's ring have their two lines as a ring.
        uses.forEach { assertEquals("title, text", it.removeSuffix(", onShown = shown").removeSuffix(", rings = rings")) }
        assertEquals(2, uses.count { it.endsWith(", rings = rings") })
        assertEquals(2, Regex("""val rings = WatchBuzzText\.ringLines\(this, WatchBuzzText\.(ringing|buzzing)\(s\), WatchBuzzText\.time\(s\.alarm\)\)""").findAll(src).count())
        assertEquals(4, Regex("""WatchBuzzText\.of\(""").findAll(src).count())
    }
}

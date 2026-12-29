package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The one line of a morning and its steps, in plain words, English and Dutch. */
@RunWith(RobolectricTestRunner::class)
class MorningTextTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val alarm = Instant.parse("2026-11-29T08:00:00Z")
    private val utc = ZoneOffset.UTC
    private fun s(min: Long, what: MorningWhat, n: Int = 0) = MorningStep(alarm + Duration.ofMinutes(min), what, n)

    private val today = Morning(alarm, listOf(s(0, MorningWhat.BUZZED), s(5, MorningWhat.PHONE_RANG), s(6, MorningWhat.SUM_INSTEAD),
        s(12, MorningWhat.TURNED_OFF), s(12, MorningWhat.NO_SIGN)))

    @Test fun todaysMorning() {
        assertEquals("Rang 08:00 on the watch, then 08:05 on the phone, turned off 08:12 by holding the button, without the stop task, no sign of getting up",
            MorningText.line(context, today, true, utc))
        assertEquals(listOf("08:00" to "The watch buzzed", "08:05" to "Not awake after the watch: the phone rang loud",
            "08:06" to "No step counted: a sum stops the alarm instead", "08:12" to "Turned off by holding the button, without the stop task",
            "08:12" to "No sign of getting up"), MorningText.steps(context, today, true, utc))
    }

    @Test fun stepsSnoozesAndTwelveHours() {
        val m = Morning(alarm, listOf(s(0, MorningWhat.RANG), s(1, MorningWhat.SNOOZED), s(10, MorningWhat.RANG_AGAIN), s(11, MorningWhat.PROOF_STEPS, 20), s(11, MorningWhat.UP)))
        assertEquals("Rang 8:00 AM on the phone, snoozed 1 time, stopped 8:11 AM with 20 steps, up 8:11 AM", MorningText.line(context, m, false, utc))
    }

    @Test fun skippedAndProblems() {
        assertEquals("Not rung: holiday", MorningText.line(context, Morning(alarm, listOf(s(0, MorningWhat.SKIPPED_HOLIDAY))), true, utc))
        val m = Morning(alarm, listOf(s(-600, MorningWhat.NOT_WRITTEN), s(0, MorningWhat.BUZZED), s(0, MorningWhat.NO_WATCH), s(3, MorningWhat.STOPPED_WATCH), s(3, MorningWhat.UP)))
        assertEquals("Rang 08:00 on the watch, stopped 08:03 on the watch, up 08:03, the watch's alarms were not written, no watch connected", MorningText.line(context, m, true, utc))
        assertEquals("Not rung: the alarm came too late", MorningText.line(context, Morning(alarm, listOf(s(31, MorningWhat.MISSED))), true, utc))
    }

    @Test fun upBeforeTheAlarm() {
        val m = Morning(alarm, listOf(s(-9, MorningWhat.UP_BEFORE), s(-9, MorningWhat.UP)))
        assertEquals("Not needed: up before the alarm, up 07:51", MorningText.line(context, m, true, utc))
        assertEquals("Up before the alarm, it was not needed and did not ring", MorningText.step(context, m.steps.first()))
    }

    @Test @Config(qualifiers = "nl") fun inDutch() {
        assertEquals("Ging om 08:00 op het horloge, daarna om 08:05 op de telefoon, om 08:12 uitgezet door de knop vast te houden, zonder stoptaak, geen teken van opstaan",
            MorningText.line(context, today, true, utc))
    }
}

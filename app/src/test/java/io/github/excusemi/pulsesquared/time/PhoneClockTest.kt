package io.github.excusemi.pulsesquared.time

import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's clock set or its zone changed: each watch gets the time once, held in the quiet night until it is read. */
class PhoneClockTest {
    @After fun tearDown() {
        NightTime.reset()
        io.github.excusemi.pulsesquared.utils.NightGuard.reset()
    }

    @Test fun aClockSetByHandCountsTheNetworkTimesSmallCorrectionDoesNot() {
        // Set 3 h ahead after 10 min of uptime: the wall clock moved 3 h against the time since boot.
        val moved = PhoneClock.jump(1_000_000L, 50_000L, 1_000_000L + 600_000L + 3 * 3_600_000L, 50_000L + 600_000L)
        assertEquals(3 * 3_600_000L, moved)
        assertTrue(PhoneClock.counts(Intent.ACTION_TIME_CHANGED, moved))
        assertTrue("set back", PhoneClock.counts(Intent.ACTION_TIME_CHANGED, -60_000L))
        assertFalse("network correction", PhoneClock.counts(Intent.ACTION_TIME_CHANGED, 800L))
        assertTrue(PhoneClock.counts(Intent.ACTION_TIMEZONE_CHANGED, 0L))
        assertFalse(PhoneClock.counts(Intent.ACTION_BOOT_COMPLETED, moved))
    }

    @Test fun eachWatchOnceUntilItsSyncSawTheMark() {
        assertFalse("no change yet", PhoneClock.pending(null, null))
        assertTrue(PhoneClock.pending("1700", null))
        assertTrue("an older change", PhoneClock.pending("1800", "1700"))
        assertFalse("synced since", PhoneClock.pending("1800", "1800"))
    }

    @Test fun inTheQuietNightItWaitsAndGoesWithItsReasonOnceTheNightIsRead() {
        val g = io.github.excusemi.pulsesquared.utils.NightGuard
        g.install { null }
        g.log = {}
        g.known = { mapOf("night_start" to "22:00", "night_end" to "09:00") }
        g.date = { java.time.LocalDate.of(2026, 3, 29) }
        g.clock = { java.time.LocalTime.of(2, 30) }
        val lines = ArrayList<String>()
        NightTime.log = { lines += it }
        assertFalse(NightTime.allows(NightTime.Cause.CLOCK_SET, "w1", PhoneClock.REASON))
        assertTrue(lines.single().startsWith("Time: not sent, quiet night: the phone's clock or time zone was changed, it goes once the night is read"))
        assertEquals(PhoneClock.REASON, NightTime.takeHeldWhy("w1"))
        assertNull("once", NightTime.takeHeldWhy("w1"))
        // By day it goes at once.
        g.clock = { java.time.LocalTime.of(14, 0) }
        assertTrue(NightTime.allows(NightTime.Cause.CLOCK_SET, "w1", PhoneClock.REASON))
    }

    /** The paths that send it: the broadcast, each link, the quiet night's end; a sync of any cause settles it. */
    @Test fun wiredIntoTheApp() {
        fun src(p: String) = java.io.File("src/main/java/io/github/excusemi/pulsesquared/$p").readText()
        assertTrue(src("GShockApplication.kt").contains("PhoneClock.install("))
        assertTrue(src("MainEventHandler.kt").substringAfter("private fun afterConnectOn").contains("PhoneClock.sendIfPending("))
        assertTrue(src("time/WatchTime.kt").contains("PhoneClock.synced("))
        assertTrue(src("utils/QuietNight.kt").contains("NightTime.takeHeldWhy("))
    }
}

package io.github.excusemi.pulsesquared.runlocation

import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.runlocation.GpsPower.Check
import io.github.excusemi.pulsesquared.runlocation.GpsPower.Way
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** When a phone GPS workout's start asks about power saving and battery optimisation, and how. */
@RunWith(RobolectricTestRunner::class)
class GpsPowerTest {
    @After fun reset() = GpsPower.promptForTest(null)

    @Test fun powerSavingLimitsUnlessTheLocationModeIsNoChange() {
        assertFalse(Check(false, PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF, false).limitsGps)
        assertFalse(Check(true, PowerManager.LOCATION_MODE_NO_CHANGE, false).limitsGps)
        assertTrue(Check(true, PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF, false).limitsGps)
        assertTrue(Check(true, PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF, false).limitsGps)
        assertTrue(Check(true, PowerManager.LOCATION_MODE_FOREGROUND_ONLY, false).limitsGps)
        assertTrue("unknown mode counts", Check(true, null, false).limitsGps)
    }

    @Test fun dialogInFrontNotificationInTheBackgroundNothingWhenFine() {
        val saving = Check(true, PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF, false)
        assertEquals(Way.DIALOG, GpsPower.way(saving, inFront = true, askedThisSession = false))
        assertEquals(Way.NOTIFICATION, GpsPower.way(saving, inFront = false, askedThisSession = false))
        assertEquals(Way.NONE, GpsPower.way(saving, inFront = true, askedThisSession = true))
        assertEquals(Way.NONE, GpsPower.way(Check(false, null, false), inFront = false, askedThisSession = false))
        assertEquals(Way.NONE, GpsPower.way(Check(true, PowerManager.LOCATION_MODE_NO_CHANGE, false), inFront = true, askedThisSession = false))
    }

    @Test fun batteryOptimisationAloneAsksUntilAllowed() {
        assertEquals(Way.NOTIFICATION, GpsPower.way(Check(false, null, true), inFront = false, askedThisSession = false))
        assertEquals(Way.NONE, GpsPower.way(Check(false, null, false), inFront = false, askedThisSession = false))
    }

    @Test fun keepRunningKeepsThePowerSavingQuestionNotNowClosesAll() {
        GpsPower.promptForTest(Check(true, null, true))
        GpsPower.answered(keepRunning = true)
        assertEquals(Check(true, null, false), GpsPower.prompt.value)
        GpsPower.answered(keepRunning = false)
        assertNull(GpsPower.prompt.value)
        GpsPower.promptForTest(Check(false, null, true))
        GpsPower.answered(keepRunning = true)
        assertNull(GpsPower.prompt.value)
    }

    @Test fun textsInEnglishAndDutch() {
        val ids = listOf(R.string.gps_power_channel, R.string.gps_power_title, R.string.gps_power_notification_title, R.string.gps_power_text,
            R.string.gps_optimised_title, R.string.gps_optimised_text, R.string.gps_power_turn_off, R.string.gps_keep_running,
            R.string.gps_power_not_now, R.string.gps_power_line, R.string.gps_location_notification_title, R.string.gps_location_how,
            R.string.gps_location_open, R.string.phone_distance_notification)
        val en = ApplicationProvider.getApplicationContext<android.content.Context>()
        RuntimeEnvironment.setQualifiers("nl")
        val nl = ApplicationProvider.getApplicationContext<android.content.Context>()
        val nlTexts = ids.map { nl.getString(it) }
        RuntimeEnvironment.setQualifiers("en")
        val enTexts = ids.map { en.getString(it) }
        assertEquals("Power saving is on", enTexts[1])
        assertEquals("Energiebesparing staat aan", nlTexts[1])
        assertEquals("De gps kan stoppen met het scherm uit tijdens je training.", nlTexts[3])
        ids.indices.forEach { i -> assertTrue("${enTexts[i]} not translated", enTexts[i] != nlTexts[i]) }
        (enTexts + nlTexts).forEach { t -> assertFalse(t, t.contains('\u2014')) }
    }

    @Test fun aRefusedStartAsksForLocationAtMostEveryTenMinutes() {
        assertTrue(GpsPower.asksForLocation(5_000L, 0L))
        assertFalse(GpsPower.asksForLocation(5_000L + 9 * 60_000L, 5_000L))
        assertTrue(GpsPower.asksForLocation(5_000L + 10 * 60_000L, 5_000L))
    }

    @Test fun theWorkoutGpsNotificationHasItsOwnChannelAtDefaultImportance() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        PhoneDistanceService.ensureChannel(c)
        val ch = nm.getNotificationChannel("phone_distance_on")
        assertEquals(android.app.NotificationManager.IMPORTANCE_DEFAULT, ch.importance)
        assertNull(ch.sound)
        assertEquals("Workout GPS on", c.getString(R.string.phone_distance_notification))
    }

    @Test fun theNotificationTapAsksForTheLivePageOnce() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        val i = LiveWorkoutOpen.intent(c)
        LiveWorkoutOpen.onIntent(i)
        assertTrue(LiveWorkoutOpen.asked.value)
        LiveWorkoutOpen.consumed()
        LiveWorkoutOpen.onIntent(i)
        assertFalse("the extra is used once", LiveWorkoutOpen.asked.value)
    }
}

package io.github.excusemi.pulsesquared.routine.live

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.utils.AppClock
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A time in a routine's message follows the app's own 12 or 24 hours, not the phone's. */
@RunWith(RobolectricTestRunner::class)
class AppStepsClockTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val at = LocalDateTime.of(2026, 1, 5, 20, 15).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @After fun back() = AppClock.set(context, AppClock.Choice.AUTO)

    @Test fun theAppsChoiceDecides() {
        for (phone in listOf("12", "24")) {
            android.provider.Settings.System.putString(context.contentResolver, android.provider.Settings.System.TIME_12_24, phone)
            AppClock.set(context, AppClock.Choice.H24)
            assertEquals("20:15", AppSteps.format(context).time(at))
            AppClock.set(context, AppClock.Choice.H12)
            assertEquals("8:15", AppSteps.format(context).time(at).take(4))
        }
    }
}

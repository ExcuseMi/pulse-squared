package io.github.excusemi.pulsesquared.notifications

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A work calendar's reminder is judged while no watch is connected too (the exact alarm wakes the app). The weekend is
 * kept per watch, so it is the last watch's then; before, the default weekend was used whatever the person had set.
 */
@RunWith(RobolectricTestRunner::class)
class WorkQuietAtTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()

    @Test fun theWeekendOfTheLastWatchCountsWhileNoneIsConnected() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val address = "AA:BB:CC:DD:EE:FF"
        runBlocking { LocalDataStorage.putAndWait(context, "LastDeviceAddress", address) }
        // The person's weekend starts on Thursday evening.
        AppStores.phoneNotifications(context).setWeekend(WatchIds.of(address), WeekendWindow(DayOfWeek.THURSDAY, 18 * 60, DayOfWeek.MONDAY, 7 * 60))
        // Thursday 26 Nov 2026, 20:00: in that weekend, outside the default one (Friday 18:00).
        assertEquals(WorkQuiet(false, "2026-11-26"), AppStores.workQuietAt(context, ms(LocalDateTime.of(2026, 11, 26, 20, 0)), zone))
        assertNull(AppStores.workQuietAt(context, ms(LocalDateTime.of(2026, 11, 26, 12, 0)), zone))
    }
}

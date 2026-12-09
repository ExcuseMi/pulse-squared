package io.github.excusemi.pulsesquared.battery

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The reads of a watch's battery as the app records them: the notification once per discharge, on its own channel. */
@RunWith(RobolectricTestRunner::class)
class WatchBatteryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val nm = context.getSystemService(NotificationManager::class.java)
    private fun posted() = shadowOf(nm).allNotifications.size

    @Test fun theLowBatteryNotificationFiresOncePerDischarge() {
        val address = "AA:BB:CC:DD:EE:01"
        listOf(40, 30, 20).forEach { WatchBattery.record(context, address, it, "CASIO DW-B5600") }
        assertEquals("nothing above the red line", 0, posted())
        WatchBattery.record(context, address, 14, "CASIO DW-B5600")
        assertEquals(1, posted())
        assertNotNull("its own channel, which the person can mute", nm.getNotificationChannel(WatchBattery.CHANNEL_ID))
        // Swiped away: a read after it must not post it again (the same id would only replace it).
        nm.cancelAll()
        listOf(12, 15, 10, 8).forEach { WatchBattery.record(context, address, it, "CASIO DW-B5600") }
        assertEquals("one per discharge, not one per read", 0, posted())
        listOf(100, 60, 15).forEach { WatchBattery.record(context, address, it, "CASIO DW-B5600") }
        assertEquals("charged, then low again: a new discharge tells again", 1, posted())
        val text = shadowOf(shadowOf(nm).allNotifications.single()).contentTitle.toString()
        assertTrue(text, text.startsWith("Charge your watch: 15%"))
    }

    @Test fun theTextsSayHowLongItLasts() {
        val res = context.resources
        assertEquals("83% · about 12 days", BatteryTexts.line(res, BatteryNow("w", 83, 0, BatteryLife.Days(12))))
        assertEquals("17% · about 1 day", BatteryTexts.line(res, BatteryNow("w", 17, 0, BatteryLife.Days(1))))
        assertEquals("83% · more than a week", BatteryTexts.line(res, BatteryNow("w", 83, 0, BatteryLife.MoreThanAWeek)))
        assertEquals("50% · charging", BatteryTexts.line(res, BatteryNow("w", 50, 0, BatteryLife.Charging)))
        assertEquals("83%", BatteryTexts.line(res, BatteryNow("w", 83, 0)))
        assertEquals("Charge your watch: 12%, about 1 day left", BatteryTexts.lowTitle(res, BatteryNow("w", 12, 0, BatteryLife.Days(1))))
        assertEquals("Charge your watch: 12%", BatteryTexts.lowTitle(res, BatteryNow("w", 12, 0, BatteryLife.Charging)))
    }

    /** Readings in the stored history of [address], [hoursAgo] before now. */
    private fun stored(address: String, vararg readings: Pair<Double, Int>) {
        val store = BatteryHistoryStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))
        val now = System.currentTimeMillis()
        readings.forEach { (hoursAgo, percent) -> store.add(io.github.excusemi.pulsesquared.watch.WatchIds.of(address), percent, now - (hoursAgo * 3600_000).toLong()) }
    }

    @Test fun underTwoDaysLeftNotifiesOncePerCharge() {
        val address = "AA:BB:CC:DD:EE:03"
        // Off until turned on: turned on here.
        WatchBattery.setSoonNotification(context, true)
        // Falling 20 points a day, well above the red line: at 50 % two and a half days are left.
        stored(address, 73.0 to 100, 49.0 to 90, 25.0 to 70)
        WatchBattery.record(context, address, 50, "CASIO DW-B5600")
        assertEquals(BatteryLife.Days(3), WatchBattery.now.value?.life)
        assertEquals(0, posted())
        WatchBattery.record(context, address, 28, "CASIO DW-B5600")
        assertEquals(BatteryLife.Days(1), WatchBattery.now.value?.life)
        assertEquals("under two days: told before the red line", 1, posted())
        val text = shadowOf(shadowOf(nm).allNotifications.single()).contentTitle.toString()
        assertEquals("Charge your watch: 28%, about 1 day left", text)
        nm.cancelAll()
        WatchBattery.record(context, address, 26, "CASIO DW-B5600")
        assertEquals("once per charge", 0, posted())
        WatchBattery.record(context, address, 90, "CASIO DW-B5600")
        assertEquals(BatteryLife.Charging, WatchBattery.now.value?.life)
        assertEquals(0, posted())
    }

    @Test fun theSoonEmptyNotificationCanBeSwitchedOff() {
        val address = "AA:BB:CC:DD:EE:04"
        WatchBattery.setSoonNotification(context, false)
        try {
            stored(address, 73.0 to 100, 49.0 to 90, 25.0 to 70)
            WatchBattery.record(context, address, 28, "CASIO DW-B5600")
            assertEquals(BatteryLife.Days(1), WatchBattery.now.value?.life)
            assertEquals(0, posted())
        } finally {
            WatchBattery.setSoonNotification(context, true)
        }
    }

    @Test fun aSolarWatchIsPutInTheLightAndItsLowMarkIsRed() {
        // The GBX-H5600 charges by cable and light: its own LOW mark (17) is red, and it is charged.
        WatchBattery.record(context, "AA:BB:CC:DD:EE:02", 33, "CASIO GBX-H5600")
        WatchBattery.record(context, "AA:BB:CC:DD:EE:02", 17, "CASIO GBX-H5600")
        assertEquals(BatteryLevel.CRITICAL, WatchBattery.now.value?.level)
        val text = shadowOf(shadowOf(nm).allNotifications.single()).contentTitle.toString()
        assertTrue(text, text.startsWith("Charge your watch: 17%"))
        nm.cancelAll()
        // The GMW-B5000 charges from light only.
        WatchBattery.record(context, "AA:BB:CC:DD:EE:05", 33, "CASIO GMW-B5000")
        WatchBattery.record(context, "AA:BB:CC:DD:EE:05", 14, "CASIO GMW-B5000")
        val light = shadowOf(shadowOf(nm).allNotifications.single()).contentTitle.toString()
        assertTrue(light, light.startsWith("Put your watch in the light: 14%"))
        assertEquals("no days left for a watch light keeps charged", null, WatchBattery.now.value?.life)
        assertEquals("LEVEL", WatchBattery.viewState(context, io.github.excusemi.pulsesquared.watch.WatchIds.of("AA:BB:CC:DD:EE:05"))["view"])
    }
}

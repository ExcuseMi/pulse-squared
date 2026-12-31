package io.github.excusemi.pulsesquared.battery

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The reads of a watch's battery as the app records them: the red line is a routine trigger, the soon-empty notice the app's own. */
@RunWith(RobolectricTestRunner::class)
class WatchBatteryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val nm = context.getSystemService(NotificationManager::class.java)
    private fun posted() = shadowOf(nm).allNotifications.size

    @Test fun theRedLinePostsNothingOfItsOwn() {
        val address = "AA:BB:CC:DD:EE:01"
        listOf(40, 30, 20, 14, 12, 8).forEach { WatchBattery.record(context, address, it, "CASIO DW-B5600") }
        // The red line is the routine trigger Watch battery low: a routine on it tells it.
        assertEquals(0, posted())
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

    @Test fun theWarningOfAnH5600SaysWhy() {
        val res = context.resources
        val bar = BatteryNow("w", 33, 0, steps = true)
        assertEquals("Charge your watch: 1 bar", BatteryTexts.lowTitle(res, bar))
        assertEquals("At Low it disconnects from the phone: no notifications, no sync.", BatteryTexts.lowNote(res, bar))
        assertEquals("another watch has no such step", "Charge it soon: the watch stops measuring when the battery runs out.", BatteryTexts.lowNote(res, BatteryNow("w", 12, 0)))
        assertEquals(listOf(false, true, true), listOf(50, 33, 17).map { bar.copy(percent = it).chargeNow })
        assertEquals("LOW keeps its own meaning", BatteryLevel.NORMAL, bar.copy(family = io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17)).level)
    }

    @Test fun aWatchThatDroppedOffAtOneBarMayBeEmpty() {
        val res = context.resources
        val bar = BatteryNow("w", 33, 0, steps = true)
        assertEquals("The battery was at 1 bar: it may be empty. Charge the watch.", BatteryTexts.downNote(res, true, bar))
        assertEquals("The battery was at Low: it may be empty. Charge the watch.", BatteryTexts.downNote(res, true, bar.copy(percent = 17)))
        assertEquals("connected, or only a short drop", null, BatteryTexts.downNote(res, false, bar))
        assertEquals("2 bars", null, BatteryTexts.downNote(res, true, bar.copy(percent = 50)))
        assertEquals("never read", null, BatteryTexts.downNote(res, true, null))
    }

    @Test fun theLogSaysWhichLevelFired() {
        io.github.excusemi.pulsesquared.log.AppLog.clear()
        listOf(50, 33, 50, 33, 17).forEach { WatchBattery.record(context, "AA:BB:CC:DD:EE:0E", it, "CASIO GBX-H5600") }
        assertEquals(1, io.github.excusemi.pulsesquared.log.AppLog.recentLines().count { "Watch battery at 1 bar (33 %): low" in it })
        assertEquals(1, io.github.excusemi.pulsesquared.log.AppLog.recentLines().count { "the trigger Watch battery low fires" in it })
        nm.cancelAll()
    }

    @Test fun theH5600IsShownOnItsOwnScale() {
        val res = context.resources
        assertEquals(listOf("High", "4 bars", "3 bars", "2 bars", "1 bar", "Low", "Charging"),
            listOf(100, 83, 67, 50, 33, 17, 0).map { BatteryTexts.level(res, BatteryNow("w", it, 0, steps = true)) })
        assertEquals("83%", BatteryTexts.level(res, BatteryNow("w", 83, 0)))
        assertTrue(BatteryScale.isH5600("CASIO GBX-H5600"))
        assertTrue(BatteryScale.isH5600("DW-H5600"))
        assertEquals(false, BatteryScale.isH5600("CASIO DW-B5600"))
        assertEquals(listOf(6, 5, 4, 3, 2, 1, 0), listOf(100, 83, 67, 50, 33, 17, 0).map(BatteryScale::step))
    }

    @Test fun aSolarAndCableWatchIsAlmostEmptyAtOneBar() {
        val address = "AA:BB:CC:DD:EE:06"
        WatchBattery.setSoonNotification(context, true)
        WatchBattery.record(context, address, 67, "CASIO GBX-H5600")
        WatchBattery.record(context, address, 50, "CASIO GBX-H5600")
        assertEquals(0, posted())
        assertEquals("no days left", null, WatchBattery.now.value?.life)
        WatchBattery.record(context, address, 33, "CASIO GBX-H5600")
        assertEquals("1 bar: almost empty", 1, posted())
        assertEquals("Charge your watch: 1 bar", shadowOf(shadowOf(nm).allNotifications.single()).contentTitle.toString())
        nm.cancelAll()
        WatchBattery.record(context, address, 33, "CASIO GBX-H5600")
        assertEquals("once per charge", 0, posted())
        WatchBattery.record(context, address, 100, "CASIO GBX-H5600")
        WatchBattery.record(context, address, 33, "CASIO GBX-H5600")
        assertEquals("charged, then 1 bar again", 1, posted())
        nm.cancelAll()
    }

    /** A `0x28` the library copied: raw battery level [raw] (1 to 7), 20 degrees. Made up. */
    private fun condition(address: String, raw: Int, kind: String = "answer", model: String = "CASIO GBX-H5600") = org.avmedia.gshockapi.io.WatchDataTap.Read(
        kind, byteArrayOf(0x28, raw.toByte(), 20, 0, 0, 0, 0, 0, 0, 0), null, code = 0x28.takeIf { kind != "condition" }, model = model, watch = address)

    private fun readings(address: String) = WatchBattery.readings(context, io.github.excusemi.pulsesquared.watch.WatchIds.of(address)).map { it.percent }

    @Test fun everyReadOfAnH5600IsRecordedOnceWhoeverAsked() {
        val address = "AA:BB:CC:DD:EE:07"
        // A health sync on a kept link: the plugins' values read it, no session starts.
        WatchBattery.onRead(context, condition(address, 6))
        assertEquals(listOf(83), readings(address))
        assertEquals(83, WatchBattery.byWatch.value[io.github.excusemi.pulsesquared.watch.WatchIds.of(address)]?.percent)
        // The same frame's other copies (a LifeLog read's, a setting read's) are not read again.
        assertEquals(null, WatchBattery.percentOf(condition(address, 4, kind = "condition")))
        assertEquals(null, WatchBattery.percentOf(condition(address, 4, kind = "setting")))
        // The caller that asked records nothing more, an answer kept from before least of all.
        WatchBattery.recordAsked(context, address, 100, "CASIO GBX-H5600")
        assertEquals(listOf(83), readings(address))
        // The watch's own notice carries its battery too; CHG (1) and a level the scale has not (0, 8) are no reading.
        WatchBattery.onRead(context, condition(address, 5, kind = "notice"))
        assertEquals(listOf(false, true, false, false), listOf(0, 1, 2, 8).map { WatchBattery.isCharging(condition(address, it)) })
        assertEquals("a copy of the frame", false, WatchBattery.isCharging(condition(address, 1, kind = "condition")))
        for (none in listOf(0, 1, 8, 0xFF)) WatchBattery.onRead(context, condition(address, none))
        assertEquals(listOf(83, 67), readings(address))
        // A link that does not know its model yet: the name kept with the battery.
        WatchBattery.onRead(context, condition(address, 4, model = ""))
        assertEquals(listOf(83, 67, 50), readings(address))
        // No H5600: its caller records it.
        val other = "AA:BB:CC:DD:EE:08"
        WatchBattery.onRead(context, condition(other, 3, model = "CASIO GMW-B5000"))
        assertEquals(emptyList<Int>(), readings(other))
        WatchBattery.recordAsked(context, other, 60, "CASIO GMW-B5000")
        assertEquals(listOf(60), readings(other))
    }

    /** Each raw level as the app keeps and shows it: the label, the bars, the colour and the percent. */
    @Test fun eachRawLevelIsShownAsTheWatchShowsIt() {
        val res = context.resources
        val shown = (1..7).map { raw ->
            val percent = io.github.excusemi.pulsesquared.watchvalues.WatchDecoders.h5600Condition("0x28 %02X 14".format(raw))!!.batteryPercent!!
            assertEquals("the main screen's read agrees", percent.takeIf { raw > 1 }, WatchBattery.percentOf(condition("AA:BB:CC:DD:EE:0A", raw)))
            listOf(percent, BatteryScale.label(res, percent), BatteryScale.gauge(percent), BatteryTone.of(percent, true))
        }
        assertEquals(listOf(
            listOf(0, "Charging", BatteryScale.Gauge(0), BatteryTone.CRITICAL),
            listOf(17, "Low", BatteryScale.Gauge(0, sliver = true), BatteryTone.CRITICAL),
            listOf(33, "1 bar", BatteryScale.Gauge(1), BatteryTone.CRITICAL),
            listOf(50, "2 bars", BatteryScale.Gauge(2), BatteryTone.WARNING),
            listOf(67, "3 bars", BatteryScale.Gauge(3), BatteryTone.GOOD),
            listOf(83, "4 bars", BatteryScale.Gauge(4), BatteryTone.GOOD),
            listOf(100, "High", BatteryScale.Gauge(4, full = true), BatteryTone.GOOD),
        ), shown)
    }

    @Test fun aFullBatteryIsRecorded() {
        val address = "AA:BB:CC:DD:EE:0B"
        WatchBattery.onRead(context, condition(address, 7))
        assertEquals(listOf(100), readings(address))
    }

    @Test fun aLevelAboveTheScaleIsLoggedOnce() {
        io.github.excusemi.pulsesquared.log.AppLog.clear()
        repeat(3) { WatchBattery.onRead(context, condition("AA:BB:CC:DD:EE:0C", 9)) }
        WatchBattery.onRead(context, condition("AA:BB:CC:DD:EE:0C", 0))
        assertEquals(1, io.github.excusemi.pulsesquared.log.AppLog.recentLines().count { "raw level" in it })
    }

    @Test fun theCopiesOfTheLibraryReachTheHistory() {
        val address = "AA:BB:CC:DD:EE:09"
        WatchBattery.install(context)
        // The collector starts on another thread: sent until it takes one.
        val until = System.currentTimeMillis() + 10_000
        while (readings(address).isEmpty() && System.currentTimeMillis() < until) {
            org.avmedia.gshockapi.io.WatchDataTap.emit(condition(address, 7))
            Thread.sleep(20)
        }
        assertEquals("the same level again at once adds nothing", listOf(100), readings(address))
    }

    /** Each start of the app in this process installs it again: 70 listeners took all 64 threads and no write came through. */
    @Test(timeout = 60_000) fun installedAgainThereIsStillOneListener() {
        repeat(70) { WatchBattery.install(context) }
        val address = "AA:BB:CC:DD:EE:0D"
        val until = System.currentTimeMillis() + 20_000
        while (readings(address).isEmpty() && System.currentTimeMillis() < until) {
            org.avmedia.gshockapi.io.WatchDataTap.emit(condition(address, 6))
            Thread.sleep(20)
        }
        assertEquals(listOf(83), readings(address))
    }

    @Test fun theSameLevelFromTwoReadersAtOnceIsOneReading() {
        repeat(20) { n ->
            val address = "AA:BB:CC:DD:EE:%02X".format(0x40 + n)
            val start = java.util.concurrent.CountDownLatch(1)
            val readers = List(4) { Thread { start.await(); WatchBattery.record(context, address, 80, "CASIO DW-H5600") }.apply { start() } }
            start.countDown()
            readers.forEach { it.join(10_000) }
            assertEquals(listOf(80), readings(address))
        }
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

    @Test fun aSolarWatchsLowMarkIsRed() {
        // The GBX-H5600 charges by cable and light: its own LOW mark (17) is red, and it is charged.
        WatchBattery.record(context, "AA:BB:CC:DD:EE:02", 33, "CASIO GBX-H5600")
        WatchBattery.record(context, "AA:BB:CC:DD:EE:02", 17, "CASIO GBX-H5600")
        assertEquals(BatteryLevel.CRITICAL, WatchBattery.now.value?.level)
        assertEquals(true, WatchBattery.now.value?.steps)
        nm.cancelAll()
        // The GMW-B5000 charges from light only.
        WatchBattery.record(context, "AA:BB:CC:DD:EE:05", 33, "CASIO GMW-B5000")
        WatchBattery.record(context, "AA:BB:CC:DD:EE:05", 14, "CASIO GMW-B5000")
        assertEquals("the red line is a routine trigger, no notice of its own", 0, posted())
        assertEquals("no days left for a watch light keeps charged", null, WatchBattery.now.value?.life)
        assertEquals("LEVEL", WatchBattery.viewState(context, io.github.excusemi.pulsesquared.watch.WatchIds.of("AA:BB:CC:DD:EE:05"))["view"])
    }
}

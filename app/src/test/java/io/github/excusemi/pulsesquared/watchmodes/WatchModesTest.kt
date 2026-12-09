package io.github.excusemi.pulsesquared.watchmodes

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchvalues.RawSettings
import io.github.excusemi.pulsesquared.watchvalues.SettingCheck
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.watchvalues.WristSettingsLog
import io.github.excusemi.pulsesquared.utils.NightGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** The Watch functions page's model, the wrist side and wear detection, on the frames the GBX-H5600 sent. */
class WatchModesTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    /** The GBX-H5600's list as read: Time, Notification, Tide, Heart rate, ... Activity log. */
    private val gbx = listOf(0x01, 0x09, 0x13, 0x02, 0x0A, 0x08, 0x0E, 0x0F, 0x10, 0x11, 0x07, 0x03, 0x05, 0x06)

    private class Kv : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    @Test fun theListGoesToTheQueueAsText() {
        assertEquals("01,09,13,02,0A,08,0E,0F,10,11,07,03,05,06", WatchModes.encode(gbx))
        assertEquals(gbx, WatchModes.decode(WatchModes.encode(gbx)))
        assertNull(WatchModes.decode("01,zz"))
        assertNull(WatchModes.decode(""))
    }

    @Test fun onlySeenFunctionsWithTimeAndNotificationsFirstMayBeWritten() {
        val seen = gbx.toSet()
        assertEquals(gbx, WatchModes.checked(gbx, seen))
        // Time and date (01) goes first and Notifications (09) right after it, whatever the page holds.
        assertEquals(listOf(1, 9, 2), WatchModes.checked(listOf(9, 1, 2), seen))
        assertEquals(listOf(1, 9, 2, 0x13), WatchModes.checked(listOf(2, 0x13), seen))
        assertEquals(listOf(1, 9, 2), WatchModes.checked(listOf(2, 9), seen))
        // A watch that never showed Notifications gets none.
        assertEquals(listOf(1, 2), WatchModes.checked(listOf(1, 2), setOf(1, 2)))
        // A function this watch never showed (Altimeter, Stress) is never written; nor one twice.
        assertNull(WatchModes.checked(gbx + 0x0B, seen))
        assertNull(WatchModes.checked(listOf(1, 4), seen))
        assertNull(WatchModes.checked(listOf(1, 9, 0x13, 0x13), seen))
    }

    @Test fun aDropMovesOneFunctionAmongTheMovableOnes() {
        val list = listOf(1, 9, 0x13, 2, 0x0A, 0x0F)
        assertEquals(listOf(0x13, 2, 0x0A, 0x0F), WatchModes.movable(list))
        // Timer (place 3 of the movable ones) dragged to the top: it lands after Notifications.
        val dropped = WatchModes.drop(list, 3, 0)
        assertEquals(listOf(1, 9, 0x0F, 0x13, 2, 0x0A), dropped)
        assertEquals(listOf(1, 9, 2, 0x0A, 0x13, 0x0F), WatchModes.drop(list, 0, 2))
        assertEquals(list, WatchModes.drop(list, 1, 1))
        assertEquals(list, WatchModes.drop(list, 0, 9))
        // Every written list starts with 01, then 09.
        assertEquals(listOf(1, 9), WatchModes.checked(dropped, gbx.toSet())!!.take(2))
    }

    @Test fun moveUpAndDownKeepTimeAndNotificationsFirst() {
        val list = listOf(1, 9, 0x13, 2)
        assertEquals(listOf(1, 9, 2, 0x13), WatchModes.move(list, 2, -1))
        assertEquals(listOf(1, 9, 2, 0x13), WatchModes.move(list, 0x13, 1))
        // The first movable one does not pass Notifications; the last does not go further down.
        assertEquals(list, WatchModes.move(list, 0x13, -1))
        assertEquals(list, WatchModes.move(list, 2, 1))
        // Time and date and Notifications never move.
        assertEquals(list, WatchModes.move(list, 9, 1))
        assertEquals(list, WatchModes.move(list, 1, 1))
    }

    @Test fun showAndHideLeaveTimeAndNotifications() {
        assertEquals(listOf(1, 9, 2), WatchModes.show(listOf(1, 9, 0x13, 2), 0x13, false))
        assertEquals(listOf(1, 9, 2, 0x13), WatchModes.show(listOf(1, 9, 2), 0x13, true))
        assertEquals(listOf(1, 9), WatchModes.show(listOf(1, 9), 1, false))
        assertEquals(listOf(1, 9), WatchModes.show(listOf(1, 9), 9, false))
        // A hidden function is on the page but not in the order; Notifications is never in the hidden group.
        val ui = WatchModesUi(onWatch = listOf(1, 2), seen = listOf(1, 9, 2, 0x13))
        assertEquals(listOf(0x13), ui.hidden)
        assertEquals(listOf(2), ui.movable)
        assertTrue(ui.notifications)
        assertFalse(WatchModesUi(onWatch = listOf(1, 2), seen = listOf(1, 2)).notifications)
    }

    @Test fun changesMadeDuringAWriteGoInOneWriteAfterIt() = runTest {
        val written = mutableListOf<List<Int>>()
        val gate = CompletableDeferred<Unit>()
        val writes = LatestWrites<List<Int>>(this) { written += it; if (written.size == 1) gate.await() }
        writes.offer(listOf(1, 9, 2))
        runCurrent()
        writes.offer(listOf(1, 9, 0x13))
        writes.offer(listOf(1, 9, 0x0A))
        writes.offer(listOf(1, 9, 0x0F))
        runCurrent()
        assertEquals(1, written.size)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(listOf(1, 9, 2), listOf(1, 9, 0x0F)), written)
        coroutineContext.cancelChildren()
    }

    @Test fun aHiddenFunctionStaysOfferedBecauseItWasSeen() {
        val seen = WatchModes.Seen(WatchStore(Kv()) { 1000L })
        seen.read("w1", gbx)
        seen.read("w1", gbx - 0x13)
        assertEquals(gbx.toSet(), seen.seen("w1"))
        assertEquals((gbx - 0x13) to 1000L, seen.last("w1"))
        assertTrue(seen.seen("w2").isEmpty())
        val ui = WatchModesUi(onWatch = gbx - 0x13, seen = gbx)
        assertEquals(listOf(0x13), ui.hidden)
        // A waiting list is what the page shows until it is written; the change being written comes before it.
        assertEquals(gbx, ui.copy(waiting = gbx).shown)
        assertEquals(listOf(1, 9), ui.copy(waiting = gbx, draft = listOf(1, 9)).shown)
    }

    @Test fun wristAndWearDetectionReadTheRealFrames() {
        val frames = mapOf(
            RawSettings.name(0x45) to hex("45 00 7F FE 7F FF 6F E6 FE FE 00"),
            RawSettings.name(0x13) to hex("13 05 00 00 00 00 00 00 00 00 00 00 20 16 00 09 1E"),
        )
        val wrist = WatchSettingRegistry.find("wrist_side")!!
        val wear = WatchSettingRegistry.find("wear_detection")!!
        assertEquals("left", wrist.valueIn(frames))
        assertEquals(false, wear.valueIn(frames))
        assertEquals("45 02 7F FE 7F FF 6F E6 FE FE 00", wrist.change(frames.getValue("0x45"), "right")!!.joinToString(" ") { "%02X".format(it) })
        assertEquals("13 05 00 00 00 00 00 00 00 00 00 00 60 16 00 09 1E", wear.change(frames.getValue("0x13"), true)!!.joinToString(" ") { "%02X".format(it) })
        assertTrue(WatchSettingRegistry.check(wrist, "Right") is SettingCheck.Ok)
        assertTrue(WatchSettingRegistry.check(wrist, "both") is SettingCheck.Refused)
        // Wear detection is in the basic packet: the night guard keeps the app's own writes of it out of the night.
        // The watch modes are outside the sleep hours and may be written at night.
        assertTrue("wear_detection" in NightGuard.BASIC)
        assertFalse(WatchModes.QUEUE_ID in NightGuard.GUARDED)
    }

    @Test fun eachReadOfANewValueIsOneLogLine() {
        assertEquals(listOf("Settings: wrist_side read left [t1]", "Settings: wear_detection read false [t1]"),
            WristSettingsLog.lines("t1", mapOf("wrist_side" to "left", "wear_detection" to false, "hourly_signal" to true)))
        assertEquals(emptyList<String>(), WristSettingsLog.lines("t1", mapOf("wrist_side" to "left", "wear_detection" to false)))
        assertEquals(listOf("Settings: wear_detection read true [t1]"),
            WristSettingsLog.lines("t1", mapOf("wrist_side" to "left", "wear_detection" to true)))
    }
}

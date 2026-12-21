package io.github.excusemi.pulsesquared.workoutscreens

import io.github.excusemi.pulsesquared.catalog.SettingQueue
import io.github.excusemi.pulsesquared.catalog.WaitingStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchmodes.LatestWrites
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.avmedia.gshockapi.io.ActivityFaceCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The workout screens' model on the items the GBX-H5600 sent (0x4E) and a screen list of its layout (0x58). */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutScreensTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    private class Kv : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    /** Running as read: split time and distance; lap pace and pace; lap time and lap distance. */
    private val runningItems = ActivityFaceCodec.parse(hex("4E 01 01 02 00 06 03 00 04 05 00"), 1)!!
    private val running = WorkoutScreens.Screens(listOf(1, 2, 3, 5), runningItems)

    @Test fun eachSportHasTheWatchsOwnOrder() {
        assertEquals(listOf(1, 2, 3, 5, 4, 9), WorkoutScreens.order(1))
        assertEquals(listOf(1, 2, 3, 5, 4, 9), WorkoutScreens.order(2))
        assertEquals(listOf(1, 2, 3, 5, 4, 9), WorkoutScreens.order(6))
        assertEquals(listOf(0x0B, 5, 4, 9), WorkoutScreens.order(0x0E))
        // The gym's default list (01 05 04 09) is in that order.
        assertEquals(listOf(1, 5, 4, 9), WorkoutScreens.ordered(6, listOf(1, 9, 4, 5)))
    }

    /** Off and on again puts a screen back in its own place, never at the end; a drifted list is set right by any change. */
    @Test fun aScreenTurnedOnGoesToItsOwnPlace() {
        val all = listOf(1, 2, 3, 5, 4, 9)
        var list = all
        for (code in listOf(3, 5, 2, 9, 4)) {
            list = WorkoutScreens.toggled(1, list, code, false)
            list = WorkoutScreens.toggled(1, list, code, true)
            assertEquals(all, list)
        }
        assertEquals(listOf(1, 2, 3, 5, 4), WorkoutScreens.toggled(1, listOf(1, 2, 5, 3, 4, 9), 9, false))
        assertEquals(listOf(1, 2, 5, 4, 9), WorkoutScreens.toggled(1, listOf(1, 2, 5, 3, 4, 9), 3, false))
        assertEquals(listOf(0x0B, 5, 4, 9), WorkoutScreens.toggled(0x0E, listOf(0x0B, 4, 9), 5, true))
        // The fixed first screen stays; a screen outside the order (as the watch had it) follows.
        assertEquals(listOf(1, 2), WorkoutScreens.toggled(1, listOf(1, 2), 1, false))
        assertEquals(listOf(1, 5, 4, 6), WorkoutScreens.toggled(1, listOf(1, 6, 4), 5, true))
    }

    /** Taps made while one write runs go in one write of the latest screens after it. */
    @Test fun quickTapsMakeOneWriteAfterTheRunningOne() = runTest {
        val written = mutableListOf<WorkoutScreens.Screens>()
        val gate = CompletableDeferred<Unit>()
        val writes = LatestWrites<WorkoutScreens.Screens>(this) { written += it; if (written.size == 1) gate.await() }
        var list = listOf(1, 2, 3, 5, 4, 9)
        fun tap(code: Int, on: Boolean) {
            list = WorkoutScreens.toggled(1, list, code, on)
            writes.offer(running.copy(screens = list))
        }
        tap(3, false)
        runCurrent()
        tap(5, false)
        tap(3, true)
        tap(5, true)
        runCurrent()
        assertEquals(1, written.size)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(listOf(1, 2, 5, 4, 9), listOf(1, 2, 3, 5, 4, 9)), written.map { it.screens })
        coroutineContext.cancelChildren()
    }

    @Test fun bothPartsGoToTheQueueAsText() {
        val text = WorkoutScreens.encode(running)
        assertEquals("S=01,02,03,05;I=01,02,00,06,03,00,04,05,00", text)
        assertEquals(running, WorkoutScreens.decode(text))
        // A part the watch did not send is left out and stays out.
        assertEquals("I=01,02,00,06,03,00,04,05,00", WorkoutScreens.encode(running.copy(screens = null)))
        assertEquals(running.copy(screens = null), WorkoutScreens.decode("I=01,02,00,06,03,00,04,05,00"))
        assertNull(WorkoutScreens.decode("S=01,zz"))
        assertNull(WorkoutScreens.decode("I=01,02"))
        assertNull(WorkoutScreens.decode(""))
    }

    @Test fun onlyItemsAndScreensTheActivityOffersMayBeWritten() {
        assertNull(WorkoutScreens.refusal(1, running))
        // Average pace on running screen 2: offered.
        assertNull(WorkoutScreens.refusal(1, running.copy(items = listOf(runningItems[0], listOf(6, 7, 0), runningItems[2]))))
        // Altitude (0E) is never offered on this family; distance not on a gym workout.
        assertNotNull(WorkoutScreens.refusal(1, running.copy(items = listOf(listOf(1, 0x0E, 0), runningItems[1], runningItems[2]))))
        assertNotNull(WorkoutScreens.refusal(6, WorkoutScreens.Screens(null, listOf(listOf(1, 2, 0), listOf(0, 0, 0), listOf(0, 0, 0)))))
        // Screen 1 keeps a main value; the list keeps measurement screen 1 first; the compass is not on this watch.
        assertNotNull(WorkoutScreens.refusal(1, running.copy(items = listOf(listOf(0, 2, 0), runningItems[1], runningItems[2]))))
        assertNotNull(WorkoutScreens.refusal(1, running.copy(screens = listOf(2, 1))))
        assertNotNull(WorkoutScreens.refusal(1, running.copy(screens = listOf(1, 8))))
        // The interval timer: its own first screen, no measurement screens.
        assertNull(WorkoutScreens.refusal(0x0E, WorkoutScreens.Screens(listOf(0x0B, 5), null)))
        assertNotNull(WorkoutScreens.refusal(0x0E, WorkoutScreens.Screens(listOf(0x0B, 2), null)))
        assertNotNull(WorkoutScreens.refusal(0x0E, WorkoutScreens.Screens(null, runningItems)))
        // An item the watch has that is not offered stays as it is.
        val odd = WorkoutScreens.Screens(null, listOf(listOf(1, 0x0E, 0), runningItems[1], runningItems[2]))
        assertNull(WorkoutScreens.refusal(1, odd.copy(items = listOf(listOf(1, 0x0E, 0), listOf(6, 7, 0), runningItems[2])), was = odd))
    }

    @Test fun measurementScreensShowAsTheListSays() {
        assertTrue(running.measurementShown(1) && running.measurementShown(2) && running.measurementShown(3))
        val two = running.copy(screens = listOf(1, 5))
        assertTrue(two.measurementShown(1))
        assertTrue(!two.measurementShown(2) && !two.measurementShown(3))
        // Without a list every screen shows.
        assertTrue(running.copy(screens = null).measurementShown(3))
    }

    @Test fun thePickerOffersTheActivitysItems() {
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 0x0A, 0x0B, 0x0C, 0x13, 0x14, 0x15), itemChoices(1, 0, ActivityFaceCodec.MAIN, 1))
        assertEquals(0, itemChoices(1, 0, ActivityFaceCodec.SUB1, 2).first())
        assertEquals(listOf(0, 1, 0x0A, 0x0B, 0x0C, 0x13, 0x14), itemChoices(6, 1, ActivityFaceCodec.MAIN, 0))
        // The watch's own value outside the list is kept as a choice.
        assertEquals(0x0E, itemChoices(6, 1, ActivityFaceCodec.MAIN, 0x0E).last())
        assertEquals(emptyList<Int>(), itemChoices(0x0E, 0, ActivityFaceCodec.SUB1, 0).filter { it != 0 })
    }

    @Test fun theLastReadIsKeptPerWatchAndActivity() {
        val kept = WorkoutScreens.Kept(WatchStore(Kv()) { 1000L })
        kept.read("w1", 1, running)
        // A read without the list keeps the list of the read before.
        kept.read("w1", 1, WorkoutScreens.Screens(null, runningItems))
        assertEquals(running to 1000L, kept.last("w1", 1))
        assertNull(kept.last("w1", 2))
        assertNull(kept.last("w2", 1))
    }

    /** Workout screens are outside the sleep hours: a waiting change goes at night too, with no hold. */
    @Test fun aWaitingChangeGoesAtNight() = runTest {
        val ids = WorkoutScreens.QUEUE_IDS
        assertEquals(setOf("workout_screens_01", "workout_screens_02", "workout_screens_06", "workout_screens_0e"), ids)
        assertTrue(ids.none { it in NightGuard.GUARDED })
        var connected = false
        val sent = mutableListOf<Any>()
        val logs = mutableListOf<String>()
        val watch = WatchKeys.of("AA:AA:AA:AA:AA:01")
        val q = SettingQueue(
            WaitingStore(WatchStore(Kv())), read = { emptyMap() }, write = { _, _ -> WriteOutcome.Done },
            watch = { watch }, connected = { connected }, busy = { false }, scope = backgroundScope,
            log = { logs += it }, refused = { logs += it }, night = { _, id -> "the night window".takeIf { id in NightGuard.GUARDED } },
        )
        val id = WorkoutScreens.queueId(1)
        q.register(id, SettingQueue.Value { v -> sent += v; WriteOutcome.Done })
        val value = WorkoutScreens.encode(running.copy(screens = listOf(1, 5)))
        assertEquals(WriteOutcome.Waiting, q.changeValue(id, value, WorkoutScreens.encode(running)))
        connected = true
        q.send()
        assertEquals(listOf<Any>(value), sent)
        assertEquals(0, logs.count { it.startsWith("Settings: held for the quiet night") })
    }

    /** emu476: the workout page read 58 01 and 4E 01 on every return of the watch. Only no screens, or no read on this page, reads again. */
    @Test fun theWatchsReturnReadsOnlyWithoutScreensReadOnThePage() {
        val screens = WorkoutScreens.Screens(listOf(1), null)
        assertTrue("never read", WorkoutScreensUi(activity = 1).needsRead)
        assertTrue("kept screens, not read on this page (opened away)", WorkoutScreensUi(activity = 1, onWatch = screens).needsRead)
        assertTrue("read failed", WorkoutScreensUi(activity = 1, onWatch = screens, readOk = false).needsRead)
        assertEquals("read on this page: the link's short gap reads nothing", false, WorkoutScreensUi(activity = 1, onWatch = screens, readOk = true).needsRead)
    }
}

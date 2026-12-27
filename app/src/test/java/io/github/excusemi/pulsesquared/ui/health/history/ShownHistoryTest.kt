package io.github.excusemi.pulsesquared.ui.health.history

import androidx.lifecycle.viewModelScope
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.WatchIds
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The Today, Sleep and Workouts screens follow the watch whose history they show. Before, their view models kept the
 * history file of the watch known when they were made: on the first run (no watch yet) the empty "none" history until
 * the screens were rebuilt, and with two watches the first watch's days after opening the other.
 */
@RunWith(RobolectricTestRunner::class)
class ShownHistoryTest {
    private val app = RuntimeEnvironment.getApplication()
    private val a = "5E:00:00:00:12:01"
    private val b = "5E:00:00:00:12:02"

    private val supported = OpenedWatch.supported

    @Before fun clean() {
        LocalDataStorage.delete(app, "LastDeviceAddress")
        OpenedWatch.close()
        // Test watches: any address opens, a read is only counted.
        OpenedWatch.supported = { true }
        H5600Session.onStored = null
        H5600Session.dayMergerOf = null
        H5600Session.dayMerger = { it }
    }

    @After fun done() {
        OpenedWatch.close()
        OpenedWatch.supported = supported
        LocalDataStorage.delete(app, "LastDeviceAddress")
        H5600Session.clear()
    }

    /** Off the main thread, as the app writes (Room refuses the main thread). */
    private fun off(block: () -> Unit) = Thread(block).apply { start(); join() }

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok() && System.currentTimeMillis() < end) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertEquals(what, true, ok())
    }

    @Test fun aScreenMadeBeforeAnyWatchShowsItsDaysOnceItIsKnownAndFollowsAnotherWatch() {
        off { HistoryDb.forWatch(app, WatchIds.of(a)).dao().putDay(DayRow("2026-12-08", steps = 4200)) }
        off { HistoryDb.forWatch(app, WatchIds.of(b)).dao().putDay(DayRow("2026-12-08", steps = 900)) }
        val vm = HistoryViewModel(app)
        val workouts = WorkoutsViewModel(app)
        try {
            until("no watch yet: the history of none") { vm.ui.value.loaded }
            // The first read of watch A is stored: A is the last watch now.
            LocalDataStorage.put(app, "LastDeviceAddress", a)
            runBlocking { H5600Session.store(StepCounterData.unavailable(), WatchIds.of(a)) }
            until("A's day") { vm.ui.value.days.map { it.steps } == listOf(4200) }
            // The person opens watch B from the chip.
            OpenedWatch.open(b)
            until("B's day") { vm.ui.value.days.map { it.steps } == listOf(900) }
            until("workouts follow too") { workouts.ui.value.loaded }
        } finally {
            vm.viewModelScope.cancel()
            workouts.viewModelScope.cancel()
        }
    }

    /** Quick taps on Today's arrow end on the last day asked for, whole; the watch is never asked, and another watch starts at today. */
    @Test fun theDayTodayShowsFollowsTheLastTap() {
        val today = java.time.LocalDate.of(2026, 12, 8)
        off {
            HistoryDb.forWatch(app, WatchIds.of(a)).dao().apply {
                (0L..6L).forEach { putDay(DayRow(today.minusDays(it).toString(), steps = it.toInt())) }
                putHrSlots((0L..6L).map { io.github.excusemi.pulsesquared.history.HrSlotRow(today.minusDays(it).toString(), 600, 60 + it.toInt()) })
            }
        }
        LocalDataStorage.put(app, "LastDeviceAddress", a)
        val vm = HistoryViewModel(app)
        try {
            until("loaded") { vm.ui.value.loaded && vm.ui.value.days.size == 7 }
            val first = today.minusDays(6)
            repeat(4) { vm.stepDay(-1, first, today) }
            vm.stepDay(1, first, today)
            until("the third day back") { vm.ui.value.past?.date == today.minusDays(3) }
            assertEquals("with its own readings", listOf(63), vm.ui.value.past!!.slots.map { it.bpm })
            repeat(9) { vm.stepDay(-1, first, today) }
            until("not before the first day") { vm.ui.value.past?.date == first }
            vm.stepDay(-1, first, today)
            vm.showToday()
            assertEquals("today at once", null, vm.ui.value.past)
            Thread.sleep(200)
            assertEquals("and no late day over it", null, vm.ui.value.past)
            vm.stepDay(-1, first, today)
            until("yesterday") { vm.ui.value.past?.date == today.minusDays(1) }
            io.github.excusemi.pulsesquared.ui.today.TodayAgain.ask(atOnce = true)
            until("the Today tab was tapped") { vm.ui.value.past == null }
            vm.stepDay(-1, first, today)
            until("yesterday again") { vm.ui.value.past?.date == today.minusDays(1) }
            OpenedWatch.open(b)
            until("another watch starts at today") { vm.ui.value.past == null }
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}

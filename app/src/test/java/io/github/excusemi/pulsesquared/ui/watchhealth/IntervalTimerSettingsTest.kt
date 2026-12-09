package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.avmedia.gshockapi.io.ProgramTimerCodec
import org.avmedia.gshockapi.io.SettingLink
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Interval timer page reads 0x2A, writes only the changed bytes at the read length and reads them back. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class IntervalTimerSettingsTest {
    private class FakeWatch : SettingLink {
        var timer = byteArrayOf(0x2A, 0x01, 0x00, 0x10, 0x02) + ByteArray(12)
        val written = mutableListOf<ByteArray>()
        val requests = mutableListOf<Int>()

        private fun hex(b: ByteArray) = b.joinToString(" ", "0x") { "%02X".format(it) }

        override fun sendRequest(bytes: ByteArray) {
            val code = bytes[0].toInt() and 0xFF
            requests += code
            // Every other read is refused at once: only the program timer answers.
            val answer = if (code == ProgramTimerCodec.CODE) timer else byteArrayOf(0xFF.toByte(), code.toByte(), 0x01)
            TestWatchLink.link.rawSettings.offer(hex(answer))
        }

        override fun sendPacket(packet: IntArray) = Unit

        override suspend fun sendChecked(bytes: ByteArray): Boolean {
            written += bytes.copyOf()
            if (bytes[0] == ProgramTimerCodec.CODE.toByte()) timer = bytes.copyOf()
            return true
        }
    }

    private val watch = FakeWatch()
    private val access = WatchSettingsAccess().apply { busyCheck = { false } }

    @Before fun install() {
        Dispatchers.setMain(Dispatchers.Default)
        TestWatchLink.install().rawSettings.link = watch
        TestWatchLink.link.rawSettings.settleMs = 0
    }

    @After fun release() {
        TestWatchLink.release()
        Dispatchers.resetMain()
    }

    private fun settled(vm: WorkoutActivityViewModel) = runBlocking {
        withTimeout(20_000) { while (vm.ui.value.working || !vm.ui.value.read) delay(20) }
        vm.ui.value
    }

    private fun model(activity: Int) = WorkoutActivityViewModel(access, ApplicationProvider.getApplicationContext()).also { it.load(activity) }

    @Test fun theIntervalTimerPageReadsRepeatAndTimers() {
        val ui = settled(model(WorkoutActivities.INTERVAL_TIMER))
        val p = ui.programTimer!!
        assertEquals(1, p.repeat)
        assertEquals(ProgramTimerCodec.Timer(10, 0, 2), p.timers[0])
    }

    @Test fun otherWorkoutsNeverRead0x2A() {
        val ui = settled(model(1))
        assertNull(ui.programTimer)
        assertEquals(false, ProgramTimerCodec.CODE in watch.requests)
    }

    @Test fun aTimerIsWrittenAt17BytesKeepsItsKindAndIsReadBack() {
        val vm = model(WorkoutActivities.INTERVAL_TIMER)
        settled(vm)
        vm.setIntervalTimer(2, 1, 30)
        runBlocking { withTimeout(20_000) { while (vm.ui.value.message == null) delay(20) } }
        val ui = settled(vm)
        assertEquals(1, watch.written.size)
        assertArrayEquals(byteArrayOf(0x2A, 0x01, 0x00, 0x10, 0x02, 0x30, 0x01, 0x00) + ByteArray(9), watch.written[0])
        assertEquals(ProgramTimerCodec.Timer(1, 30, 0), ui.programTimer!!.timers[1])
        assertEquals("Timer 2 saved and read back from the watch.", ui.message)
    }

    @Test fun repeatIsWrittenAndReadBack() {
        val vm = model(WorkoutActivities.INTERVAL_TIMER)
        settled(vm)
        vm.setIntervalRepeat(4)
        runBlocking { withTimeout(20_000) { while (vm.ui.value.message == null) delay(20) } }
        val ui = settled(vm)
        assertEquals(4, ui.programTimer!!.repeat)
        assertEquals(17, watch.written.single().size)
        assertEquals("Repeat saved and read back from the watch.", ui.message)
    }
}

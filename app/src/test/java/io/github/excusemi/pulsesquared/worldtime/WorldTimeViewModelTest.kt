package io.github.excusemi.pulsesquared.worldtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.mockk.mockk
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Review 12-18 06-I1 follow-up: the view model moves now and the phone's zone at open, at each tick and after a read. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WorldTimeViewModelTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val zone = TimeZone.getDefault()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() {
        Dispatchers.resetMain()
        TimeZone.setDefault(zone)
    }

    @Test fun openTickAndRefreshMoveNowAndTheZone() = runBlocking {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels"))
        val vm = WorldTimeViewModel(context, mockk<GShockRepository>(relaxed = true))
        val made = vm.ui.value.nowMs
        Thread.sleep(20)
        vm.open("CASIO GBX-H5600", connected = false)
        val opened = vm.ui.value.nowMs
        assertTrue("open moves now", opened > made)
        assertEquals("Europe/Brussels", vm.ui.value.homeZone)
        // The phone travelled while the page was kept: the next tick follows the clock and the zone.
        Thread.sleep(20)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Lisbon"))
        vm.tick()
        val ticked = vm.ui.value.nowMs
        assertTrue("tick moves now", ticked > opened)
        assertEquals("Europe/Lisbon", vm.ui.value.homeZone)
        Thread.sleep(20)
        vm.refresh().join()
        assertTrue("a read moves now", vm.ui.value.nowMs > ticked)
        assertFalse(vm.ui.value.reading)
    }
}

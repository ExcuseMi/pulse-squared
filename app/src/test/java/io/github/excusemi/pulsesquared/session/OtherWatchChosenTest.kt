package io.github.excusemi.pulsesquared.session

import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Watch A keeps connected in background, the person opens or pairs another watch B: A is never let go and its own
 * reconnects (and background windows) go on while B is connected or waited for.
 */
class OtherWatchChosenTest {
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"
    private val h5600 = "CASIO GBX-H5600"

    @Before fun setUp() {
        KeepConnected.resetForTest(a)
        OpenOnConnect.cancelWaiting()
        WatchList.hide()
    }

    @After fun tearDown() {
        KeepConnected.resetForTest()
        OpenOnConnect.cancelWaiting()
        WatchList.hide()
    }

    @Test
    fun whileBIsWaitedForOrConnectedAStillReconnects() {
        WatchList.show()
        assertTrue(KeepConnected.admits(h5600, a, background = false, waitingFor = b))
        assertTrue("in a background window too", KeepConnected.admits(h5600, a, background = true, waitingFor = b))
        assertTrue(KeepConnected.admits(h5600, a, background = false, waitingFor = null))
        assertTrue("B itself connects", KeepConnected.admits("CASIO GW-B5600", b, background = false, waitingFor = b))
        assertTrue(WatchList.admits(a))
        assertTrue(WatchList.admits(b))
    }
}

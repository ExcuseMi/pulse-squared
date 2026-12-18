package io.github.excusemi.pulsesquared.multiwatch

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.Session
import io.github.excusemi.pulsesquared.session.SessionManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** A routine's message to a watch gone on its kept session is queued (no address), sent again once it is back. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkedAddressTest {
    private val a = "AA:00:00:00:00:01"
    private val dev = mockk<BluetoothDevice> { every { address } returns a }
    private val dispatcher = UnconfinedTestDispatcher()
    private fun keyOf(address: String) = "key-$address"

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        OpenedWatch.close()
        KeepConnected.resetForTest()
    }

    @After fun tearDown() {
        OpenedWatch.close()
        Dispatchers.resetMain()
    }

    @Test fun noAddressWhileTheWatchIsGoneOnlyThen() = runTest(dispatcher) {
        val m = SessionManager(mockk<GShockRepository>(relaxed = true))
        m.onConnecting(dev, a)
        m.onDeviceAddress(a, a)
        m.onSetupComplete(dev, a)
        m.onConnected(address = a)
        fun linked() = PluginHub.linkedAddressOf(m, keyOf(a), ::keyOf, held = { false })
        assertEquals(a, linked())
        val s = m.sessionOf(a)!!
        s.onLinkDropped()
        assertEquals("a short drop still has the address", a, linked())
        advanceTimeBy(Session.RECONNECT_WINDOW_MS + 1_000)
        assertEquals(LinkState.LOST, s.state.value.link)
        assertNull(linked())
        assertEquals("the plugins' own address is unchanged", a, PluginHub.readyAddressOf(m, keyOf(a), ::keyOf, held = { false }))
        s.onLinkRestored()
        assertEquals(a, linked())
    }
}

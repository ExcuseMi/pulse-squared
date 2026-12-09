package io.github.excusemi.pulsesquared.session

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A watch that can hold an always-on link keeps connected in background from the moment it is added, every such watch
 * (no "one at a time"), also after the app restarts. The H5600 family always: no setting, a stored "off" is turned back
 * on. Other always-connected models (the ECB) keep the setting: the menu turns it off per watch. A watch that connects
 * on request (OCW) starts with it off.
 */
@RunWith(RobolectricTestRunner::class)
class KeepConnectedDefaultTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val gbx = "AA:BB:CC:DD:EE:01"
    private val dw = "AA:BB:CC:DD:EE:02"
    private val ocw = "AA:BB:CC:DD:EE:03"
    private val ecb = "AA:BB:CC:DD:EE:04"

    private fun add(address: String, name: String) = runBlocking {
        LocalDataStorage.addDeviceAddress(context, address)
        LocalDataStorage.setDeviceName(context, address, name)
    }

    private fun restart() {
        KeepConnected.resetForTest()
        KeepConnected.load(context)
    }

    @Before fun clean() = KeepConnected.resetForTest()

    @After fun reset() = runBlocking {
        listOf(gbx, dw, ocw, ecb).forEach { KeepConnected.forget(context, it); LocalDataStorage.removeDeviceAddress(context, it) }
        KeepConnected.resetForTest()
    }

    @Test
    fun addedH5600WatchesKeepConnectedAfterARestartAnOcwDoesNot() {
        add(gbx, "CASIO GBX-H5600")
        add(dw, "CASIO DW-H5600")
        add(ocw, "CASIO OCW-S400")
        restart()
        assertTrue(KeepConnected.holds(gbx))
        assertTrue("no exclusivity: the second H5600 keeps it too", KeepConnected.holds(dw))
        assertFalse(KeepConnected.holds(ocw))
        assertTrue(KeepConnected.admits("CASIO DW-H5600", dw, background = false, waitingFor = null))
    }

    @Test
    fun turnedOffForOneWatchStaysOffAfterARestartTheOtherStaysOn() = runBlocking {
        add(ecb, "CASIO ECB-2000")
        add(dw, "CASIO DW-H5600")
        restart()
        // The ECB cannot hold a long link: it connects when it asks, never held, whatever its stored choice.
        assertFalse(KeepConnected.holds(ecb))
        KeepConnected.set(context, ecb, false)
        restart()
        assertFalse(KeepConnected.holds(ecb))
        assertEquals("its choice is kept", "off", LocalDataStorage.get(context, "KeepConnected_$ecb"))
        assertTrue(KeepConnected.holds(dw))
    }

    @Test
    fun anH5600CannotBeTurnedOff() = runBlocking {
        add(gbx, "CASIO GBX-H5600")
        restart()
        KeepConnected.set(context, gbx, false)
        assertTrue(KeepConnected.holds(gbx))
        restart()
        assertTrue(KeepConnected.holds(gbx))
        assertEquals("on", LocalDataStorage.get(context, "KeepConnected_$gbx"))
    }

    @Test
    fun aStoredOffOfAnH5600FromWhenItWasASettingIsTurnedOnAndStored() = runBlocking {
        add(gbx, "CASIO GBX-H5600")
        add(ecb, "CASIO ECB-2000")
        LocalDataStorage.putAndWait(context, "KeepConnected_$gbx", "off")
        LocalDataStorage.putAndWait(context, "KeepConnected_$ecb", "off")
        restart()
        assertTrue(KeepConnected.holds(gbx))
        assertFalse("other models keep their choice", KeepConnected.holds(ecb))
        // Stored in the background by the read.
        kotlinx.coroutines.withTimeoutOrNull(5_000) { while (LocalDataStorage.get(context, "KeepConnected_$gbx") != "on") kotlinx.coroutines.delay(20) }
        assertEquals("on", LocalDataStorage.get(context, "KeepConnected_$gbx"))
        assertEquals("off", LocalDataStorage.get(context, "KeepConnected_$ecb"))
    }

    @Test
    fun anH5600AddedAgainWithAStoredOffKeepsConnected() = runBlocking {
        LocalDataStorage.putAndWait(context, "KeepConnected_$gbx", "off")
        KeepConnected.added(context, gbx, "CASIO GBX-H5600")
        assertTrue(KeepConnected.holds(gbx))
        assertEquals("on", LocalDataStorage.get(context, "KeepConnected_$gbx"))
    }

    @Test
    fun theDecisionFromTheStoredValueAndTheModel() {
        for (stored in listOf(null, "on", "off")) assertTrue(stored.toString(), KeepConnected.decide(stored, "CASIO DW-H5600"))
        assertTrue(KeepConnected.decide(null, "CASIO ECB-2000"))
        assertFalse(KeepConnected.decide("off", "CASIO ECB-2000"))
        assertFalse(KeepConnected.decide(null, "CASIO OCW-S400"))
        assertTrue(KeepConnected.decide("on", "CASIO OCW-S400"))
        assertFalse("no name yet, nothing stored: off", KeepConnected.decide(null, ""))
        assertTrue(KeepConnected.fixedOn("CASIO GBX-H5600"))
        assertFalse(KeepConnected.fixedOn("CASIO ECB-2000"))
    }

    @Test
    fun aFreshProcessStartedForTheWatchAdmitsItWithoutAScreen() {
        add(dw, "CASIO DW-H5600")
        KeepConnected.resetForTest() // reboot: the companion service starts the process, nothing read yet
        KeepConnected.ensureLoaded(context)
        assertTrue(KeepConnected.admits("CASIO DW-H5600", dw, background = false, waitingFor = null))
    }
}

package io.github.excusemi.pulsesquared.notifications

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * An OCW-S7000 lists the notification characteristic but shows no phone notifications: a phone notification was
 * written to it and failed ("request 20 failed: The write to the watch failed", 0x20 being the text's first byte).
 * The forwarder asks the watch model too, not only the characteristic.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneNotificationModelTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun reset() {
        TestWatchLink.release()
        Dispatchers.resetMain()
    }

    @Test fun anOcwGetsNoPhoneNotificationEvenWithTheCharacteristic() {
        TestWatchLink.install(name = "CASIO OCW-S7000")
        assertFalse(PhoneNotificationForwarder.watchShows(serviceFound = true))
    }

    @Test fun anH5600GetsThemWhenTheCharacteristicIsThere() {
        TestWatchLink.install(name = "CASIO GBX-H5600")
        assertTrue(PhoneNotificationForwarder.watchShows(serviceFound = true))
        assertFalse(PhoneNotificationForwarder.watchShows(serviceFound = false))
    }

    /**
     * The GBX-H5600 dropped and reconnected; a phone notification came before its services were
     * discovered and the App log said "the connected watch cannot show them". After a fresh start (nothing known about
     * the link yet) an H5600 shows them, an OCW-S7000 still does not.
     */
    @Test fun anH5600ConnectedAfterAFreshStartShowsThem() {
        TestWatchLink.release()
        TestWatchLink.install(name = "CASIO GBX-H5600")
        assertTrue(PhoneNotificationForwarder.watchShows(serviceFound = null))
        val kv = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
            override fun keys(): Set<String> = m.keys.toSet()
        }
        val w = "gshock-aaaaaaaaaa01"
        val settings = PhoneNotificationSettings(kv, io.github.excusemi.pulsesquared.watch.WatchStore(kv))
        val lines = mutableListOf<String>()
        settings.setOn(w, true)
        settings.setChosen(w, "com.chat", true)
        val f = PhoneNotificationForwarder(settings, { PhoneNotificationForwarder.watchShows(serviceFound = null) }, { w }, { true }, { lines += it })
        assertTrue("log: $lines", f.decide(PostedNotification("com.chat", flags = 0, importance = 4), "Chat", "io.github.excusemi.pulsesquared"))
        assertTrue("log: $lines", lines.none { "cannot show" in it })
    }

    @Test fun anOcwStillGetsNoneWhileItsServicesAreNotKnown() {
        TestWatchLink.install(name = "CASIO OCW-S7000")
        assertFalse(PhoneNotificationForwarder.watchShows(serviceFound = null))
    }
}

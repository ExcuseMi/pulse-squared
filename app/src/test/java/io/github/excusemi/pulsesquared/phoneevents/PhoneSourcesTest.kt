package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each source is off until turned on; a refused or lost permission turns it off with a clear reason. */
class PhoneSourcesTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private val s = PhoneSourceSettings(Mem())
    private val none: (String) -> Boolean = { false }
    private val all: (String) -> Boolean = { true }

    @Test fun everySourceIsOffByDefault() {
        PhoneSource.entries.forEach { assertEquals(SourceState(false), s.state(it)) }
    }

    @Test fun aPermissionDeniedLeavesTheSourceOffWithTheReason() {
        val st = s.turnOn(PhoneSource.DRIVING, 34, none)
        assertFalse(st.on)
        assertEquals("Off: Android's physical activity permission was not given", st.offReason)
        val home = s.turnOn(PhoneSource.HOME, 34) { it == "android.permission.ACCESS_FINE_LOCATION" }
        assertFalse(home.on)
        assertEquals("Off: location needs \"Allow all the time\" in Android's settings", home.offReason)
    }

    @Test fun sleepRefusedStaysOffWithTheReasonAndOffWhenTakenAway() {
        val st = s.turnOn(PhoneSource.SLEEP, 34, none)
        assertEquals(SourceState(false, "Off: Android's physical activity permission was not given"), st)
        assertTrue(s.turnOn(PhoneSource.SLEEP, 34, all).on)
        assertEquals(emptySet<PhoneSource>(), s.check(34, none))
        assertEquals(SourceState(false, "Off: Android's physical activity permission was not given"), s.state(PhoneSource.SLEEP))
    }

    @Test fun aSourceWithoutPermissionsTurnsOn() {
        assertTrue(s.turnOn(PhoneSource.DND, 34, none).on)
        assertTrue(s.turnOn(PhoneSource.CHARGING, 34, none).on)
        assertTrue("no runtime permission for activity before Android 10", s.turnOn(PhoneSource.DRIVING, 28, none).on)
    }

    @Test fun aPermissionTakenAwayLaterTurnsTheSourceOff() {
        assertTrue(s.turnOn(PhoneSource.HOME, 34, all).on)
        assertEquals(setOf(PhoneSource.HOME), s.check(34, all))
        assertEquals(emptySet<PhoneSource>(), s.check(34, none))
        assertEquals(SourceState(false, "Off: Android's precise location permission was not given"), s.state(PhoneSource.HOME))
    }

    /** "Allow all the time" taken away and given again: Home and areas comes back by itself, with a line each way. */
    @Test fun turnedOffForAPermissionComesBackWhenItIsGivenAgain() {
        val lines = mutableListOf<String>()
        assertTrue(s.turnOn(PhoneSource.HOME, 34, all).on)
        val noBackground: (String) -> Boolean = { it != "android.permission.ACCESS_BACKGROUND_LOCATION" }
        assertEquals(emptySet<PhoneSource>(), s.check(34, noBackground) { lines += it })
        assertTrue(s.offForPermission(PhoneSource.HOME))
        assertEquals(setOf(PhoneSource.HOME), s.check(34, all) { lines += it })
        assertTrue(s.state(PhoneSource.HOME).on)
        assertEquals(listOf(
            "Phone events: At home and areas turned off: location needs \"Allow all the time\" in Android's settings",
            "Phone events: At home and areas on again: its permission is back (it was off: location needs \"Allow all the time\" in Android's settings)",
        ), lines)
        // Still missing: it stays off, and no line repeats.
        s.check(34, noBackground) { lines += it }
        s.check(34, noBackground) { lines += it }
        assertEquals(3, lines.size)
    }

    @Test fun turnedOffByThePersonStaysOffWhenThePermissionIsThere() {
        s.turnOn(PhoneSource.HOME, 34, all)
        s.setOff(PhoneSource.HOME)
        assertFalse(s.offForPermission(PhoneSource.HOME))
        assertEquals(emptySet<PhoneSource>(), s.check(34, all))
        assertFalse(s.state(PhoneSource.HOME).on)
    }

    @Test fun turnedOffByThePersonHasNoReason() {
        s.turnOn(PhoneSource.DND, 34, all)
        s.setOff(PhoneSource.DND)
        assertNull(s.state(PhoneSource.DND).offReason)
    }

    @Test fun placesKeepHomeAndAreas() {
        val f = File.createTempFile("places", ".json").also { it.delete(); it.deleteOnExit() }
        val p = PhonePlaces(f)
        assertNull(p.home())
        p.setHome(50.85, 4.35, 20)
        assertEquals("radius kept at the geofencing minimum", PhonePlaces.MIN_RADIUS, p.home()!!.radiusM)
        assertFalse("a blank name is refused", p.addArea("  ", 1.0, 2.0, 200))
        assertTrue(p.addArea(" Work ", 51.0, 4.0, 300, id = "area:w"))
        assertEquals(listOf("Work"), PhonePlaces(f).areas().map { it.name })
        assertEquals("Work", p.name("area:w"))
        p.remove("area:w")
        assertTrue(p.areas().isEmpty())
        assertEquals("home stays", "Home", p.home()?.name)
    }
}

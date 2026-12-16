package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.ui.settings.WatchUnits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first run shows once, after the first watch; Units sets the watch's value. */
class FirstRunTest {
    @Test fun theStartShowsAfterTheFirstWatchUntilFinished() {
        assertFalse(FirstRun.shows(pending = null, done = null))
        assertTrue(FirstRun.shows(pending = "1764000000000", done = null))
        assertFalse(FirstRun.shows(pending = "1764000000000", done = "true"))
    }

    @Test fun aRestoreWithAWatchIsASetUpApp() {
        assertTrue(FirstRun.setUpBy(mapOf("DeviceAddresses" to "AA:BB:CC:00:11:22"), emptySet()))
        assertTrue(FirstRun.setUpBy(mapOf("watch.id.AABBCC001122" to "gshock-aabbcc001122"), emptySet()))
        assertTrue(FirstRun.setUpBy(emptyMap(), setOf("gshock-aabbcc001122")))
        assertFalse(FirstRun.setUpBy(mapOf("units_miles" to "false"), emptySet()))
    }

    @Test fun theUnitIsTheWatchsOwnValue() {
        assertEquals("km", WatchUnits.valueOf(false))
        assertEquals("miles", WatchUnits.valueOf(true))
    }

    /** Units is one setting: only a length unit changed on the watch itself sets the app's unit. */
    @Test fun aUnitChangedOnTheWatchIsTheAppsUnit() {
        fun e(change: io.github.excusemi.pulsesquared.log.EventText.Change, v: String, key: String = "length_unit") = io.github.excusemi.pulsesquared.events.Event(
            "e", io.github.excusemi.pulsesquared.events.EventKind.WATCH_SETTING_CHANGED, io.github.excusemi.pulsesquared.events.Actor.watch("w"), 0, "",
            fields = mapOf(key to io.github.excusemi.pulsesquared.events.EventField(v), io.github.excusemi.pulsesquared.log.EventText.CHANGE to io.github.excusemi.pulsesquared.events.EventField(change.name)))
        assertEquals(true, WatchUnits.changedOnWatch(e(io.github.excusemi.pulsesquared.log.EventText.Change.WATCH, "miles")))
        assertEquals(false, WatchUnits.changedOnWatch(e(io.github.excusemi.pulsesquared.log.EventText.Change.WATCH, "km")))
        assertEquals("the app's own write", null, WatchUnits.changedOnWatch(e(io.github.excusemi.pulsesquared.log.EventText.Change.WRITE, "miles")))
        assertEquals("seen first", null, WatchUnits.changedOnWatch(e(io.github.excusemi.pulsesquared.log.EventText.Change.FIRST, "miles")))
        assertEquals("another setting", null, WatchUnits.changedOnWatch(e(io.github.excusemi.pulsesquared.log.EventText.Change.WATCH, "long", key = "light_duration")))
    }
}

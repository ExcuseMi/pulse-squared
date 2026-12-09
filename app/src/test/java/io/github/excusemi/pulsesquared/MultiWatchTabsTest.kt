package io.github.excusemi.pulsesquared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The main tabs per capability: with health data Today, Workouts, Sleep, Routines, Watch; without it Routines and
 * Watch only. Tide is never a tab (a card on Today). A fixed order, at most five.
 */
class MultiWatchTabsTest {
    private val today = Screens.Today.route
    private val workouts = Screens.Activities.route
    private val sleep = Screens.Sleep.route
    private val routines = Screens.Routines.route
    private val watch = Screens.Device.route

    private fun routes(caps: TabCaps) = mainTabs(caps).map { it.route }
    private fun of(name: String) = routes(TabCaps.of(name))

    @Test fun theTabsFollowWhatTheWatchCanDo() {
        assertEquals(listOf(today, workouts, sleep, routines, watch), routes(TabCaps(tide = true)))
        assertEquals("as before by default", listOf(today, workouts, sleep, routines, watch), routes(TabCaps()))
        assertEquals(listOf(routines, watch), routes(TabCaps(health = false)))
        assertEquals("no Time or Alarms tab", listOf(routines, watch), routes(TabCaps(health = false, worldCities = true, alarmCount = 5)))
        assertEquals("the tide is a card on Today, never a tab", listOf(routines, watch), routes(TabCaps(health = false, tide = true)))
    }

    @Test fun aHealthWatchKeepsTimeAndAlarmsAmongTheWatchRows() {
        assertEquals(listOf(today, workouts, sleep, routines, watch), routes(TabCaps(health = true, worldCities = true, alarmCount = 4)))
    }

    @Test fun neverMoreThanFiveTabsRoutinesAndWatchAlways() {
        assertEquals(MAX_TABS, routes(TabCaps(tide = true)).size)
        val all = routes(TabCaps(health = false, workouts = true, sleep = true, worldCities = true, alarmCount = 5, tide = true))
        assertEquals(listOf(workouts, sleep, routines, watch), all)
        for (caps in listOf(TabCaps(), TabCaps(health = false), TabCaps(health = false, worldCities = true, alarmCount = 3))) {
            val r = routes(caps)
            assertTrue(r.size <= MAX_TABS)
            assertEquals(listOf(routines, watch), r.takeLast(2))
        }
    }

    @Test fun eachModelGroupGetsItsTabs() {
        // Models without health data: Routines and Watch only.
        for (name in listOf("CASIO GMW-B5000", "CASIO GW-B5600", "CASIO EQB-1000", "CASIO ABL-100WE", "CASIO OCW-S400")) {
            assertEquals(name, listOf(routines, watch), of(name))
        }
        // An unverified model without a driver: time sync and battery only.
        assertEquals(listOf(routines, watch), of("CASIO GSR-H1000"))
        // The H5600 family: the tide is a card on Today now.
        assertEquals(listOf(today, workouts, sleep, routines, watch), of("CASIO GBX-H5600"))
        assertEquals(listOf(today, workouts, sleep, routines, watch), of("CASIO DW-H5600"))
        assertEquals("no watch known yet: as before", listOf(today, workouts, sleep, routines, watch), of(""))
    }

    @Test fun healthTabsByCapability() {
        assertEquals(true, io.github.excusemi.pulsesquared.ui.devices.WatchTabs.hasHealth("CASIO GBX-H5600"))
        assertEquals(false, io.github.excusemi.pulsesquared.ui.devices.WatchTabs.hasHealth("CASIO GMW-B5000"))
        assertEquals("no watch known yet: as before", true, io.github.excusemi.pulsesquared.ui.devices.WatchTabs.hasHealth(""))
        assertTrue(TabCaps.of("CASIO GMW-B5000").alarmCount > 0)
    }

    @Test fun notificationRowsOnlyForWatchesThatShowNotifications() {
        org.junit.Assert.assertTrue(io.github.excusemi.pulsesquared.TabCaps.of("CASIO GBX-H5600").notifications)
        org.junit.Assert.assertFalse(io.github.excusemi.pulsesquared.TabCaps.of("CASIO GMW-B5000").notifications)
        org.junit.Assert.assertFalse(io.github.excusemi.pulsesquared.TabCaps.of("CASIO GW-B5600").notifications)
    }
}

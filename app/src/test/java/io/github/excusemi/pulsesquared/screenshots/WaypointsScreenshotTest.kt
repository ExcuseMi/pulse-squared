package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.SourceState
import io.github.excusemi.pulsesquared.plugin.workoutroutes.FeatureSketch
import io.github.excusemi.pulsesquared.plugin.workoutroutes.LocalFeatureMap
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.WAYPOINTS_ROW_TAG
import io.github.excusemi.pulsesquared.ui.device.WatchButtonContent
import io.github.excusemi.pulsesquared.ui.device.WatchButtonUi
import io.github.excusemi.pulsesquared.ui.settings.PhoneEventsContent
import io.github.excusemi.pulsesquared.ui.settings.PhoneEventsUi
import io.github.excusemi.pulsesquared.ui.settings.WAYPOINTS_TAG
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import io.github.excusemi.pulsesquared.waypoints.Waypoint
import java.time.ZoneOffset
import org.junit.Test
import org.robolectric.annotation.Config

/** Places and waypoints: the map (a plain ground with the marks: no tiles in tests), Places, Waypoints; empty and with items; the Watch tab row; the button step. */
class WaypointsScreenshotTest : ScreenshotTest() {
    private val home = Place("home", "Home", 52.0800, 4.3100, 150)
    private val work = Place("area:1", "Work", 52.0700, 4.2950, 300)
    private val points = listOf(
        Waypoint("w3", 1_765_100_000_000L, 52.0765, 4.3040, 8f, "Lange Voorhout"),
        Waypoint("w2", 1_765_000_000_000L, 52.0702, 4.2955, 15f, "Work"),
        Waypoint("w1", 1_764_900_000_000L, 52.0850, 4.3200, null, ""),
    )
    private val base = PhoneEventsUi(
        sources = PhoneSource.entries.associateWith { SourceState(it == PhoneSource.HOME) },
        home = home, areas = listOf(work), waypointsShown = true, zone = ZoneOffset.UTC, hour24 = true,
    )

    private fun page(ui: PhoneEventsUi): @Composable () -> Unit = {
        CompositionLocalProvider(LocalFeatureMap provides { a, p, inks, tap, m -> FeatureSketch(a, p, inks, tap, m) }) { PhoneEventsContent(ui) }
    }
    private val withItems = page(base.copy(waypoints = points))
    // Places far apart (a city and a town 40 km away, a pool near the second): each a dot with its name, the circles too small to show.
    private val far = page(base.copy(home = Place("home", "Home", 52.3700, 4.8900, 150),
        areas = listOf(Place("area:1", "Werk", 52.0900, 5.1200, 500), Place("area:2", "Zwembad", 52.1050, 5.1800, 150)), waypointsShown = false))
    // Only the button saves them so far: no places on, no waypoints yet.
    private val empty = page(PhoneEventsUi(waypointsShown = true, zone = ZoneOffset.UTC))
    private fun toList() { composeRule.onNodeWithTag(WAYPOINTS_TAG).performScrollTo() }

    @Test fun withItemsLight() = snap("places_waypoints", false, content = withItems)
    @Test fun withItemsListLight() = snap("places_waypoints_list", false, before = ::toList, content = withItems)
    @Test fun emptyLight() = snap("places_waypoints_empty", false, content = empty)
    @Test @Config(qualifiers = "+nl") fun withItemsDutch() = snap("places_waypoints_nl", false, content = withItems)
    @Test @Config(qualifiers = "+nl") fun withItemsListDutch() = snap("places_waypoints_list_nl", false, before = ::toList, content = withItems)
    @Test @Config(qualifiers = "+nl") fun withItemsDutchDark() = snap("places_waypoints_nl", true, content = withItems)
    @Test fun farLight() = snap("places_far", false, content = far)
    @Test @Config(qualifiers = "+nl") fun farDutch() = snap("places_far_nl", false, content = far)
    @Test @Config(qualifiers = "+nl") fun farDutchDark() = snap("places_far_nl", true, content = far)
    @Test @Config(qualifiers = "+nl") fun emptyDutch() = snap("places_waypoints_empty_nl", false, content = empty)

    private val tab = @Composable { DeviceContent(DeviceUi("GBX-H5600", 80), DeviceLinks(), waypoints = 3) }
    @Test fun watchTabRow() = snap("device_waypoints_row", false, before = { composeRule.onNodeWithTag(WAYPOINTS_ROW_TAG).performScrollTo() }, content = tab)
    @Test @Config(qualifiers = "+nl") fun watchTabRowDutch() = snap("device_waypoints_row_nl", false, before = { composeRule.onNodeWithTag(WAYPOINTS_ROW_TAG).performScrollTo() }, content = tab)

    private val button = @Composable { WatchButtonContent(WatchButtonUi(listOf(ButtonStep.Ring, ButtonStep.Waypoint)), onBack = {}) }
    @Test fun buttonStep() = snap("watch_button_waypoint", false, content = button)
    @Test @Config(qualifiers = "+nl") fun buttonStepDutch() = snap("watch_button_waypoint_nl", false, content = button)
}

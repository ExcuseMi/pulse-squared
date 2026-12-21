package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.onAllNodesWithTag
import io.github.excusemi.pulsesquared.ui.design.LocalShortLink
import io.github.excusemi.pulsesquared.ui.design.SaveState
import io.github.excusemi.pulsesquared.worldtime.CityPicker
import io.github.excusemi.pulsesquared.worldtime.WorldTimePage
import io.github.excusemi.pulsesquared.worldtime.WorldTimeUi
import io.github.excusemi.pulsesquared.worldtime.WorldZones
import io.github.excusemi.pulsesquared.worldtime.ZoneChoice
import java.time.ZoneId
import java.time.ZonedDateTime
import org.avmedia.gshockapi.driver.WorldCity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The world time page of a GW-B5600 (five world cities): read at its last sync (stale ink), one pick waiting for the
 * watch (a city outside the watch's own table, with its note), and the city list with a search.
 */
class WorldTimeScreenshotTest : ScreenshotTest() {
    private val zone = ZoneId.of("Europe/Brussels")
    private val nowMs = ZonedDateTime.of(2026, 12, 1, 14, 20, 0, 0, zone).toInstant().toEpochMilli()
    private val readMs = nowMs - 2 * 3600_000L

    private val away = WorldTimeUi(
        slots = 5, names = listOf("LONDON", "NEW YORK", "TOKYO", "", "SYDNEY"), readAtMs = readMs, fresh = false,
        waiting = listOf(WorldCity(4, "Mexico City", "America/Mexico_City")), connected = false, homeZone = "Europe/Brussels", nowMs = nowMs,
    )
    private val connected = away.copy(fresh = true, waiting = emptyList(), connected = true, readAtMs = nowMs)

    @Test fun awayLight() = snap("worldtime_away", false) { WorldTimePage(away) }
    @Test fun awayDark() = snap("worldtime_away", true) { WorldTimePage(away) }
    @Test @Config(qualifiers = "+nl") fun awayDutch() = snap("worldtime_away_nl", false) { WorldTimePage(away) }
    @Test fun connectedLight() = snap("worldtime_connected", false) { WorldTimePage(connected) }
    /** A GBX-H5600: one world city, set through the app but not checked on a watch yet. */
    private val h5600 = WorldTimeUi(slots = 1, checked = false, names = listOf("NEW YORK"), readAtMs = nowMs, fresh = true, connected = true,
        shortLink = false, homeZone = "Europe/Paris", nowMs = nowMs)

    @Test fun h5600Light() = snap("worldtime_h5600", false) { WorldTimePage(h5600) }
    @Test fun h5600Dark() = snap("worldtime_h5600", true) { WorldTimePage(h5600) }
    @Test @Config(qualifiers = "+nl") fun h5600Dutch() = snap("worldtime_h5600_nl", false) { WorldTimePage(h5600) }

    @Test fun theNotCheckedLineOnlyWhereItIsNotChecked() {
        composeRule.setContent { WorldTimePage(h5600) }
        composeRule.onNodeWithTag("worldtime-not-checked").assertIsDisplayed()
    }

    @Test fun readOnlyLight() = snap("worldtime_read_only", false) { WorldTimePage(WorldTimeUi(slots = 0, homeZone = "Europe/Brussels", nowMs = nowMs)) }
    @Test fun pickerLight() = snap("worldtime_picker", false) { CityPicker(2, WorldZones.shared, nowMs, initialQuery = "new", onBack = {}) {} }
    @Test fun pickerDark() = snap("worldtime_picker", true) { CityPicker(2, WorldZones.shared, nowMs, initialQuery = "new", onBack = {}) {} }
    @Test @Config(qualifiers = "+nl") fun pickerDutch() = snap("worldtime_picker_nl", false) { CityPicker(2, WorldZones.shared, nowMs, initialQuery = "brus", onBack = {}) {} }

    /** A tap on a city opens the list for its slot; a search and a tap pick that zone for that slot. */
    @Test fun aTapOnASlotPicksAZoneForIt() {
        val picked = mutableListOf<Pair<Int, ZoneChoice>>()
        composeRule.setContent {
            CompositionLocalProvider(LocalShortLink provides true) {
                WorldTimePage(connected.copy(save = SaveState.Idle), onPick = { s, c -> picked += s to c })
            }
        }
        composeRule.onNodeWithTag("worldtime-slot:3").performClick()
        composeRule.onNodeWithTag("worldtime-search").performTextInput("osaka")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("worldtime-zone:Asia/Tokyo", useUnmergedTree = true).assertDoesNotExist()
        // A search that finds Tokyo.
        composeRule.onNodeWithTag("worldtime-search").performTextClearance()
        composeRule.onNodeWithTag("worldtime-search").performTextInput("tokyo")
        composeRule.onNodeWithTag("worldtime-zone:Asia/Tokyo").assertIsDisplayed().performClick()
        assertEquals(listOf(3), picked.map { it.first })
        assertEquals("Asia/Tokyo", picked.single().second.zone)
        assertEquals("Tokyo", picked.single().second.english)
        // The page is back.
        composeRule.onNodeWithTag("worldtime-cities").assertIsDisplayed()
        composeRule.onNodeWithTag("worldtime-not-checked").assertDoesNotExist()
    }

    @Test fun aWaitingPickSaysSoAndCanBeCancelled() {
        var cancelled = 0
        composeRule.setContent { WorldTimePage(away, onCancel = { cancelled++ }) }
        composeRule.onNodeWithTag("worldtime-waits:4", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("worldtime-cancel").performScrollTo().performClick()
        assertEquals(1, cancelled)
        // Kept values show their small clock; the waiting pick does not.
        assertEquals(4, composeRule.onAllNodesWithTag("stale-mark", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}

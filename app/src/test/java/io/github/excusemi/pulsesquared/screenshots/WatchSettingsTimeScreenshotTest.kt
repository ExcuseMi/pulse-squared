package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.MainRoutes
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.device.ALMANAC_ROW_TAG
import io.github.excusemi.pulsesquared.ui.device.AlmanacRow
import io.github.excusemi.pulsesquared.ui.device.WORLD_TIME_ROW_TAG
import io.github.excusemi.pulsesquared.ui.device.WatchSettingsContent
import io.github.excusemi.pulsesquared.ui.device.WatchSettingsLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Watch settings > Time and button with World time and the sunrise and sunset place: the switch "Sunrise and sunset
 * here" with its not-checked note, on a GBX-H5600 also what to choose on the watch.
 */
class WatchSettingsTimeScreenshotTest : ScreenshotTest() {
    private val dwValues = mapOf<String, Any>("auto_light" to true, "light_duration" to "short", "phone_almanac_location" to false)
    private val dw = CategoryUi(SettingsCatalog.WATCH, SaverState(shown = dwValues, confirmed = dwValues), TestCaps.of("DW-H5600"), connected = true)
    private val gbxValues = mapOf<String, Any>("auto_light" to true, "light_duration" to "long", "phone_almanac_location" to false)
    private val gbx = CategoryUi(SettingsCatalog.WATCH, SaverState(shown = gbxValues, confirmed = gbxValues), TestCaps.GBX_H5600, connected = true)
    private val time = "From the phone, last set 1:40 PM"
    private val toGroup: () -> Unit = { composeRule.onNodeWithTag(ALMANAC_ROW_TAG).performScrollTo(); Unit }

    @androidx.compose.runtime.Composable private fun Dw() =
        WatchSettingsContent(dw, null, time = time, worldTime = "Tokyo", hasWorldTime = true, almanac = AlmanacRow.PHONE)

    @androidx.compose.runtime.Composable private fun Gbx() =
        WatchSettingsContent(gbx, null, time = time, functions = {}, worldTime = "London, New York", hasWorldTime = true, almanac = AlmanacRow.PHONE_OR_TIDE)

    @Test fun dwLight() = snap("watch_settings_time_dw", false, before = toGroup) { Dw() }
    @Test fun dwDark() = snap("watch_settings_time_dw", true, before = toGroup) { Dw() }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dwDutch() = snap("watch_settings_time_dw_nl_360", false, before = toGroup) { Dw() }
    @Test fun gbxLight() = snap("watch_settings_time_gbx", false, before = toGroup) { Gbx() }
    @Test fun gbxDark() = snap("watch_settings_time_gbx", true, before = toGroup) { Gbx() }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun gbxDutch() = snap("watch_settings_time_gbx_nl_360", false, before = toGroup) { Gbx() }

    // The face read gave nothing: its state and Try again under the heading, not an empty heading.
    private val faceNone = CategoryUi(SettingsCatalog.FACES, SaverState(), TestCaps.GBX_H5600, connected = true, read = true)
    @Test fun faceNotReadLight() = snap("watch_settings_face_not_read", false) { WatchSettingsContent(gbx, faceNone, time = time) }

    /** World time opens its page. */
    @Test fun theRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        composeRule.setContent {
            WatchSettingsContent(gbx, null, links = WatchSettingsLinks(worldTime = { opened += "world" }),
                time = time, worldTime = "", hasWorldTime = true, almanac = AlmanacRow.PHONE_OR_TIDE)
        }
        composeRule.onNodeWithTag(WORLD_TIME_ROW_TAG).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.worldtime_empty)).assertIsDisplayed()
        composeRule.onNodeWithTag(WORLD_TIME_ROW_TAG).performClick()
        assertEquals(listOf("world"), opened)
    }

    /** On the GBX-H5600 the same switch, off until switched on, and the note says what to choose on the watch. */
    @Test fun theGbxHasTheSwitchAndItsNote() {
        val changes = mutableListOf<Pair<String, Any>>()
        composeRule.setContent { WatchSettingsContent(gbx, null, time = time, almanac = AlmanacRow.PHONE_OR_TIDE, onChangeLight = { id, v -> changes += id to v }) }
        composeRule.onNodeWithTag(ALMANAC_ROW_TAG).performScrollTo()
        composeRule.onNode(isToggleable() and hasAnyAncestor(hasTestTag(ALMANAC_ROW_TAG))).performClick()
        assertEquals(listOf<Pair<String, Any>>("phone_almanac_location" to true), changes)
        composeRule.onNodeWithText(str(R.string.watchsettings_almanac_not_checked) + " " + str(R.string.watchsettings_almanac_choice)).assertExists()
    }

    /** The DW-H5600's switch writes the catalog's phone setting, as its card row did. */
    @Test fun theSwitchChangesTheCatalogSetting() {
        val changes = mutableListOf<Pair<String, Any>>()
        composeRule.setContent { WatchSettingsContent(dw, null, time = time, almanac = AlmanacRow.PHONE, onChangeLight = { id, v -> changes += id to v }) }
        composeRule.onNodeWithTag(ALMANAC_ROW_TAG).performScrollTo()
        composeRule.onNode(isToggleable() and hasAnyAncestor(hasTestTag(ALMANAC_ROW_TAG))).performClick()
        composeRule.onNodeWithText(str(R.string.watchsettings_almanac_not_checked)).assertExists()
        composeRule.onNodeWithTag(WORLD_TIME_ROW_TAG).assertDoesNotExist()
        assertEquals(listOf<Pair<String, Any>>("phone_almanac_location" to true), changes)
    }

    @Test fun whichRowEachWatchGets() {
        assertEquals(AlmanacRow.PHONE, AlmanacRow.of(phone = true, tide = false))
        assertEquals(AlmanacRow.PHONE_OR_TIDE, AlmanacRow.of(phone = true, tide = true))
        assertNull(AlmanacRow.of(phone = false, tide = true))
        assertNull(AlmanacRow.of(phone = false, tide = false))
        assertTrue(io.github.excusemi.pulsesquared.almanac.AlmanacPlace.hasAlmanac("CASIO DW-H5600"))
        assertTrue(io.github.excusemi.pulsesquared.almanac.AlmanacPlace.hasAlmanac("CASIO GBX-H5600"))
        // Its own route, so remote help's open reaches it too.
        assertTrue(Screens.WorldTime in MainRoutes.subPages)
        assertTrue(Screens.WorldTime in Screens.all)
    }
}

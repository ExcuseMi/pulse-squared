package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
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
import io.github.excusemi.pulsesquared.almanac.AlmanacSource
import io.github.excusemi.pulsesquared.almanac.AlmanacStatus
import io.github.excusemi.pulsesquared.almanac.AlmanacWrite
import io.github.excusemi.pulsesquared.ui.device.AlmanacRow
import io.github.excusemi.pulsesquared.ui.device.AlmanacPlaceRow
import io.github.excusemi.pulsesquared.ui.device.AlmanacUi
import io.github.excusemi.pulsesquared.ui.device.WORLD_TIME_ROW_TAG
import io.github.excusemi.pulsesquared.ui.device.WatchSettingsContent
import io.github.excusemi.pulsesquared.ui.device.WatchSettingsLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Watch settings > Time and widgets with World time and the sunrise and sunset place: what is sent,
 * with its not-checked note, on a GBX-H5600 also what to choose on the watch.
 */
class WatchSettingsTimeScreenshotTest : ScreenshotTest() {
    private val dwValues = mapOf<String, Any>("auto_light" to true, "light_duration" to "short")
    private val dw = CategoryUi(SettingsCatalog.WATCH, SaverState(shown = dwValues, confirmed = dwValues), TestCaps.of("DW-H5600"), connected = true)
    private val gbxValues = mapOf<String, Any>("auto_light" to true, "light_duration" to "long")
    private val gbx = CategoryUi(SettingsCatalog.WATCH, SaverState(shown = gbxValues, confirmed = gbxValues), TestCaps.GBX_H5600, connected = true)
    private val time = "From the phone, last set 1:40 PM"
    private val toGroup: () -> Unit = { composeRule.onNodeWithTag(ALMANAC_ROW_TAG).performScrollTo(); Unit }

    @androidx.compose.runtime.Composable private fun Dw() =
        WatchSettingsContent(dw, null, time = time, worldTime = "Tokyo", hasWorldTime = true, almanac = AlmanacRow.PHONE, almanacUi = AlmanacUi(zone))

    @androidx.compose.runtime.Composable private fun Gbx() =
        WatchSettingsContent(gbx, null, time = time, functions = {}, worldTime = "London, New York", hasWorldTime = true, almanac = AlmanacRow.PHONE_OR_TIDE, almanacUi = AlmanacUi(phone))

    @Test fun dwLight() = snap("watch_settings_time_dw", false, before = toGroup) { Dw() }
    @Test fun dwDark() = snap("watch_settings_time_dw", true, before = toGroup) { Dw() }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dwDutch() = snap("watch_settings_time_dw_nl_360", false, before = toGroup) { Dw() }
    @Test fun gbxLight() = snap("watch_settings_time_gbx", false, before = toGroup) { Gbx() }
    @Test fun gbxDark() = snap("watch_settings_time_gbx", true, before = toGroup) { Gbx() }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun gbxDutch() = snap("watch_settings_time_gbx_nl_360", false, before = toGroup) { Gbx() }

    // The place for sunrise and sunset: what is used and when it reached the watch. Made-up places, a fixed time of today.
    private val at = java.time.LocalDate.now().atTime(22, 33).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val phone = AlmanacStatus(AlmanacSource.PHONE, fixAtMs = at, write = AlmanacWrite.CONFIRMED, writtenAtMs = at)
    private val zone = AlmanacStatus(AlmanacSource.ZONE, "Berlin", write = AlmanacWrite.CONFIRMED, writtenAtMs = at)

    private fun almanac(name: String, status: AlmanacStatus, dark: Boolean = false, chosen: String? = null, searching: Boolean = false) =
        snap("watch_settings_almanac_$name", dark, before = toGroup) {
            WatchSettingsContent(gbx, null, time = time, functions = {}, worldTime = "London, New York", hasWorldTime = true, almanac = AlmanacRow.PHONE_OR_TIDE,
                almanacUi = AlmanacUi(status, listOf("home" to str(R.string.phoneev_place_home), "area:c" to "Cabin"), chosen, searching = searching))
        }

    @Test fun almanacPhone() = almanac("phone", phone)
    @Test fun almanacPhoneDark() = almanac("phone", phone, dark = true)
    private val old get() = phone.copy(fixAtMs = System.currentTimeMillis() - 3 * 24 * 60 * 60_000L - 60_000)
    @Test fun almanacOld() = almanac("old", old)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun almanacOldDutch() = almanac("old_nl_360", old)
    @Test @Config(qualifiers = "de-w360dp-h740dp-420dpi") fun almanacOldGerman() = almanac("old_de_360", old)
    @Test fun almanacSearching() = almanac("searching", phone, searching = true)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun almanacSearchingDutch() = almanac("searching_nl_360", phone, searching = true)
    @Test @Config(qualifiers = "de-w360dp-h740dp-420dpi") fun almanacSearchingGerman() = almanac("searching_de_360", phone, searching = true)
    @Test fun almanacZone() = almanac("zone", zone)
    @Test fun almanacNotSent() = almanac("not_sent", zone.copy(write = null, writtenAtMs = null))
    @Test fun almanacChosen() = almanac("chosen", AlmanacStatus(AlmanacSource.CHOSEN, "Cabin", write = AlmanacWrite.CONFIRMED, writtenAtMs = at), chosen = "area:c")
    @Test fun almanacGone() = almanac("gone", phone.copy(gone = true))
    @Test fun almanacNone() = almanac("none", AlmanacStatus(AlmanacSource.NONE))
    @Test fun almanacRefused() = almanac("refused", phone.copy(write = AlmanacWrite.REFUSED))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun almanacZoneDutch() = almanac("zone_nl_360", zone)
    @Test @Config(qualifiers = "de-w360dp-h740dp-420dpi") fun almanacZoneGerman() = almanac("zone_de_360", zone)
    @Test @Config(qualifiers = "de-w360dp-h740dp-420dpi") fun almanacRefusedGerman() = almanac("refused_de_360", phone.copy(write = AlmanacWrite.REFUSED))

    private fun choice(name: String) {
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme {
                AlmanacPlaceRow(AlmanacUi(zone, listOf("home" to str(R.string.phoneev_place_home), "area:c" to "Cabin"), granted = false), open = true)
            }
        }
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/watch_settings_almanac_choice${name}_light.png")
    }
    @Test fun almanacChoice() = choice("")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun almanacChoiceDutch() = choice("_nl_360")
    @Test @Config(qualifiers = "de-w360dp-h740dp-420dpi") fun almanacChoiceGerman() = choice("_de_360")

    /** The row opens the choice: a place, Automatic, Add a place, and the permission only while it is missing. */
    @Test fun theChoiceOffersEachWay() {
        val chosen = mutableListOf<String?>()
        var added = 0
        var allowed = 0
        var granted by androidx.compose.runtime.mutableStateOf(false)
        composeRule.setContent {
            AlmanacPlaceRow(AlmanacUi(zone, listOf("area:c" to "Cabin"), granted = granted, onChoose = { chosen += it }, onAdd = { added++ }, onAllow = { allowed++ }),
                androidx.compose.ui.Modifier.testTag(ALMANAC_ROW_TAG))
        }
        fun pick(text: String) {
            composeRule.onNodeWithTag(ALMANAC_ROW_TAG).performClick()
            composeRule.onNodeWithText(text).performClick()
        }
        pick("Cabin")
        pick(str(R.string.phoneev_add_area))
        pick(str(R.string.almanac_allow))
        assertEquals(listOf<String?>("area:c"), chosen)
        assertEquals(1 to 1, added to allowed)
        granted = true
        composeRule.onNodeWithTag(ALMANAC_ROW_TAG).performClick()
        composeRule.onNodeWithText(str(R.string.almanac_allow)).assertDoesNotExist()
    }

    // The face read gave nothing: its state and Try again under the heading, not an empty heading.
    private val faceNone = CategoryUi(SettingsCatalog.FACES, SaverState(), TestCaps.GBX_H5600, connected = true, read = true)
    @Test fun faceNotReadLight() = snap("watch_settings_face_not_read", false) { WatchSettingsContent(gbx, faceNone, time = time) }

    /** World time opens its page. */
    @Test fun theRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        composeRule.setContent {
            WatchSettingsContent(gbx, null, links = WatchSettingsLinks(worldTime = { opened += "world" }),
                time = time, worldTime = "", hasWorldTime = true, almanac = AlmanacRow.PHONE_OR_TIDE, almanacUi = AlmanacUi(phone))
        }
        composeRule.onNodeWithTag(WORLD_TIME_ROW_TAG).performScrollTo().assertIsDisplayed()
        composeRule.onNode(androidx.compose.ui.test.hasText(str(R.string.worldtime_empty)) and
            androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(WORLD_TIME_ROW_TAG)), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag(WORLD_TIME_ROW_TAG).performClick()
        assertEquals(listOf("world"), opened)
    }

    /** On the GBX-H5600 the note says what to choose on the watch; on the others that it is not checked yet. */
    @Test fun theNotes() {
        var row by androidx.compose.runtime.mutableStateOf(AlmanacRow.PHONE_OR_TIDE)
        composeRule.setContent { WatchSettingsContent(gbx, null, time = time, almanac = row, almanacUi = AlmanacUi(phone)) }
        composeRule.onNodeWithText(str(R.string.watchsettings_almanac_choice)).assertExists()
        row = AlmanacRow.PHONE
        composeRule.onNodeWithText(str(R.string.watchsettings_almanac_not_checked)).assertExists()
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

package io.github.excusemi.pulsesquared.ui.watchhealth

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The face choice offers the faces of the connected model: DW-H5600 1 to 3, GBX-H5600 1 to 4 (Tide). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WatchFacesPerModelUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(tide: Boolean) {
        val caps = if (tide) io.github.excusemi.pulsesquared.catalog.TestCaps.GBX_H5600 else io.github.excusemi.pulsesquared.catalog.TestCaps.H5600_PLAIN
        rule.setContent { CategoryContent(CategoryUi(SettingsCatalog.FACES, SaverState(shown = mapOf("watch_face" to "time_only")), caps, connected = true)) }
        rule.onNodeWithTag("setting:Watch face").performClick()
        rule.onNodeWithText("Steps").assertExists()
    }

    @Test fun aDwH5600IsOfferedThreeFaces() {
        open(tide = false)
        rule.onNodeWithText("Tide").assertDoesNotExist()
    }

    @Test fun aGbxH5600IsOfferedTheTideFaceToo() {
        open(tide = true)
        rule.onNodeWithText("Tide").assertExists()
    }
}

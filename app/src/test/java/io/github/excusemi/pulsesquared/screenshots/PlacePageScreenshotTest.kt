package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.plugin.workoutroutes.AreaSketch
import io.github.excusemi.pulsesquared.plugin.workoutroutes.LocalAreaMap
import io.github.excusemi.pulsesquared.ui.settings.PlacePage
import org.junit.Test
import org.robolectric.annotation.Config

/** A place's page: the map (a plain ground with the circle: no tiles in tests), name, radius, position, Remove. */
class PlacePageScreenshotTest : ScreenshotTest() {
    private val work = Place("area:1", "Werk", 52.07, 4.30, 500)
    private val home = Place("home", "Home", 52.08, 4.31, 150)

    private fun page(p: Place): @Composable () -> Unit = {
        CompositionLocalProvider(LocalAreaMap provides { _, color, _, m -> AreaSketch(color, m) }) {
            PlacePage(p, onBack = {}, onChange = {}, onLocate = {}, onRemove = {})
        }
    }

    @Test fun areaLight() = snap("place_page_area", false, content = page(work))
    @Test fun areaDark() = snap("place_page_area", true, content = page(work))
    @Test fun homeLight() = snap("place_page_home", false, content = page(home))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun areaDutchNarrow() = snap("place_page_area_nl_360", false, content = page(work))
}

package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.ui.today.OldLayout
import io.github.excusemi.pulsesquared.ui.today.OldPlace
import io.github.excusemi.pulsesquared.ui.today.StoredLayout
import io.github.excusemi.pulsesquared.ui.today.TodayCards
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayPluginCard
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Item 40, Customizable Today at 360 dp (made-up data): Today with Edit Today, edit mode, and two half cards side by side. */
@Config(qualifiers = "w360dp-h1100dp-420dpi")
class Fix40TodayLayoutScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 24)
    private val night = today.minusDays(1).atTime(23, 10).let { start ->
        NightRow(today.toString(), score = 78, fellAsleep = start.toString(), wokeUp = start.plusMinutes(452).toString(),
            totalMin = 447, deepMin = 95, lightMin = 287, remMin = 65, awakeMin = 5, hr = 54, breathing = 14.2f)
    }
    private val workout = WorkoutMapper.map(WorkoutTestData.session(sport = 1, laps = 5, samples = 90), 1L).workout
    private val ui = TodayUi(steps = 6420, goal = 8000, distanceKm = 4.7f, kcal = 312, activeMin = 48, hrNow = 64, hrRest = 52, hrMin = 47, hrMax = 131,
        battery = 83, lastNight = night, lastWorkout = workout)
    private val weather = TodayPluginCard("weather", PluginCard("now", "Weather now", listOf(UiBlock.Value("Outside", "12", "°C"))))
    private val plugins = listOf(weather)
    /** As an earlier release saved it: night and workout half wide, side by side; the trends hidden. */
    private val paired = OldLayout(listOf(OldPlace("steps"), OldPlace("heart"), OldPlace("night", half = true), OldPlace("workout", half = true),
        OldPlace(TodayCards.plugin("weather", null, "now")), OldPlace("trends", shown = false), OldPlace("table"), OldPlace("insight")))

    @androidx.compose.runtime.Composable
    private fun content(layout: StoredLayout? = null, editing: Boolean = false) =
        TodayContent(ui, today = today, pluginCards = plugins, layout = layout, onLayout = {}, editing = editing)

    private val toEdit = { composeRule.onNodeWithTag("today-edit").performScrollTo(); Unit }
    private val toPair = { composeRule.onNodeWithTag("today-card:workout").performScrollTo(); Unit }

    @Test fun todayEnglish() = snap("fix40_today_en_360", false, before = toEdit) { content() }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun todayDutch() = snap("fix40_today_nl_360", false, before = toEdit) { content() }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun todayDutchDark() = snap("fix40_today_nl_360", true, before = toEdit) { content() }
    @Test fun editEnglish() = snap("fix40_edit_en_360", false) { content(editing = true) }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun editDutch() = snap("fix40_edit_nl_360", false) { content(editing = true) }
    @Test fun editAddEnglish() = snap("fix40_edit_add_en_360", false, before = { composeRule.onNodeWithTag("today-edit-done").performScrollTo(); Unit }) { content(paired, editing = true) }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun editAddDutch() = snap("fix40_edit_add_nl_360", false, before = { composeRule.onNodeWithTag("today-edit-done").performScrollTo(); Unit }) { content(paired, editing = true) }
    @Test fun pairEnglish() = snap("fix40_pair_en_360", false, before = toPair) { content(paired) }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun pairDutch() = snap("fix40_pair_nl_360", false, before = toPair) { content(paired) }

    /** Edit Today is one row TalkBack reads as its title and its line, with a click. */
    @Test fun editRowReadsTitleAndLine() {
        composeRule.setContent { content() }
        composeRule.onNodeWithTag("today-edit").performScrollTo()
            .assertTextContains(str(R.string.today_edit)).assertTextContains(str(R.string.today_edit_sub)).assertHasClickAction()
    }

    @Test fun aSavedPairStaysARow() {
        composeRule.setContent { content(paired) }
        fun box(id: String) = composeRule.onNodeWithTag("today-card:$id").getUnclippedBoundsInRoot()
        assertEquals(box("night").top, box("workout").top)
        assertTrue(box("night").right < box("workout").left)
        // Steps at the top with its three under it, the heart rate after them.
        assertTrue(box("steps").top < box("distance").top && box("distance").top < box("steps_hours").top && box("steps_hours").top < box("heart").top)
    }
}

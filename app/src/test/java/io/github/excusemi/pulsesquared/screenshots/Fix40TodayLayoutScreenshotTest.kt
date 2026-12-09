package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.ui.today.CardWidth
import io.github.excusemi.pulsesquared.ui.today.TodayCards
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayLayout
import io.github.excusemi.pulsesquared.ui.today.TodayPluginCard
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    private val all = TodayCards.STANDARD - TodayCards.TIDE + TodayCards.plugin("weather", null, "now")
    private val fullOnly: (String) -> Boolean = { it in TodayCards.FULL_ONLY }

    /** Night and workout half wide, side by side; the trends hidden. */
    private val paired = TodayCards.complete(null, all).let { l ->
        TodayCards.hide(TodayCards.toggleWidth(TodayCards.toggleWidth(l, TodayCards.NIGHT, fullOnly), TodayCards.WORKOUT, fullOnly), TodayCards.DAY)
    }

    @androidx.compose.runtime.Composable
    private fun content(layout: TodayLayout? = null, editing: Boolean = false) =
        TodayContent(ui, today = today, pluginCards = plugins, layout = layout, onLayout = {}, editing = editing)

    private val toEdit = { composeRule.onNodeWithTag("today-edit").performScrollTo(); Unit }
    private val toPair = { composeRule.onNodeWithTag("today-row:night+workout").performScrollTo(); Unit }

    @Test fun todayEnglish() = snap("fix40_today_en_360", false, before = toEdit) { content() }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun todayDutch() = snap("fix40_today_nl_360", false, before = toEdit) { content() }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun todayDutchDark() = snap("fix40_today_nl_360", true, before = toEdit) { content() }
    @Test fun editEnglish() = snap("fix40_edit_en_360", false) { content(editing = true) }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun editDutch() = snap("fix40_edit_nl_360", false) { content(editing = true) }
    @Test fun editAddEnglish() = snap("fix40_edit_add_en_360", false, before = { composeRule.onNodeWithTag("today-edit-done").performScrollTo(); Unit }) { content(paired, editing = true) }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun editAddDutch() = snap("fix40_edit_add_nl_360", false, before = { composeRule.onNodeWithTag("today-edit-done").performScrollTo(); Unit }) { content(paired, editing = true) }
    @Test fun pairEnglish() = snap("fix40_pair_en_360", false, before = toPair) { content(paired) }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun pairDutch() = snap("fix40_pair_nl_360", false, before = toPair) { content(paired) }

    /** Edit mode by its controls: hide, move, the width (a chart card is full width only), add a plugin card, reset and Done. */
    @Test fun editModeChangesTheLayout() {
        var saved: TodayLayout? = null
        var reset = false
        composeRule.setContent {
            var layout by remember { mutableStateOf<TodayLayout?>(null) }
            TodayContent(ui, today = today, pluginCards = plugins, layout = layout, onLayout = { l -> if (l == null) reset = true; layout = l; saved = l })
        }
        composeRule.onNodeWithTag("today-edit").performScrollTo().performClick()
        // Nothing saved yet: the plugin card shows as it did; hidden, it waits under Add a card. Steps can't be half.
        val weatherId = TodayCards.plugin("weather", null, "now")
        composeRule.onNodeWithTag("today-hide:$weatherId").performScrollTo().performClick()
        composeRule.onNodeWithTag("today-add:$weatherId").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("today-full-only:steps").assertIsDisplayed()
        composeRule.onNodeWithTag("today-hide:day").performScrollTo().performClick()
        composeRule.onNodeWithTag("today-down:steps").performClick()
        composeRule.onNode(hasText(str(R.string.today_edit_half)) and hasAnyAncestor(hasTestTag("today-width:night")), useUnmergedTree = true)
            .performScrollTo().performClick()
        assertEquals(CardWidth.HALF, saved!!.cards.first { it.id == TodayCards.NIGHT }.width)
        composeRule.onNodeWithTag("today-add:" + TodayCards.plugin("weather", null, "now")).performScrollTo().performClick()
        val l = saved!!
        val shown = TodayCards.shown(l, all).map { it.id }
        assertEquals(listOf(TodayCards.HEART, TodayCards.STEPS), shown.take(2))
        assertTrue(TodayCards.DAY !in shown)
        assertEquals(TodayCards.plugin("weather", null, "now"), shown.last())
        composeRule.onNodeWithTag("today-edit-done").performScrollTo().performClick()
        composeRule.onNodeWithTag("today-plugin:now").performScrollTo().assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("today-day").fetchSemanticsNodes().isEmpty())
        // Reset: back to the standard layout.
        composeRule.onNodeWithTag("today-edit").performScrollTo().performClick()
        composeRule.onNodeWithTag("today-edit-reset").performScrollTo().performClick()
        assertTrue(reset)
        assertNull(saved)
    }

    /** Edit Today is one row TalkBack reads as its title and its line, with a click. */
    @Test fun editRowReadsTitleAndLine() {
        composeRule.setContent { content() }
        composeRule.onNodeWithTag("today-edit").performScrollTo()
            .assertTextContains(str(R.string.today_edit)).assertTextContains(str(R.string.today_edit_sub)).assertHasClickAction()
    }

    @Test fun halfWidthCardsShareARow() {
        composeRule.setContent { content(paired) }
        composeRule.onNodeWithTag("today-row:night+workout").performScrollTo().assertIsDisplayed()
        assertEquals(CardWidth.HALF, paired.cards.first { it.id == TodayCards.NIGHT }.width)
    }
}

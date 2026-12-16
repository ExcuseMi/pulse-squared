package io.github.excusemi.pulsesquared.search

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.excusemi.pulsesquared.MainTabsHost
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.TabNav
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.openSearchResult
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsLinks
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Search on screen: the results with their path, a tap opens the page at the row, the row is marked. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class SearchUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun clear() = SearchFocus.clear()

    private val units = SearchEntry("settings/units", "Units", "Kilometres or miles", listOf("App settings"), Screens.Settings.route, words = listOf("Kilometres", "Miles"))
    private val trouble = SearchEntry("settings/troubleshooting", "Troubleshooting", null, listOf("App settings", "About and updates"), Screens.Settings.route)
    private val light = SearchEntry(SearchKeys.catalog("light_duration"), "Light duration", "How long the light stays on", listOf("Watch", "Watch settings", "Light"),
        Screens.WatchSettings.route, Screens.Device.route, icon = SearchIcon.WATCH)
    private val entries = listOf(units, trouble, light)

    private val marked = SemanticsMatcher.expectValue(SearchHighlighted, true)

    @Test fun resultsShowTheRowAndItsPathAndOpenIt() {
        val opened = mutableListOf<SearchEntry>()
        rule.setContent { SearchContent(entries, onOpen = { opened += it }, focus = false) }
        rule.onNodeWithTag(SEARCH_FIELD_TAG).performTextInput("miles")
        rule.onNodeWithText("Units").assertIsDisplayed()
        rule.onNodeWithText("App settings").assertIsDisplayed()
        rule.onNodeWithTag(searchResultTag(units)).performClick()
        assertEquals(listOf(units), opened)
    }

    @Test fun nothingFoundSaysSo() {
        rule.setContent { SearchContent(entries, initial = "zebra", focus = false) }
        rule.onNodeWithText("Nothing found for zebra").assertIsDisplayed()
    }

    @Test fun theOpenedRowIsMarked() {
        SearchFocus.go(units)
        rule.setContent { SettingsContent(SettingsUi()) }
        rule.waitUntil(3_000) { rule.onAllNodes(marked).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(marked).assertIsDisplayed()
    }

    @Test fun aRowFurtherDownIsBroughtIntoViewAndMarked() {
        SearchFocus.go(trouble)
        rule.setContent { SettingsContent(SettingsUi()) }
        rule.waitUntil(3_000) { rule.onAllNodes(marked).fetchSemanticsNodes().isNotEmpty() }
        // The mark comes at once, the scroll after the page has laid out (SearchFocus waits 300 ms).
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithTag("settings-troubleshooting").assertIsDisplayed()
    }

    @Test fun theFieldOnAppSettingsShowsTheSameResults() {
        val opened = mutableListOf<SearchEntry>()
        rule.setContent {
            CompositionLocalProvider(LocalSearch provides SearchHost({ entries }) { opened += it }) { SettingsContent(SettingsUi(), links = SettingsLinks()) }
        }
        rule.onNodeWithTag(SEARCH_FIELD_TAG).performTextInput("light")
        rule.onNodeWithTag(searchResultTag(light)).performClick()
        assertEquals(listOf(light), opened)
    }

    /** The real tab host: a result of a watch page opens it in its tab, an app page above the tabs; the row is the target. */
    @Test fun aResultOpensItsPage() {
        lateinit var nav: TabNav
        val tabs = mainTabs(TabCaps())
        rule.setContent {
            MainTabsHost(tabs) { p, n ->
                nav = n
                Text("page ${p.tab}:${p.screen.route}")
            }
        }
        rule.waitForIdle()
        rule.runOnUiThread { openSearchResult(light, tabs, nav) }
        rule.waitForIdle()
        rule.onNodeWithText("page ${Screens.Device.route}:${Screens.WatchSettings.route}").assertIsDisplayed()
        assertEquals(light.key, SearchFocus.now()?.key)
        rule.runOnUiThread { openSearchResult(units, tabs, nav) }
        rule.waitForIdle()
        rule.onNodeWithText("page app:${Screens.Settings.route}").assertIsDisplayed()
    }

    /** A page of a tab this watch lacks (Workouts on a watch without health data) opens under the Watch tab. */
    @Test fun aTabThisWatchLacksFallsBackToTheWatchTab() {
        lateinit var nav: TabNav
        val tabs = mainTabs(TabCaps(health = false, worldCities = true, alarmCount = 5))
        rule.setContent { MainTabsHost(tabs) { p, n -> nav = n; Text("page ${p.tab}:${p.screen.route}") } }
        rule.waitForIdle()
        rule.runOnUiThread { openSearchResult(light.copy(route = Screens.HeartZones.route, tab = Screens.Activities.route), tabs, nav) }
        rule.waitForIdle()
        rule.onNodeWithText("page ${Screens.Device.route}:${Screens.HeartZones.route}").assertIsDisplayed()
    }
}

package io.github.excusemi.pulsesquared.plugins.discover

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.conditions.ConditionPicker
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogState
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginCatalog
import io.github.excusemi.pulsesquared.plugins.ui.AvailableList
import io.github.excusemi.pulsesquared.plugins.ui.PLUGINS_AVAILABLE_TAG
import io.github.excusemi.pulsesquared.plugins.ui.PluginsContent
import io.github.excusemi.pulsesquared.providers.ui.SourcesContent
import io.github.excusemi.pulsesquared.providers.ui.SourcesUi
import io.github.excusemi.pulsesquared.providers.ui.TriggerPickUi
import io.github.excusemi.pulsesquared.providers.ui.TriggerPickerList
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import io.github.excusemi.pulsesquared.search.PluginsSearch
import io.github.excusemi.pulsesquared.search.SearchAvailable
import io.github.excusemi.pulsesquared.search.SearchContent
import io.github.excusemi.pulsesquared.search.SearchContext
import io.github.excusemi.pulsesquared.search.SearchData
import io.github.excusemi.pulsesquared.search.SearchIndex
import io.github.excusemi.pulsesquared.search.SearchKeys
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.annotation.Config
import java.io.File

/**
 * The Pulse Squared plugins where they are useful: Routines > Plugins > Available, Notifications > Add, the trigger and
 * condition pickers (a group per plugin) and Search, each marked Plugin with Get; Get installs (off, in the runtime)
 * and continues to the plugin's page; offline the list says so quietly. The catalog is a fixture of the repository.
 */
class DiscoverScreenshotTest : ScreenshotTest() {
    private val fixture = File("../plugins/jsruntime/src/test/resources/official-plugins")

    /** The repository's plugins, plus one that adds a trigger and a condition (the repository has none yet). */
    private val entries = PluginCatalog.entries(
        fixture.walkTopDown().filter { it.isFile }.associate { "repo/" + it.relativeTo(fixture).invariantSeparatorsPath to it.readBytes() } + mapOf(
            "repo/doorbell/manifest.yaml" to """
                id: doorbell
                name: Doorbell
                version: 0.1.0
                spi: ${PluginApi.VERSION}
                description: Tells the watch when someone rings at the door. Works with a Ring or Nest doorbell.
                permissions:
                  fetch: [api.example.com]
                provides:
                  triggers:
                    - id: rang
                      name: rang_name
                  conditions:
                    - id: visitor
                      name: visitor_name
                settings:
                  - key: token
                    type: secret
                    label: token_label
                    required: true
                strings:
                  en:
                    rang_name: The doorbell rang
                    visitor_name: Someone is at the door
                    token_label: Doorbell account key
                  nl:
                    plugin.name: Deurbel
                    plugin.description: Laat het horloge weten als er iemand aanbelt. Werkt met een Ring- of Nest-deurbel.
                    rang_name: De deurbel ging
                    visitor_name: Er staat iemand aan de deur
                    token_label: Sleutel van het deurbelaccount
            """.trimIndent().toByteArray(),
            "repo/doorbell/index.js" to "on('WATCH_CONNECTION_CHANGED', () => {});\n".toByteArray(),
        ),
    )

    private val flow = MutableStateFlow(CatalogState(entries, ready = true))
    private val got = mutableListOf<String>()

    @Before fun link() {
        CatalogLink.state = flow
        CatalogLink.refresh = {}
        CatalogLink.get = { id -> got += id; flow.value = flow.value.copy(installed = flow.value.installed + id); true }
    }

    @After fun unlink() {
        CatalogLink.state = JsRuntimePlugin.catalog
        CatalogLink.refresh = { JsRuntimePlugin.refreshCatalog() }
        CatalogLink.get = { JsRuntimePlugin.getPlugin(it) }
    }

    private val language get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources.configuration.locales[0].language

    @Test fun theCatalogFiltersByRoleAndWhatIsInstalled() {
        val all = Discover.available(flow.value, "en")
        assertEquals(listOf("doorbell", "github_notifications"), all.map { it.id })
        assertEquals(listOf("github_notifications"), Discover.available(flow.value, "en", DiscoverRole.SOURCES).map { it.id })
        assertEquals(listOf("doorbell"), Discover.available(flow.value, "en", DiscoverRole.TRIGGERS).map { it.id })
        assertEquals(listOf("doorbell"), Discover.available(flow.value, "en", DiscoverRole.CONDITIONS).map { it.id })
        assertEquals(listOf("doorbell"), Discover.available(flow.value.copy(installed = setOf("github_notifications")), "en").map { it.id })
        val items = Discover.pickItems(Discover.available(flow.value, "nl", DiscoverRole.TRIGGERS), DiscoverRole.TRIGGERS, "Plug-in", { null })
        assertEquals(listOf("De deurbel ging"), items.map { it.title })
        assertEquals("Deurbel", items.single().groupName)
        assertEquals("doorbell", Discover.pluginOf(items.single().id))
        assertEquals(null, Discover.pluginOf("arrive"))
    }

    @Test fun searchFindsANotInstalledPluginByWhatItAdds() {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val available = Discover.available(flow.value, "en").map { SearchAvailable(it.id, it.name, it.line, it.sources + it.conditions + it.triggers) }
        val index = PluginsSearch.entries(SearchContext(c, data = SearchData(available = available)))
        val hit = SearchIndex.search(index, "reviews").first()
        assertEquals(SearchKeys.available("github_notifications"), hit.key)
        assertEquals("github_notifications", hit.get)
        assertEquals("doorbell", SearchIndex.search(index, "doorbell rang").first().get)
    }

    private val plugins = @Composable {
        PluginsContent(emptyList(), host = "jsruntime", available = AvailableList(Discover.available(flow.value, language)), getter = rememberGetter())
    }
    private val pluginsOffline = @Composable {
        PluginsContent(emptyList(), host = "jsruntime", available = AvailableList(Discover.available(flow.value, language), unreachable = true), getter = rememberGetter())
    }
    private val pluginsChecking = @Composable { PluginsContent(emptyList(), host = "jsruntime", available = AvailableList(emptyList(), checking = true)) }
    private val pluginsOfflineEmpty = @Composable { PluginsContent(emptyList(), host = "jsruntime", available = AvailableList(emptyList(), unreachable = true)) }
    private val notifications = @Composable {
        SourcesContent(SourcesUi(), toGet = Discover.available(flow.value, language, DiscoverRole.SOURCES), getter = rememberGetter())
    }
    private val triggers = @Composable { TriggerPickerList(TriggerPickUi(), null, {}) }
    private val conditions = @Composable { ConditionPicker(WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = null), connected = true), Rule(emptyList()), initialQuery = "") }
    private val search = @Composable {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val available = Discover.available(flow.value, language).map { SearchAvailable(it.id, it.name, it.line, it.sources + it.conditions + it.triggers) }
        SearchContent(PluginsSearch.entries(SearchContext(c, data = SearchData(available = available))), initial = "GitHub", focus = false)
    }

    private fun toAvailable() { composeRule.onNodeWithTag(PLUGINS_AVAILABLE_TAG).performScrollTo() }
    private fun toPluginGroups() { composeRule.onAllNodesWithTag("trigger-group:get:doorbell").fetchSemanticsNodes().let { if (it.isNotEmpty()) composeRule.onNodeWithTag("trigger-group:get:doorbell").performScrollTo() } }
    private fun toConditionGroup() { composeRule.onNodeWithTag("when-group:get:doorbell").performScrollTo() }
    private fun toAdd() { composeRule.onNodeWithTag("catalog:github_notifications").performScrollTo() }

    @Test fun pluginsLight() = snap("discover_plugins", false, ::toAvailable, content = plugins)
    @Test fun pluginsDark() = snap("discover_plugins", true, ::toAvailable, content = plugins)
    @Test @Config(qualifiers = "+nl") fun pluginsDutch() = snap("discover_plugins_nl", false, ::toAvailable, content = plugins)
    @Test @Config(qualifiers = "+nl") fun pluginsCheckingDutch() = snap("discover_plugins_checking_nl", false, ::toAvailable, content = pluginsChecking)
    @Test fun pluginsOfflineLight() = snap("discover_plugins_offline", false, ::toAvailable, content = pluginsOffline)
    @Test fun pluginsOfflineEmptyLight() = snap("discover_plugins_offline_empty", false, ::toAvailable, content = pluginsOfflineEmpty)
    @Test fun notificationsLight() = snap("discover_notifications", false, ::toAdd, content = notifications)
    @Test fun notificationsDark() = snap("discover_notifications", true, ::toAdd, content = notifications)
    @Test @Config(qualifiers = "+nl") fun notificationsDutch() = snap("discover_notifications_nl", false, ::toAdd, content = notifications)
    @Test fun triggersLight() = snap("discover_triggers", false, ::toPluginGroups, content = triggers)
    @Test fun triggersDark() = snap("discover_triggers", true, ::toPluginGroups, content = triggers)
    @Test @Config(qualifiers = "+nl") fun triggersDutch() = snap("discover_triggers_nl", false, ::toPluginGroups, content = triggers)
    @Test fun conditionsLight() = snap("discover_conditions", false, ::toConditionGroup, content = conditions)
    @Test fun conditionsDark() = snap("discover_conditions", true, ::toConditionGroup, content = conditions)
    @Test @Config(qualifiers = "+nl") fun conditionsDutch() = snap("discover_conditions_nl", false, ::toConditionGroup, content = conditions)
    @Test fun searchLight() = snap("discover_search", false, content = search)
    @Test fun searchDark() = snap("discover_search", true, content = search)
    @Test @Config(qualifiers = "+nl") fun searchDutch() = snap("discover_search_nl", false, content = search)

    /** Get in a picker installs (in the runtime) and continues to the plugin's page; it is not listed any more. */
    @Test fun getInAPickerInstallsAndOpensItsPage() {
        val opened = mutableListOf<String>()
        composeRule.setContent { CompositionLocalProvider(LocalOpenPluginPage provides { opened += it }) { triggers() } }
        composeRule.onNodeWithTag("trigger-group:get:doorbell").performScrollTo()
        composeRule.onNodeWithTag(GET_TAG + "doorbell").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("doorbell"), got)
        assertEquals(listOf("doorbell"), opened)
        assertEquals(0, composeRule.onAllNodesWithTag("trigger-group:get:doorbell").fetchSemanticsNodes().size)
    }

    /** On the Notifications page: GitHub notifications under Add, a tap on the row gets it too. */
    @Test fun getOnNotificationsOpensItsPage() {
        val opened = mutableListOf<String>()
        composeRule.setContent { CompositionLocalProvider(LocalOpenPluginPage provides { opened += it }) { notifications() } }
        composeRule.onNodeWithTag("catalog:github_notifications").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("github_notifications"), opened)
        assertTrue(composeRule.onAllNodesWithTag("catalog:doorbell").fetchSemanticsNodes().isEmpty())
    }

    /** A list asks for a fresh look when it opens, and again once the plugins' runtime runs if it did not yet. */
    @Test fun aListLooksAgainWhenItOpensAndWhenTheRuntimeStarts() {
        var asked = 0
        CatalogLink.refresh = { asked++ }
        flow.value = flow.value.copy(ready = false)
        composeRule.setContent { rememberCatalog() }
        composeRule.waitForIdle()
        assertEquals(0, asked)
        flow.value = flow.value.copy(ready = true)
        composeRule.waitForIdle()
        assertEquals(1, asked)
    }

    /** No "Nothing new" while the first look is on its way. */
    @Test fun checkingSaysSoNotNothingNew() {
        composeRule.setContent { pluginsChecking() }
        assertEquals(1, composeRule.onAllNodesWithText(str(io.github.excusemi.pulsesquared.R.string.dc_checking)).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText(str(io.github.excusemi.pulsesquared.R.string.dc_none)).fetchSemanticsNodes().size)
    }
}

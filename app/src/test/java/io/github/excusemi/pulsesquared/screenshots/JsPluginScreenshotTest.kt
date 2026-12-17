package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.plugin.api.UserPluginRow
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarLinkRow
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarView
import io.github.excusemi.pulsesquared.plugin.jsruntime.PhoneCalendarRow
import io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogEntry
import io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogState
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.DocsExample
import io.github.excusemi.pulsesquared.plugin.jsruntime.GitHubRepo
import io.github.excusemi.pulsesquared.plugin.jsruntime.FileDiff
import io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimePage
import io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimePagePreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.RemovedPlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.FolderView
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginChange
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.SyncReport
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.RunRecord
import io.github.excusemi.pulsesquared.plugin.jsruntime.UserPluginStore
import io.github.excusemi.pulsesquared.plugins.FakePlugin
import io.github.excusemi.pulsesquared.plugins.ui.OwnRow
import io.github.excusemi.pulsesquared.plugins.ui.PluginRow
import io.github.excusemi.pulsesquared.plugins.ui.PluginsContent
import io.github.excusemi.pulsesquared.plugins.ui.UserRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings > Plugins with JS plugins (official and the person's own), a JS plugin's page, and the runtime's pages: Add plugin, Sources, the approvals. */
class JsPluginScreenshotTest : ScreenshotTest() {
    private val example = DocsExample.plugin
    // The runtime's own lines (run statistics, what Check says) in the language of the run, as the runtime writes them.
    private val words = io.github.excusemi.pulsesquared.plugin.jsruntime.Words {
        io.github.excusemi.pulsesquared.plugin.api.PluginLocale(listOf(System.getProperty("shots.locale").orEmpty().ifEmpty { "en" }))
    }
    private val exampleManifest = (ManifestParser.parse(example.files.manifestText!!) as ManifestResult.Ok).manifest
    private val view = JsPluginView(
        example.copy(on = true, approved = setOf("event:WATCH_BUTTON_PRESSED")),
        exampleManifest,
        status = "On",
        stats = words.tr("stats_runs", "avg" to io.github.excusemi.pulsesquared.plugin.jsruntime.RunStats.ms(300_000, words.numbers), "max" to io.github.excusemi.pulsesquared.plugin.jsruntime.RunStats.ms(1_200_000, words.numbers), count = 3),
        check = io.github.excusemi.pulsesquared.plugin.jsruntime.CheckReport(exampleManifest, emptyList(), setOf("WATCH_BUTTON_PRESSED"), setOf("phone.notify")).lines(words),
        runs = listOf(
            RunRecord(1_764_000_000_000, "WATCH_BUTTON_PRESSED", listOf("would notify \"Pulse Squared\": \"Knop gedrukt\" (reason: example)"), null, dry = true),
            RunRecord(1_763_999_000_000, "WATCH_BUTTON_PRESSED", listOf("notify \"Pulse Squared\": \"Knop gedrukt\" (reason: example), refused: not approved: phone.notify"), "not approved: phone.notify"),
        ),
    )
    // A plugin that sends and receives plugin-to-plugin messages: its page names both in plain words.
    private val messagesManifest = """
        id: stress_relay
        name: Stress relay
        version: 0.1.0
        spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
        permissions:
          events: [WATCH_BUTTON_PRESSED]
          actions: [phone.notify]
          emits: [stress.detected]
          listens: [stress.detected, stress.cleared]
    """.trimIndent()
    private val messagesView = JsPluginView(
        example.copy(
            id = "stress_relay", files = io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles(mapOf("manifest.yaml" to messagesManifest, "index.js" to "on('plugin:stress.detected', (m) => log(m.from));")),
            on = true, approved = setOf("event:WATCH_BUTTON_PRESSED", "phone.notify", "emit:stress.detected", "listen:stress.detected", "listen:stress.cleared"),
        ),
        (ManifestParser.parse(messagesManifest) as ManifestResult.Ok).manifest,
        status = "On", stats = "Not run today",
    )
    private val ha = io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin()
    private val builtIn = listOf(
        PluginRow("home_assistant_mqtt", ha, "On, connected", on = true),
        PluginRow("hc", FakePlugin(id = "hc", name = "Health Connect"), "Off", on = false),
    )
    // TRMNL is a JS plugin of the app's maker: under Official, not with the person's own.
    private val users = listOf(
        UserRow("jsruntime", UserPluginRow("trmnl", "TRMNL", "On", true), official = true),
        UserRow("jsruntime", UserPluginRow("button_note", "Button note", "On", true)),
        UserRow("jsruntime", UserPluginRow("trip__arrive", "Arrive", "Off", false), group = "GitHub someone/my-plugins"),
        UserRow("jsruntime", UserPluginRow("trip__leave", "Leave", "On", true), group = "GitHub someone/my-plugins"),
        UserRow("jsruntime", UserPluginRow("rain_ahead", "Rain ahead", "On", true), group = "GitHub someone/my-plugins"),
    )
    private val own = listOf(OwnRow("jsruntime", waiting = listOf("Arrive", "Connection log"), sources = true))
    private val arrive = PluginChange(
        "trip__arrive", "Arrive", isNew = false, fromVersion = "0.1.0", toVersion = "0.2.0", source = GitHubRepo("someone/my-plugins").let { PluginSource(PluginSource.Kind.CHANNEL, it.name, it.id, "trip/arrive") },
        summary = listOf("Arrive 0.1.0 → 0.2.0", "From: GitHub someone/my-plugins (trip/arrive)", "Changed index.js (+1 -1)", "Changed manifest.yaml (+1 -1)"),
        newPermissions = listOf("watch.setSetting:step_goal"),
        diff = listOf(FileDiff("index.js", 1, 1, listOf("  on('HOME_ENTERED', (e) => {", "- phone.notify('Home', 'Welcome')", "+ watch.setSetting('step_goal', 9000, { reason: 'home' })", "  });"))),
    )
    private val leave = PluginChange(
        "trip__leave", "Leave", isNew = true, fromVersion = null, toVersion = "0.1.0", source = GitHubRepo("someone/my-plugins").let { PluginSource(PluginSource.Kind.CHANNEL, it.name, it.id, "trip/leave") },
        summary = listOf("Leave 0.1.0", "From: GitHub someone/my-plugins (trip/leave)"),
        newPermissions = listOf("event:HOME_LEFT", "phone.notify"), diff = emptyList(),
    )
    private fun entry(id: String, name: String, version: String, description: String) =
        (ManifestParser.parse("id: $id\nname: $name\nversion: $version\nspi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}\ndescription: $description\n") as ManifestResult.Ok).manifest
            .let { CatalogEntry(id, it, PluginFiles(emptyMap()), id) }
    // The official repository as read: one plugin installed, one not.
    private val catalog = CatalogState(
        entries = listOf(
            entry("github_notifications", "GitHub notifications", "0.2.1", "New GitHub notifications on the watch, at most 3 at a time of each kind."),
            entry("connection_log", "Connection log", "0.1.0", "An App log line when a watch connects or disconnects."),
        ),
        installed = setOf("connection_log"), ready = true,
    )
    // A first visit: nothing added yet.
    private val fresh = FolderView()
    private val inUse get() = FolderView(
        changes = listOf(arrive),
        last = SyncReport(1_764_000_000_000, listOf("Waiting for your OK: Arrive 0.2.0"), listOf("someone/my-plugins: note/manifest.yaml:5 spi: this app runs plugin interface 0.3.2; 9.0.0 is not compatible")),
        github = listOf(GitHubRepo("someone/my-plugins", trusted = true), GitHubRepo("someone/old-plugins", "dev")),
        // A private repository saved by an older version: not reachable now, and it can be removed.
        // In the test's language, as the runtime makes it.
        githubStates = mapOf("someone/old-plugins" to (io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimeTexts.TABLE[androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources.configuration.locales[0].language]
            ?: io.github.excusemi.pulsesquared.plugin.jsruntime.RuntimeTexts.EN).getValue("github_state_not_public").replace("{branch}", "dev")),
        removed = listOf(RemovedPlugin("button_note", "Button note", example, null, 1_764_000_000_000)),
    )

    // Calendars: one phone calendar shared and one not, one link fetched, one that failed.
    // Fetched today at 01:07 and yesterday at 23:40: the page says "today" and "yesterday" with the phone's clock.
    private val todayAt = java.time.LocalDate.now().atTime(1, 7).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val yesterdayAt = java.time.LocalDate.now().minusDays(1).atTime(23, 40).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val calendars = CalendarView(
        permission = true,
        phone = listOf(PhoneCalendarRow("1", "Family", "me@example.org", true), PhoneCalendarRow("2", "Office", "me@example.org", true, work = true)),
        links = listOf(CalendarLinkRow("l1", "Bins", todayAt, null), CalendarLinkRow("l2", "Team rota", yesterdayAt, "http:404", work = true)),
    )
    private val several = inUse.copy(changes = listOf(arrive, leave))

    private val list = @Composable { PluginsContent(builtIn, users = users, own = own) }
    @Test fun pluginsLight() = snap("js_plugins_list", dark = false) { list() }
    @Test fun pluginsDark() = snap("js_plugins_list", dark = true) { list() }
    @Test fun pluginsNoneYetLight() = snap("js_plugins_list_none_yet", dark = false) { PluginsContent(builtIn, own = listOf(OwnRow("jsruntime"))) }
    @Test fun pluginsStoppedLight() = snap("js_plugins_list_stopped", dark = false) { PluginsContent(builtIn, own = listOf(OwnRow("jsruntime", stopped = "Off: turned off after 5 failures in a row"))) }
    @Test fun pageLight() = snap("js_plugin_page", dark = false) { JsPluginPreview(view) }
    @Test fun pageDark() = snap("js_plugin_page", dark = true) { JsPluginPreview(view) }

    @Test fun pageMessagesLight() = snap("js_plugin_page_messages", dark = false) { JsPluginPreview(messagesView) }

    @Test fun addLight() = snap("js_plugins_add", dark = false) { RuntimePagePreview(fresh, RuntimePage.ADD, catalog = catalog) }
    @Test fun addDark() = snap("js_plugins_add", dark = true) { RuntimePagePreview(fresh, RuntimePage.ADD, catalog = catalog) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun addDutchLight() = snap("js_plugins_add_nl", dark = false) { RuntimePagePreview(fresh, RuntimePage.ADD, catalog = catalog) }
    @Test fun addOfficialOffLight() = snap("js_plugins_add_official_off", dark = false) { RuntimePagePreview(fresh.copy(officialOn = false), RuntimePage.ADD, catalog = catalog.copy(on = false)) }

    // A look that found no plugin for this app (the repository's are for another plugin interface): said so, not "Looking".
    private val noneForApp = CatalogState(ready = true, checked = 1_764_000_000_000, leftOut = 1)
    @Test fun addNoneForAppLight() = snap("js_plugins_add_none_for_app", dark = false) { RuntimePagePreview(fresh, RuntimePage.ADD, catalog = noneForApp) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun addNoneForAppDutchLight() = snap("js_plugins_add_none_for_app_nl", dark = false) { RuntimePagePreview(fresh, RuntimePage.ADD, catalog = noneForApp) }
    @Test fun aDoneLookWithNothingIsNotLooking() {
        composeRule.setContent { RuntimePagePreview(fresh, RuntimePage.ADD, catalog = noneForApp) }
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        assertEquals(0, composeRule.onAllNodesWithText(app.getString(io.github.excusemi.pulsesquared.plugin.jsruntime.R.string.jsruntime_official_looking)).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("official-none").assertExists()
    }
    @Test fun addInUseLight() = snap("js_plugins_add_in_use", dark = false) { RuntimePagePreview(inUse, RuntimePage.ADD, catalog = catalog) }
    @Test fun sourcesLight() = snap("js_plugins_sources", dark = false) { RuntimePagePreview(inUse, RuntimePage.SOURCES) }
    @Test fun sourcesDark() = snap("js_plugins_sources", dark = true) { RuntimePagePreview(inUse, RuntimePage.SOURCES) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun sourcesDutchLight() = snap("js_plugins_sources_nl", dark = false) { RuntimePagePreview(inUse, RuntimePage.SOURCES) }
    @Test fun sourcesFreshLight() = snap("js_plugins_sources_fresh", dark = false) { RuntimePagePreview(fresh, RuntimePage.SOURCES) }

    /** The whole page: the official repository with its switch, the added ones each one row (a tap: trust or remove), adding one. */
    @Test fun theSourcesPageIsGitHubOnlyAndEveryAddedRepositoryCanBeRemoved() {
        composeRule.setContent { RuntimePagePreview(inUse, RuntimePage.SOURCES) }
        composeRule.onNodeWithTag("official-on").assertExists()
        // No trust row under each repository: it is behind the repository's own row, with Remove.
        composeRule.onAllNodesWithTag("github-trust").assertCountEquals(0)
        listOf("someone/my-plugins", "someone/old-plugins").forEach {
            composeRule.onNodeWithTag("github:$it").performScrollTo().performClick()
            composeRule.onNodeWithTag("github-trust").assertExists()
            composeRule.onNodeWithTag("github-remove:$it").assertExists()
            composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.plugin.jsruntime.R.string.jsruntime_done)).performClick()
        }
        // The repository fields are behind "Add from GitHub (for developers)".
        composeRule.onNodeWithTag("github-repo").assertDoesNotExist()
        composeRule.onNodeWithTag("github-open").performScrollTo().performClick()
        composeRule.onNodeWithTag("github-repo").performScrollTo().assertExists()
        listOf("Tokens, channels and MQTT", "Use a folder", "Read it now", "MQTT broker", "Open a zip").forEach { composeRule.onAllNodesWithText(it).assertCountEquals(0) }
    }
    @Test fun calendarsLight() = snap("js_plugins_calendars", dark = false) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = calendars) }
    @Test fun calendarsDark() = snap("js_plugins_calendars", dark = true) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = calendars) }
    // Calendars from plugins (data role): one running, one whose plugin is off.
    private val withPlugins = calendars.copy(plugins = listOf(
        io.github.excusemi.pulsesquared.plugin.jsruntime.PluginCalendarRow("js:rota.shifts", "Shifts", "Rota", 42, todayAt),
        io.github.excusemi.pulsesquared.plugin.jsruntime.PluginCalendarRow("plugin:home_assistant_mqtt.bins", "Bin days", "Home Assistant", 1, yesterdayAt, on = false),
    ))
    private val toPlugins = { composeRule.onNodeWithTag("cal-plugin:js:rota.shifts").performScrollTo(); Unit }
    @Test fun calendarsPluginsLight() = snap("js_plugins_calendars_plugins", dark = false, before = toPlugins) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = withPlugins) }
    @Test fun calendarsPluginsDark() = snap("js_plugins_calendars_plugins", dark = true, before = toPlugins) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = withPlugins) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun calendarsPluginsDutchLight() = snap("js_plugins_calendars_plugins_nl", dark = false, before = toPlugins) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = withPlugins) }
    @Test fun calendarsWithoutPluginsHaveNoPluginGroup() {
        composeRule.setContent { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = calendars) }
        composeRule.onNodeWithTag("cal-plugin:js:rota.shifts").assertDoesNotExist()
    }

    // After a restore of a normal backup: the links are there without their addresses.
    private val restored = calendars.copy(links = listOf(
        CalendarLinkRow("l1", "Teams", null, "address_missing", work = true, hasAddress = false),
        CalendarLinkRow("l2", "Bins", todayAt, null),
    ))
    private val toEdit = { composeRule.onNodeWithTag("cal-enter-address:l1").performClick(); Unit }
    @Test fun calendarsMissingAddressLight() = snap("js_plugins_calendars_missing_address", dark = false) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = restored) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun calendarsMissingAddressDutchLight() = snap("js_plugins_calendars_missing_address_nl", dark = false) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = restored) }
    @Test fun calendarsEditLight() = snap("js_plugins_calendars_edit", dark = false, before = toEdit) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = restored) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun calendarsEditDutchLight() = snap("js_plugins_calendars_edit_nl", dark = false, before = toEdit) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = restored) }

    /** A link without its address offers Enter address on its row; saving changes that link (same id), it adds none. */
    @Test fun aLinkWithoutAddressIsEditedInPlace() {
        val edits = mutableListOf<Triple<String, String, String>>()
        composeRule.setContent { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = restored, onEditLink = { i, n, u -> edits += Triple(i, n, u); null }) }
        composeRule.onNodeWithTag("cal-enter-address:l2").assertDoesNotExist()
        composeRule.onNodeWithTag("cal-enter-address:l1").performClick()
        composeRule.onNodeWithTag("cal-edit-form:l1").assertExists()
        composeRule.onNodeWithTag("cal-url").performTextInput("webcal://example.org/teams.ics")
        composeRule.onNodeWithTag("cal-add").performClick()
        assertEquals(listOf(Triple("l1", "Teams", "webcal://example.org/teams.ics")), edits)
        composeRule.onNodeWithTag("cal-edit-form:l1").assertDoesNotExist()
        // A link with its address opens the same form from its row, the address left empty (kept).
        composeRule.onNodeWithTag("cal-edit:l2").performClick()
        composeRule.onNodeWithTag("cal-add").performClick()
        assertEquals(Triple("l2", "Bins", ""), edits.last())
    }

    /** Add a calendar is the first row of the links, above them. */
    @Test fun addACalendarIsOnTopOfTheLinks() {
        composeRule.setContent { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = calendars) }
        val add = composeRule.onNodeWithTag("cal-add-open").fetchSemanticsNode().boundsInRoot.top
        val first = composeRule.onNodeWithTag("cal-link:l1").fetchSemanticsNode().boundsInRoot.top
        val phone = composeRule.onNodeWithTag("cal-phone:1").fetchSemanticsNode().boundsInRoot.top
        assertTrue(add < first && first < phone)
    }

    @Test fun calendarsWithoutPermissionLight() = snap("js_plugins_calendars_allow", dark = false) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = CalendarView()) }
    @Test fun calendarsExactAlarmLight() = snap("js_plugins_calendars_exact", dark = false) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = calendars.copy(exactAlarmsMissing = true)) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun calendarsExactAlarmDutchLight() = snap("js_plugins_calendars_exact_nl", dark = false) { RuntimePagePreview(fresh, RuntimePage.CALENDARS, calendars = calendars.copy(exactAlarmsMissing = true)) }
    @Test fun approvalsLight() = snap("js_plugins_approvals", dark = false) { RuntimePagePreview(inUse, RuntimePage.APPROVALS) }
    @Test fun approvalsDark() = snap("js_plugins_approvals", dark = true) { RuntimePagePreview(inUse, RuntimePage.APPROVALS) }
    @Test fun approvalsSeveralLight() = snap("js_plugins_approvals_several", dark = false) { RuntimePagePreview(several, RuntimePage.APPROVALS) }
    @Test fun approveAllLight() = snap("js_plugins_approve_all", dark = false) { RuntimePagePreview(several, RuntimePage.APPROVALS, approveAll = true) }
    @Test fun approveAllDark() = snap("js_plugins_approve_all", dark = true) { RuntimePagePreview(several, RuntimePage.APPROVALS, approveAll = true) }

    /** Several plugins wait: "Approve all" lists every plugin with its new permissions, and one tap approves them all, in order. */
    @Test fun approveAllListsEveryPluginAndApprovesThemInOneTap() {
        var approved: List<String>? = null
        composeRule.setContent { RuntimePagePreview(several, RuntimePage.APPROVALS, onApproveAll = { approved = it }) }
        composeRule.onNodeWithTag("approve-all").performClick()
        composeRule.onNodeWithTag("all:trip__arrive").assertExists()
        composeRule.onNodeWithTag("all:trip__leave").assertExists()
        composeRule.onNodeWithTag("change-ok:trip__arrive").assertDoesNotExist()
        assertEquals(null, approved)
        composeRule.onNodeWithTag("approve-all-ok").performScrollTo().performClick()
        assertEquals(listOf("trip__arrive", "trip__leave"), approved)
        // Back on the list, where each can still be answered alone.
        composeRule.onNodeWithTag("change-ok:trip__arrive").assertExists()
    }

    /** One plugin waiting: its own two answers are enough, no "Approve all". */
    @Test fun oneWaitingPluginHasNoApproveAll() {
        composeRule.setContent { RuntimePagePreview(inUse, RuntimePage.APPROVALS) }
        composeRule.onNodeWithTag("approve-all").assertDoesNotExist()
    }

    /** Sources has no Advanced fold. */
    @Test fun sourcesHasNoFold() {
        composeRule.setContent { RuntimePagePreview(inUse, RuntimePage.SOURCES) }
        composeRule.onNodeWithTag("advanced").assertDoesNotExist()
    }

    /** The plugins of one source stand under one heading; the rows say only whether they are on. */
    @Test fun theSourceIsNamedOnceAsAHeading() {
        composeRule.setContent { list() }
        composeRule.onAllNodesWithText("GitHub someone/my-plugins").assertCountEquals(1)
        val top = { tag: String -> composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top }
        val order = listOf("user:button_note", "source:GitHub someone/my-plugins", "user:trip__arrive", "user:trip__leave", "user:rain_ahead")
        assertEquals(order, order.sortedBy(top))
        assertEquals(
            listOf(null to listOf("button_note"), "GitHub someone/my-plugins" to listOf("trip__arrive", "trip__leave", "rain_ahead")),
            io.github.excusemi.pulsesquared.plugins.ui.groupedScripts(users).map { (g, rows) -> g to rows.map { it.row.id } },
        )
    }

    /**
     * My plugins: what waits for the OK is a banner at the top, then the person's own. The app maker's (TRMNL) and the
     * built-in ones are Connections; Add plugin and Sources are under Build your own, Calendars under Days off.
     */
    @Test fun theListIsThePersonsOwnUnderTheBanner() {
        composeRule.setContent { list() }
        val top = { tag: String -> composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top }
        // The person's own first, then the app maker's ready-made ones; the connections are on their own page.
        val order = listOf("waiting:jsruntime", "user:button_note", "user:trip__arrive", "user:trmnl")
        assertEquals(order, order.sortedBy(top))
        listOf("plugin:home_assistant_mqtt", "add:jsruntime", "sources:jsruntime", "calendars:jsruntime").forEach { composeRule.onNodeWithTag(it).assertDoesNotExist() }
        composeRule.onAllNodesWithText("Plugins folder").assertCountEquals(0)
    }

    /** The banner opens the approvals of the runtime. */
    @Test fun theBannerOpensTheApprovals() {
        val opened = mutableListOf<String>()
        composeRule.setContent { PluginsContent(builtIn, users = users, own = own, onOpenUser = { _, id -> opened += id }) }
        composeRule.onNodeWithTag("waiting:jsruntime").performClick()
        assertEquals(listOf(RuntimePage.APPROVALS.id), opened)
    }

    /** Add plugin leads on: the waiting row to the approvals; back returns to it. */
    @Test fun addPluginLeadsToTheApprovalsAndBack() {
        composeRule.setContent { RuntimePagePreview(inUse, RuntimePage.ADD, catalog = catalog) }
        composeRule.onNodeWithTag("waiting").performClick()
        composeRule.onNodeWithTag("change-ok:trip__arrive").assertExists()
        composeRule.onNodeWithContentDescription(org.robolectric.RuntimeEnvironment.getApplication().getString(io.github.excusemi.pulsesquared.R.string.back)).performClick()
        composeRule.onNodeWithTag("official:github_notifications").performScrollTo().assertExists()
        composeRule.onNodeWithTag("github-open").performScrollTo().performClick()
        composeRule.onNodeWithTag("github-repo").performScrollTo().assertExists()
    }

    @Test fun thePageUsesTheAppFrame() = sameFrameAsTheApp(view.manifest!!.name) { JsPluginPreview(view) }
    @Test fun theAddPageUsesTheAppFrame() = sameFrameAsTheApp(org.robolectric.RuntimeEnvironment.getApplication().getString(io.github.excusemi.pulsesquared.plugin.jsruntime.R.string.jsruntime_add_title)) { RuntimePagePreview(fresh, RuntimePage.ADD) }

    /**
     * The JS page in the app's frame: the back arrow (no "Back" text button), the title where the app's top bar puts
     * it (drawn under an app screen with the same title, same place and size), and no text button anywhere.
     */
    private fun sameFrameAsTheApp(title: String, page: @Composable () -> Unit) {
        val half = 450.dp
        composeRule.setContent {
            Column {
                Box(Modifier.height(half)) { SwScreen(title, onBack = {}) {} }
                Box(Modifier.height(half)) { page() }
            }
        }
        val back = org.robolectric.RuntimeEnvironment.getApplication().getString(io.github.excusemi.pulsesquared.R.string.back)
        composeRule.onAllNodesWithText(back).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(back).assertCountEquals(2)
        val titles = composeRule.onAllNodesWithTag("top_bar_title").fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(2, titles.size)
        val shift = with(composeRule.density) { half.toPx() }
        assertEquals("title left", titles[0].left, titles[1].left, 0.5f)
        assertEquals("title width", titles[0].width, titles[1].width, 0.5f)
        assertEquals("title height", titles[0].height, titles[1].height, 0.5f)
        assertEquals("title top", titles[0].top + shift, titles[1].top, 0.5f)
        val buttons = composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes()
            .map { n -> n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString { it.text } }.filter { it.isNotEmpty() }
        assertEquals("text buttons on the page", emptyList<String>(), buttons)
    }
}

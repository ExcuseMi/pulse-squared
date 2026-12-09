package io.github.excusemi.pulsesquared.catalog

import java.io.File
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.ui.catalog.CategoryHook
import io.github.excusemi.pulsesquared.ui.catalog.CategoryPage
import io.github.excusemi.pulsesquared.ui.catalog.CategoryPages
import io.github.excusemi.pulsesquared.watchvalues.RawRequester
import io.github.excusemi.pulsesquared.watchvalues.SettingType
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingRegistry
import io.github.excusemi.pulsesquared.watchvalues.WatchVariables
import io.github.excusemi.pulsesquared.plugin.api.Capability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalog is the one list: every entry reaches the plugins (Home Assistant) with its place in the app, and the
 * settings the screens show come from it.
 */
class CatalogReachTest {
    private val registry = WatchVariables.registry(WatchVariables.Env(
        api = io.mockk.mockk(relaxed = true), features = io.mockk.mockk(relaxed = true),
        raw = RawRequester { _, _ -> emptyList() }, isH5600 = { true }, phoneBattery = { null }, lastSync = { null },
    ))

    @Test
    fun everyCatalogEntryIsAPluginValue() {
        val served = registry.variables.filter { it.meta != null }.map { it.name }.toSet()
        val missing = SettingsCatalog.ALL.map { it.id to CatalogValues.keyOf(it) }.filter { it.second !in served }
        assertEquals("catalog settings the plugins cannot read", emptyList<Pair<String, String>>(), missing)
    }

    @Test
    fun everyWritableCodedEntryIsInThePluginsSettingsWithItsCategoryAndSection() {
        val rows = PluginHub.settingCatalog(setOf(Capability.HEALTH_SETTINGS), "GBX-H5600").associateBy { it.key }
        for (s in SettingsCatalog.ALL) {
            val key = (s.source as? Source.Coded)?.key ?: continue
            if (WatchSettingRegistry.find(key)?.type == SettingType.Date) continue // the plugin interface has no date: a value only
            val row = rows[key] ?: throw AssertionError("$key is not in the plugins' settings")
            val (cat, sec) = SettingsCatalog.placeOf(s.id)!!
            assertEquals(key, cat.title, row.category)
            assertEquals(key, sec.title, row.section)
        }
    }

    @Test
    fun theDeviceScreenOpensTheGenericCategoriesFromTheCatalog() {
        // Light and the face on Watch settings, Workouts on the watch on the Workouts tab, Profile and goals in App settings.
        val home = mapOf(
            "watch" to "ui/device/WatchSettingsPage.kt", "faces" to "ui/device/WatchSettingsPage.kt",
            "activity" to "ui/activities/ActivitiesScreen.kt", "health" to "ui/settings/SettingsScreen.kt",
        )
        SettingsCatalog.CATEGORIES.filter { it.generic }.forEach { c ->
            val name = mapOf("watch" to "WATCH", "health" to "HEALTH", "activity" to "ACTIVITY", "faces" to "FACES").getValue(c.id)
            val text = File("src/main/java/io/github/excusemi/pulsesquared/" + home.getValue(c.id)).readText()
            assertTrue("${c.id} has its home", "SettingsCatalog.$name" in text)
        }
        val nav = File("src/main/java/io/github/excusemi/pulsesquared/BottomNavigationBarWithPermissions.kt").readText()
        assertTrue("a category route opens the generic screen", "ui.catalog.CategoryScreen(id" in nav)
        assertEquals(listOf("watch", "health", "activity", "faces"), SettingsCatalog.CATEGORIES.filter { it.generic }.map { it.id })
    }

    /**
     * Every catalog category opens on one page, wherever the link comes from: the generic page for the generic ones,
     * its own screen for the others, and the category route gives that same page. What the app adds after a section
     * (auto light, the automatic face) sits on a section of a generic page and is drawn by the route. A card hooked to
     * a page the Watch tab does not open (the test notification, 1 Dec 2026) fails here.
     */
    @Test
    fun everyCategoryHasOnePageAndEveryAddedCardIsOnAPageThatOpens() {
        val nav = File("src/main/java/io/github/excusemi/pulsesquared/BottomNavigationBarWithPermissions.kt").readText()
        for (c in SettingsCatalog.CATEGORIES) {
            val page = CategoryPages.pageOf(c.id)
            assertTrue("${c.id} has a page", page != CategoryPage.UNKNOWN)
            // The workouts are a generic category in the catalog (the plugins see its settings) with a page of their own.
            // Light and the face are generic in the catalog with one page of their own: Watch settings.
            if (c.id != "activity" && page != CategoryPage.WATCH_SETTINGS) assertEquals("${c.id}: generic in the catalog and on the generic page", c.generic, page == CategoryPage.GENERIC)
            val route = CategoryPages.routeOf(c.id)
            assertEquals("${c.id}: only a generic page is a category route", page == CategoryPage.GENERIC, route == io.github.excusemi.pulsesquared.Screens.Category.route(c.id))
        }
        assertEquals(CategoryPage.UNKNOWN, CategoryPages.pageOf("nope"))
        assertEquals(CategoryPage.UNKNOWN, CategoryPages.pageOf(""))
        // The routes ask the one mapping: no link builds a category route itself, and the category route draws every page.
        assertTrue("links go through CategoryPages.routeOf", "Screens.Category.route(" !in nav)
        for (page in CategoryPage.entries) assertTrue("the category route draws $page", "CategoryPage.${page.name} ->" in nav)
        assertTrue("an unknown id says so", "UnknownCategoryScreen(id" in nav)
        // Each added card: on a section that exists, of a category on the generic page, and drawn by the route.
        for (hook in CategoryHook.entries) {
            val page = CategoryPages.pageOf(hook.category)
            assertTrue("${hook.name} is on a page that opens", page == CategoryPage.GENERIC || page == CategoryPage.WATCH_SETTINGS)
            val category = SettingsCatalog.category(hook.category)!!
            assertTrue("${hook.name}: section ${hook.section} exists in ${hook.category}", category.sections.any { it.id == hook.section })
            assertEquals(hook, CategoryPages.hookAfter(hook.category, hook.section))
            assertTrue("the route draws ${hook.name}", "CategoryHook.${hook.name}" in nav)
        }
        assertEquals(null, CategoryPages.hookAfter("notifications", "tones"))
        // No card is hooked to a section by its name in the routes any more.
        assertTrue("no section compared by name in the routes", "section == \"" !in nav)
        // The cards of the pages with their own screen are drawn by that screen.
        val sound = File("src/main/java/io/github/excusemi/pulsesquared/ui/watchhealth/NotificationSettingsScreen.kt").readText()
        assertTrue("the test notification is not on the Sound and vibration screen", "TestNotificationSection" !in sound)
        assertTrue("the test notification has its own page in the routes", "Screens.TestNotification -> " in nav)
    }

    /**
     * No screen writes a coded watch setting itself: only the catalog store, and the hand-designed screens of
     * catalog categories that are not generic (alarms, notifications on the watch) plus the tide and per-activity
     * screens, whose values are not settings of the catalog. A new screen that writes a setting of its own fails here.
     */
    @Test
    fun onlyTheCatalogStoreAndTheHandScreensWriteSettings() {
        val main = File("src/main/java/io/github/excusemi/pulsesquared")
        val allowed = setOf(
            "catalog/CatalogStore.kt", "plugins/PluginHub.kt", "ui/watchhealth/WatchSettingsAccess.kt",
            "ui/watchhealth/NotificationSettingsViewModel.kt",
            "ui/watchhealth/TideViewModel.kt", "ui/watchhealth/TidePortSender.kt", "ui/watchhealth/FixedPortsWriter.kt", "ui/watchhealth/WorkoutSettingsViewModels.kt",
        )
        val writers = main.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { f -> f.readText().let { "access.update(" in it || "access.write(" in it || "access.updateItem(" in it || "access.updateTide(" in it } }
            .map { it.relativeTo(main).path }.toSet()
        assertEquals("screens that write watch settings outside the catalog", emptySet<String>(), writers - allowed)
    }
}

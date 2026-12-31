package io.github.excusemi.pulsesquared.search

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.catalog.available
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings

/** The watch search is for: its name as the paths show it, how many watches there are, and what it has. */
data class SearchWatch(
    val shown: String = "",
    val count: Int = 1,
    val caps: TabCaps = TabCaps(),
    /** The catalog capabilities of the watch ([io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities]): its settings only. */
    val catalog: Set<String> = emptySet(),
    val button: Boolean = false,
)

/** A plugin: its id, name, settings by name; [connection]: under Connections, else Plugins; [host]: the runtime of a JS plugin. */
data class SearchPlugin(val id: String, val name: String, val settings: List<String> = emptyList(), val connection: Boolean = false, val host: String? = null)

/**
 * A Pulse Squared plugin not installed: its id, name and one line, and [words] it is found by (what it adds: its
 * notification kinds, conditions, triggers). Its result has Get.
 */
data class SearchAvailable(val id: String, val name: String, val line: String, val words: List<String> = emptyList())

/** A routine: [title] as the list shows it, [sentence] its trigger and conditions in words, [group] its group's name. */
data class SearchRoutine(val id: String, val title: String, val sentence: String, val group: String)

/** A condition of the "Only when" editors: key, name, its group, and the provider it comes from. */
data class SearchCondition(val key: String, val name: String, val group: String, val provider: String)

/** What the person has, read off the main thread ([SearchDataLoader]): the dynamic part of the index. */
data class SearchData(
    /** The While routines of the watch shown: id, name and the words of what it sets. */
    val whiles: List<Triple<String, String, List<String>>> = emptyList(),
    val conditions: List<SearchCondition> = emptyList(),
    val plugins: List<SearchPlugin> = emptyList(),
    val places: List<Pair<String, String>> = emptyList(),
    /** What fills the watch: slot id to name. */
    val slots: List<Pair<String, String>> = emptyList(),
    /** The Pulse Squared plugins not installed. */
    val available: List<SearchAvailable> = emptyList(),
    /** Each routine's icon by its search key ([SearchKeys.routine], [SearchKeys.whileRoutine]). */
    val routineIcons: Map<String, io.github.excusemi.pulsesquared.routines.RoutineIcon> = emptyMap(),
    /** The routines of the watch shown: id, what the list calls it, its sentence and group name. */
    val routines: List<SearchRoutine> = emptyList(),
    /** Waypoints are used ([io.github.excusemi.pulsesquared.waypoints.WaypointsSection.visible]): their rows are found. */
    val waypoints: Boolean = false,
    /** The watch shown gave its own temperature: its page is found. */
    val temperature: Boolean = false,
)

/** What a page's entries are made of: the texts in the app's language, the watch, and the data. */
class SearchContext(val context: Context, val watch: SearchWatch = SearchWatch(), val data: SearchData = SearchData()) {
    fun s(id: Int, vararg args: Any): String = context.getString(id, *args)
    val catalog = CatalogStrings(context)

    /** A tab's name; with several watches it names the watch too ("Watch (GBX-H5600)"), its pages are per watch. */
    fun tab(id: Int): String = if (watch.count > 1 && watch.shown.isNotBlank()) s(R.string.sr_on_watch, s(id), watch.shown) else s(id)

    fun routines(vararg more: String) = listOf(tab(R.string.rt_tab)) + more
    fun watchTab(vararg more: String) = listOf(tab(R.string.misc_tab_device)) + more
    fun appSettings(vararg more: String) = listOf(s(R.string.app_settings)) + more
}

/**
 * A page's part of the search index: the routes it covers ([routes], their names without arguments) and its rows. A
 * page that registers nothing fails SearchIndexTest; the catalog, the notification kinds, routines, conditions, plugins
 * and places come from the data, so a new setting of these is found without more work.
 */
abstract class SearchPage(vararg routes: String) {
    val routes: Set<String> = routes.toSet()
    abstract fun entries(c: SearchContext): List<SearchEntry>
}

/** The pages that contribute, and the index of all of them for one watch. */
object SearchRegistry {
    val pages: List<SearchPage> = listOf(
        AppSettingsSearch, TroubleshootingSearch, AboutSearch, FreeDaysSearch, HomeWidgetSearch, RoutinesTabSearch, ChangingSearch,
        WatchTabSearch, CatalogSearch, SleepTimesSearch, WatchSettingsSearch, TodaySearch, AlarmsSearch, WorkoutsSearch, PlacesSearch,
        ConnectionsSearch, MessagesSearch, PluginsSearch, MyRoutinesSearch, OnTheWatchSearch, ConditionsSearch, BuzzPatternsSearch, TestNotificationSearch,
        // Last: a row named as a setting elsewhere ("Notifications") leaves the setting its place in the results.
        PermissionsSearch,
    )

    /**
     * The routes of the main screens that are no settings page (a tab of data, a detail, a page reached through a
     * list row that search opens instead, the search itself): every other route must have entries.
     */
    val NOT_SETTINGS: Set<String> = setOf(
        Screens.Today, Screens.Activities, Screens.Sleep, Screens.Detail, Screens.Tide, Screens.Timeline,
        Screens.TideOnWatch, Screens.Battery, Screens.Activity, Screens.Search, Screens.WhileRoutine, Screens.Slot, Screens.Source,
        Screens.PluginOwn, Screens.UserPlugin, Screens.BuildYourOwn, Screens.WorkoutActivity, Screens.HomeWidgetChoice,
        Screens.LiveWorkout, Screens.Routine, Screens.RoutineRun, Screens.RoutinesSent,
    ).map { base(it.route) }.toSet()

    /** A route without its arguments: "Plugin" of "Plugin/x", "Activity" of "Activity?kind=watch". */
    fun base(route: String) = route.substringBefore('/').substringBefore('?')

    fun build(c: SearchContext): List<SearchEntry> = pages.flatMap { p -> runCatching { p.entries(c) }.getOrDefault(emptyList()) }
}

/** Keys of the rows search marks, shared by the pages and their index. */
object SearchKeys {
    const val DEVICE_ABOUT = "device/about"
    fun catalog(id: String) = "catalog:$id"
    fun source(key: String) = "src:$key"
    fun routine(id: String) = "bind:$id"
    /** A routine on the Routines page (its row). */
    fun routineRow(id: String) = "routine/$id"
    /** A While routine ("Watch light", your own) on My routines. */
    fun whileRoutine(id: String) = "while:$id"
    fun plugin(id: String) = "plugin:$id"
    /** A Pulse Squared plugin not installed, on the Plugins page's Available part. */
    fun available(id: String) = "get:$id"

    fun phone(s: PhoneSource) = "phone:" + s.name.lowercase()
    fun place(id: String) = "place:$id"

    /** A row of the person's own (a place, a routine, a While routine): each its own result, whatever its name. */
    fun ownRow(key: String): Boolean = key.startsWith("place:") || key.startsWith("routine/") || key.startsWith("while:")
    fun slot(id: String) = "slot:$id"
}

internal fun SearchEntry.withRoutineIcon(c: SearchContext) = copy(routineIcon = c.data.routineIcons[key])

internal fun entry(key: String, title: String, sub: String?, path: List<String>, route: String, tab: String? = null, block: String? = null,
    words: List<String> = emptyList(), icon: SearchIcon = SearchIcon.SETTING) = SearchEntry(key, title, sub, path, route, tab, block, words, icon)

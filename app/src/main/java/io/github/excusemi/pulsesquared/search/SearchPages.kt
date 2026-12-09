package io.github.excusemi.pulsesquared.search

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.available
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.ui.catalog.CategoryPage
import io.github.excusemi.pulsesquared.ui.catalog.CategoryPages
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

/** A notification kind as Notifications lists it: its source key, name and group (Calendars, Weather, a plugin). */
data class SearchSource(val key: String, val name: String, val group: String, val provider: String, val calendar: Boolean = false)

/** A plugin: its id, name, settings by name; [connection]: under Connections, else Plugins; [host]: the runtime of a JS plugin. */
data class SearchPlugin(val id: String, val name: String, val settings: List<String> = emptyList(), val connection: Boolean = false, val host: String? = null)

/**
 * A Pulse Squared plugin not installed: its id, name and one line, and [words] it is found by (what it adds: its
 * notification kinds, conditions, triggers). Its result has Get.
 */
data class SearchAvailable(val id: String, val name: String, val line: String, val words: List<String> = emptyList())

/** A condition of the "Only when" editors: key, name, its group, and the provider it comes from. */
data class SearchCondition(val key: String, val name: String, val group: String, val provider: String)

/** What the person has, read off the main thread ([SearchDataLoader]): the dynamic part of the index. */
data class SearchData(
    val sources: List<SearchSource> = emptyList(),
    val routines: List<Pair<String, String>> = emptyList(),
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
    /** Waypoints are used ([io.github.excusemi.pulsesquared.waypoints.WaypointsSection.visible]): their rows are found. */
    val waypoints: Boolean = false,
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
        AppSettingsSearch, TroubleshootingSearch, AboutSearch, FreeDaysSearch, RoutinesTabSearch, ChangingSearch, NotificationsSearch,
        PhoneAppsSearch, WatchTabSearch, CatalogSearch, SleepTimesSearch, WatchSettingsSearch, TodaySearch, AlarmsSearch, WorkoutsSearch, PlacesSearch,
        ConnectionsSearch, MessagesSearch, PluginsSearch, MyRoutinesSearch, OnTheWatchSearch, ConditionsSearch, BuzzPatternsSearch, TestNotificationSearch,
    )

    /**
     * The routes of the main screens that are no settings page (a tab of data, a detail, a page reached through a
     * list row that search opens instead, the search itself): every other route must have entries.
     */
    val NOT_SETTINGS: Set<String> = setOf(
        Screens.Today, Screens.Activities, Screens.Sleep, Screens.Detail, Screens.Tide,
        Screens.TideOnWatch, Screens.Battery, Screens.Activity, Screens.Search, Screens.Binding, Screens.WhileRoutine, Screens.Slot, Screens.Source,
        Screens.PluginOwn, Screens.UserPlugin, Screens.BuildYourOwn, Screens.WorkoutActivity,
        Screens.PhoneNotificationApp, Screens.LiveWorkout, Screens.NewRoutine, Screens.NewRoutineFor,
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
    /** A While routine ("Watch light", your own) on My routines. */
    fun whileRoutine(id: String) = "while:$id"
    fun plugin(id: String) = "plugin:$id"
    /** A Pulse Squared plugin not installed, on the Plugins page's Available part. */
    fun available(id: String) = "get:$id"

    fun phone(s: PhoneSource) = "phone:" + s.name.lowercase()
    fun place(id: String) = "place:$id"
    fun slot(id: String) = "slot:$id"
}

private fun SearchEntry.withRoutineIcon(c: SearchContext) = copy(routineIcon = c.data.routineIcons[key])

private fun entry(key: String, title: String, sub: String?, path: List<String>, route: String, tab: String? = null, block: String? = null,
    words: List<String> = emptyList(), icon: SearchIcon = SearchIcon.SETTING) = SearchEntry(key, title, sub, path, route, tab, block, words, icon)

/** App settings: Activity, units, clock, language, background sync, days off, You, Places and connections, your data, About and Troubleshooting. */
object AppSettingsSearch : SearchPage(Screens.Settings.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Settings.route
        val p = c.appSettings()
        val you = c.appSettings(c.s(R.string.device_group_you))
        val data = c.appSettings(c.s(R.string.data_section))
        val health = SettingsCatalog.HEALTH
        return listOfNotNull(
            entry("settings/activity", c.s(R.string.act_title), c.s(R.string.settings_activity_sub), p, r, icon = SearchIcon.PAGE),
            entry("settings/units", c.s(R.string.units), c.s(R.string.settings_units_sub), p, r, words = listOf(c.s(R.string.kilometres), c.s(R.string.miles))),
            entry("settings/temperature", c.s(R.string.settings_temperature), c.s(R.string.settings_temperature_sub), p, r,
                words = listOf(c.s(R.string.language_automatic), c.s(R.string.temperature_celsius), c.s(R.string.temperature_fahrenheit))),
            entry("settings/clock", c.s(R.string.settings_clock), c.s(R.string.settings_clock_sub), p, r,
                words = listOf(c.s(R.string.language_automatic), c.s(R.string.clock_12h), c.s(R.string.clock_24h))),
            entry("settings/language", c.s(R.string.language), c.s(R.string.language_note), p, r,
                words = io.github.excusemi.pulsesquared.i18n.AppLanguage.entries.map { c.s(it.nameRes) }),
            entry("settings/days_off", c.s(R.string.freedays_title), null, c.appSettings(c.s(R.string.freedays_section)), r, icon = SearchIcon.PAGE),
            entry("settings/profile", c.catalog.title(health), c.catalog.subtitle(health), you, r, icon = SearchIcon.PAGE).takeIf { c.watch.caps.health },
            entry("settings/places", c.s(R.string.rt_places), null, c.appSettings(c.s(R.string.rt_group_uses)), r, icon = SearchIcon.PAGE),
            entry("settings/connections", c.s(R.string.rt_connections), null, c.appSettings(c.s(R.string.rt_group_uses)), r, icon = SearchIcon.PAGE),
            entry("settings/plugins", c.s(R.string.rt_plugins), null, c.appSettings(c.s(R.string.rt_group_uses)), r, icon = SearchIcon.PAGE),
            entry("settings/health-connect", io.github.excusemi.pulsesquared.ui.healthconnect.HC_NAME, c.s(R.string.hc_settings_line), data, r,
                words = listOf(c.s(R.string.hc_kind_steps), c.s(R.string.hc_kind_heart_rate), c.s(R.string.hc_kind_sleep))),
            entry("settings/backup", c.s(R.string.data_export), c.s(R.string.data_export_line), data, r),
            entry("settings/restore", c.s(R.string.data_import), c.s(R.string.data_import_line), data, r),
            entry("settings/export", c.s(R.string.rt_export), c.s(R.string.rt_export_sub), data, r),
            entry("settings/setup-import", c.s(R.string.si_row), c.s(R.string.si_row_line), data, r),
            entry("settings/background", c.s(R.string.background_health_read), null, c.appSettings(c.s(R.string.settings_background_section)), r),
            entry("settings/about", c.s(R.string.about), null, c.appSettings(c.s(R.string.rt_about_updates)), r, icon = SearchIcon.PAGE),
            entry("settings/troubleshooting", c.s(R.string.settings2_troubleshooting), c.s(R.string.settings_troubleshooting_sub), c.appSettings(c.s(R.string.rt_about_updates)), r,
                icon = SearchIcon.PAGE),
        )
    }
}

object TroubleshootingSearch : SearchPage(Screens.Troubleshooting.route, Screens.AppLog.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Troubleshooting.route
        val p = c.appSettings(c.s(R.string.rt_about_updates), c.s(R.string.settings2_troubleshooting))
        return listOf(
            entry("troubleshooting/log", c.s(R.string.settings2_app_log), c.s(R.string.settings_app_log_sub), p, r, icon = SearchIcon.PAGE),
        ) + io.github.excusemi.pulsesquared.flavor.Flavor.support.searchEntries(c, p, r) + listOf(
            entry("applog", c.s(R.string.settings2_app_log), c.s(R.string.act_log_sub), p, Screens.AppLog.route, icon = SearchIcon.PAGE),
        )
    }
}

object AboutSearch : SearchPage(Screens.About.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.appSettings(c.s(R.string.settings2_about))
        val r = Screens.About.route
        return listOf(
            entry("about/version", c.s(R.string.settings2_app_version), null, p + c.s(R.string.settings2_versions), r),
            entry("about/details", c.s(R.string.misc_details), c.s(R.string.settings2_details_sub), p + c.s(R.string.settings2_versions), r),
            entry("about/licences", c.s(R.string.settings2_licences), null, p, r),
        )
    }
}

object FreeDaysSearch : SearchPage(Screens.FreeDays.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.FreeDays.route
        val p = c.appSettings(c.s(R.string.freedays_title))
        return listOf(
            entry("freedays/weekend", c.s(R.string.freedays_weekend), null, p, r,
                words = listOf(c.s(R.string.settings2_pn_weekend_start_day), c.s(R.string.settings2_pn_weekend_end_day))),
            entry("freedays/holiday", c.s(R.string.holiday_title), null, p, r, words = listOf(c.s(R.string.holiday_first_day), c.s(R.string.holiday_last_day))),
            entry("freedays/work_apps", c.s(R.string.freedays_work_apps), null, p + c.s(R.string.freedays_follows), r),
            entry("freedays/work_calendars", c.s(R.string.freedays_work_calendars), c.s(R.string.freedays_work_calendars_sub), p + c.s(R.string.freedays_follows), r),
            entry("freedays/wake", c.s(R.string.wakealarm_title), null, p + c.s(R.string.freedays_follows), r),
        )
    }
}

/** The Routines tab's overview: the routines and the ideas (Notifications moved to the Watch tab, Places, Connections and Plugins to App settings). */
object RoutinesTabSearch : SearchPage(Screens.Routines.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Routines.route
        return listOf(entry("routines/mine", c.s(R.string.rt_my_routines), c.s(R.string.rt_routines_none), c.routines(), r, r, icon = SearchIcon.PAGE))
    }
}

/** Alert patterns: the four, their pattern during Do Not Disturb, and vibrate only during Do Not Disturb. */
object BuzzPatternsSearch : SearchPage(Screens.BuzzPatterns.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.watchTab(c.s(R.string.rt_group_reaches), c.s(R.string.bz_title))
        val r = Screens.BuzzPatterns.route
        return listOf(
            entry("buzz/normal", c.s(R.string.bz_normal), null, p, r, words = listOf(c.s(R.string.bz_dnd))),
            entry("buzz/important", c.s(R.string.bz_important), null, p, r, words = listOf(c.s(R.string.bz_dnd))),
            entry("buzz/urgent", c.s(R.string.bz_urgent), null, p, r, words = listOf(c.s(R.string.bz_dnd))),
            entry("buzz/list", c.s(R.string.bz_list), c.s(R.string.bz_list_line), p, r),
            entry("buzz/dnd_vibrate", c.s(R.string.bz_dnd_vibrate), c.s(R.string.bz_dnd_vibrate_line), p + c.s(R.string.bz_dnd_group), r,
                words = listOf(c.s(R.string.bz_dnd))),
            // How the watch alerts for calls and notifications: the watch's own setting, on watches that show notifications.
            entry("buzz/watch_calls", c.s(R.string.notify_how_calls), c.s(R.string.notify_how_note), p + c.s(R.string.notify_group_how), r,
                words = listOf(c.s(R.string.notify_alert_both), c.s(R.string.notify_alert_vibration), c.s(R.string.notify_alert_sound))).takeIf { c.watch.caps.notifications },
            entry("buzz/watch_notifications", c.s(R.string.notify_how_notifications), c.s(R.string.notify_how_note), p + c.s(R.string.notify_group_how), r,
                words = listOf(c.s(R.string.notify_alert_both), c.s(R.string.notify_alert_vibration), c.s(R.string.notify_alert_sound))).takeIf { c.watch.caps.notifications },
        ).filterNotNull()
    }
}

/** Send a test notification: its type and its alert pattern. */
object TestNotificationSearch : SearchPage(Screens.TestNotification.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.watchTab(c.s(R.string.testnotif_page))
        val r = Screens.TestNotification.route
        return listOf(
            entry("testnotif/type", c.s(R.string.testnotif_type), null, p, r, words = listOf(c.s(R.string.testnotif_title))),
            entry("testnotif/pattern", c.s(R.string.bz_pattern), null, p, r, words = listOf(c.s(R.string.testnotif_title))),
        )
    }
}

/** What the app changes on the watch by itself: listed under the routines on the Routines tab. */
object ChangingSearch : SearchPage(Screens.Routines.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.routines()
        val r = Screens.Routines.route
        val caps = c.watch.caps
        return listOfNotNull(
            entry("changing/face", c.s(R.string.auto_face), null, p, r, Screens.Routines.route),
            entry("changing/heart", c.s(R.string.auto_heart_rate), null, p, r, Screens.Routines.route).takeIf { caps.health },
            entry("changing/step", c.s(R.string.auto_step_reminder), null, p, r, Screens.Routines.route).takeIf { caps.health },
            entry("changing/hourly", c.s(R.string.auto_hourly_signal), null, p, r, Screens.Routines.route),
        )
    }
}

/** Notifications: phone apps, each calendar, each other kind by name, and what can be added. */
object NotificationsSearch : SearchPage(Screens.Sources.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        if (!c.watch.caps.notifications) return emptyList()
        val r = Screens.Sources.route
        val t = Screens.Device.route
        val p = c.watchTab(c.s(R.string.rt_notifications))
        val cal = c.s(R.string.src_group_calendars)
        val add = p + c.s(R.string.rt_add)
        return listOf(
            entry("notif/phone", c.s(R.string.rt_phone_apps), null, p, r, t, icon = SearchIcon.NOTIFICATION, words = listOf(c.s(R.string.phone_notifications))),
            entry("notif/calendars", c.s(R.string.calrem_manage), c.s(R.string.calrem_manage_sub), p + cal, r, t, icon = SearchIcon.PAGE),
            entry("notif/add_mail", c.s(R.string.rt_add_mail), c.s(R.string.email_add_sub), add, r, t),
            entry("notif/add_ntfy", c.s(R.string.rt_add_ntfy), c.s(R.string.ntfy_add_sub), add, r, t),
        ) + c.data.sources.map { s ->
            entry(SearchKeys.source(s.key), s.name, if (s.calendar) cal else s.group, p + (if (s.calendar) cal else s.group), r, t,
                icon = SearchIcon.NOTIFICATION, words = listOf(c.s(R.string.rt_notifications)))
        }
    }
}

/** Phone apps: the switch, its "Only when", the weekend of the work apps. */
object PhoneAppsSearch : SearchPage(Screens.PhoneNotifications.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        if (!c.watch.caps.notifications) return emptyList()
        val r = Screens.PhoneNotifications.route
        val t = Screens.Device.route
        val p = c.watchTab(c.s(R.string.rt_notifications), c.s(R.string.rt_phone_apps))
        return listOf(
            entry("phone/send", c.s(R.string.settings2_pn_send), null, p, r, t, icon = SearchIcon.NOTIFICATION),
            entry("phone/when", c.s(R.string.when_only), c.s(R.string.settings2_pn_when_note), p, r, t),
            entry("phone/free_days", c.s(R.string.freedays_title), c.s(R.string.settings2_pn_quiet_app), p, r, t),
        )
    }
}

private const val WC_PAUSE_KEY = io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY + "/pause"
private const val WC_SKIP_KEY = io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY + "/skip"
private const val WC_SYNC_KEY = io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY + "/sync"

/** The words a pause of notifications is found by, in both languages (a meeting, a quiet hour). */
private val PAUSE_WORDS = listOf("pause", "pauze", "quiet", "stil", "meeting", "vergadering", "do not disturb", "niet storen", "mute")

/** The words skipping tomorrow's alarm is found by, in both languages. */
private val SKIP_WORDS = listOf("skip", "overslaan", "tomorrow", "morgen", "one-off", "eenmalig")

private val SYNC_WORDS = listOf("sync", "synchroniseren", "read", "lezen", "refresh", "vernieuwen")

/**
 * The Watch tab: alarms, watch settings, what the app fills, the watches, About this watch; Messages to the watch
 * (notifications, alert patterns, watch sound, the test notification, morning readiness and the week's insights).
 */
object WatchTabSearch : SearchPage(Screens.Device.route, Screens.WatchTimer.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Device.route
        val p = c.watchTab()
        val reaches = c.watchTab(c.s(R.string.rt_group_reaches))
        return listOf(
            entry("device/notifications", c.s(R.string.rt_notifications), null, reaches, r, r, icon = SearchIcon.PAGE),
            entry("device/buzz_patterns", c.s(R.string.bz_title), c.s(R.string.bz_sub), reaches, r, r, icon = SearchIcon.PAGE,
                words = listOf(c.s(R.string.bz_normal), c.s(R.string.bz_important), c.s(R.string.bz_urgent), c.s(R.string.bz_list), c.s(R.string.bz_dnd))),
            entry("device/readiness", c.s(R.string.insight_settings_readiness), c.s(R.string.insight_settings_readiness_sub), reaches, r, r),
            entry("device/weekly", c.s(R.string.insight_settings_weekly), c.s(R.string.insight_settings_weekly_sub), reaches, r, r),
            entry("device/alarms", c.s(R.string.alarms_title), c.s(R.string.wakealarm_device_sub), p, r, r, icon = SearchIcon.PAGE),
            entry("device/settings", c.s(R.string.rt_watch_settings), null, p, r, r, icon = SearchIcon.PAGE),
            // The sheet of the top bar: its result opens it over the Watch tab.
            entry(io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY, c.s(R.string.wc_title), c.s(R.string.wc_search_sub), p, r, r,
                icon = SearchIcon.PAGE),
            // What the sheet does, each its own result that opens it: a pause, a skipped morning, a sync.
            entry(WC_PAUSE_KEY, c.s(R.string.wc_pause_search), c.s(R.string.wc_in_sheet), p, r, r,
                words = listOf(c.s(R.string.wc_pause_hour), c.s(R.string.wc_pause_morning)) + PAUSE_WORDS),
            entry(WC_SKIP_KEY, c.s(R.string.wc_skip_search), c.s(R.string.wc_in_sheet), p, r, r,
                words = listOf(c.s(R.string.wc_skip_tomorrow), c.s(R.string.wakeup_once_title)) + SKIP_WORDS),
            entry(WC_SYNC_KEY, c.s(R.string.read_now), c.s(R.string.wc_in_sheet), p, r, r, words = SYNC_WORDS),
            entry("device/switch", c.s(R.string.device_switch_watch), null, p, r, r, icon = SearchIcon.WATCH),
            entry(SearchKeys.DEVICE_ABOUT, c.s(R.string.device_about_watch), null, p, r, r, block = SearchKeys.DEVICE_ABOUT, icon = SearchIcon.WATCH),
        ) + listOfNotNull(
            entry("device/on_the_watch", c.s(R.string.content_title), null, p, r, r, icon = SearchIcon.PAGE).takeIf { c.data.slots.isNotEmpty() },
            entry("device/watch_sound", c.s(R.string.notify_page_title), c.s(R.string.notify_page_sub), reaches, r, r, icon = SearchIcon.PAGE,
                words = listOf(c.s(R.string.notify_alerts_switch), c.s(R.string.notify_group_quiet), c.s(R.string.notify_group_other))).takeIf { c.watch.caps.notifications },
            entry("device/test_notification", c.s(R.string.testnotif_page), c.s(R.string.testnotif_page_sub), reaches, r, r, icon = SearchIcon.PAGE,
                words = listOf(c.s(R.string.testnotif_title), c.s(R.string.bz_pattern))),
            entry("device/waypoints", c.s(R.string.wp_title), null, p, r, r, icon = SearchIcon.PLACE).takeIf { c.data.waypoints },
            // The watch's countdown timer, its own page (the quick start times there).
            SettingsCatalog.find(io.github.excusemi.pulsesquared.ui.alarms.TIMER_SETTING)?.takeIf { c.watch.catalog.isEmpty() || available(it, c.watch.catalog) }?.let {
                entry(io.github.excusemi.pulsesquared.ui.alarms.TIMER_SEARCH_KEY, c.s(R.string.alarms_timer_section), c.s(R.string.alarms_timer_note),
                    p, Screens.WatchTimer.route, r, icon = SearchIcon.PAGE)
            },
        )
    }
}

/**
 * The watch's settings from the catalog, only what this watch has ([available]): each with its section, its option
 * values, and the page it is on (Watch settings, Sound and vibration, Profile and goals).
 */
object CatalogSearch : SearchPage(Screens.Category.route, Screens.NotificationSettings.route) {
    override fun entries(c: SearchContext): List<SearchEntry> = SettingsCatalog.CATEGORIES.flatMap { cat -> category(c, cat) }

    private fun category(c: SearchContext, cat: Category): List<SearchEntry> {
        val page = CategoryPages.pageOf(cat.id)
        val (route, tab, path) = when (page) {
            CategoryPage.WATCH_SETTINGS -> Triple(Screens.WatchSettings.route, Screens.Device.route, c.watchTab(c.s(R.string.rt_watch_settings)))
            CategoryPage.SOUND -> Triple(Screens.NotificationSettings.route, Screens.Device.route, c.watchTab(c.s(R.string.notify_page_title)))
            CategoryPage.GENERIC -> {
                if (cat.id == SettingsCatalog.HEALTH.id && !c.watch.caps.health) return emptyList()
                Triple(Screens.Category.route(cat.id), Screens.Today.route.takeIf { c.watch.caps.health } ?: Screens.Device.route,
                    c.appSettings(c.s(R.string.device_group_you), c.catalog.title(cat)))
            }
            // Workouts and the alarms have their own pages ([WorkoutsSearch], [AlarmsSearch]).
            CategoryPage.WORKOUTS, CategoryPage.ALARMS, CategoryPage.UNKNOWN -> return emptyList()
        }
        return cat.sections.flatMap { section ->
            section.settings.filter { it.onPage && (c.watch.catalog.isEmpty() || available(it, c.watch.catalog)) }.map { s ->
                val options = (s.control as? Control.Choice)?.values?.map { c.catalog.option(s, it) }.orEmpty()
                // Watch sound and vibration groups its rows by its own names (Alerts, Quiet, ...), not by the catalog's sections.
                val group = if (page == CategoryPage.SOUND) c.s(soundGroup(s.id)) else c.catalog.title(cat, section)
                entry(SearchKeys.catalog(s.id), c.catalog.title(s), c.catalog.subtitle(s).takeIf { it.isNotBlank() }, path + group, route, tab,
                    words = options, icon = SearchIcon.WATCH)
            }
        }
    }
}

/** The sleep recording hours and the usual bedtime and wake-up, on the Sleep page (their one home). */
object SleepTimesSearch : SearchPage() {
    override fun entries(c: SearchContext): List<SearchEntry> {
        if (!c.watch.caps.health) return emptyList()
        val p = listOf(c.tab(R.string.misc_tab_sleep), c.s(R.string.sleep_window_title))
        return io.github.excusemi.pulsesquared.ui.sleep.SleepWindow.IDS.mapNotNull { SettingsCatalog.find(it) }
            .filter { c.watch.catalog.isEmpty() || available(it, c.watch.catalog) }
            .map { s -> entry(SearchKeys.catalog(s.id), c.catalog.title(s), c.catalog.subtitle(s).takeIf { it.isNotBlank() }, p, Screens.Sleep.route, Screens.Sleep.route,
                icon = SearchIcon.WATCH) }
    }
}

/** The group of Watch sound and vibration a catalog setting is in. */
internal fun soundGroup(id: String): Int = when (id) {
    "notification_off_at_night", "classic_do_not_disturb" -> R.string.notify_group_quiet
    "notification_language" -> R.string.notify_group_text
    "classic_button_tone", "classic_key_vibration", "hourly_signal" -> R.string.notify_group_other
    else -> R.string.notify_group_alerts
}

/** Watch settings' own rows beside the catalog's: time, the button, the face changing by itself. */
object WatchSettingsSearch : SearchPage(Screens.WatchSettings.route, Screens.WatchTime.route, Screens.WatchButton.route, Screens.WatchModes.route, Screens.WorldTime.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.WatchSettings.route
        val t = Screens.Device.route
        val p = c.watchTab(c.s(R.string.rt_watch_settings))
        return listOfNotNull(
            entry("watchsettings/time", c.s(R.string.device_time), null, p + c.s(R.string.rt_more_watch), r, t, icon = SearchIcon.PAGE),
            entry("watchsettings/button", c.s(R.string.button_title), null, p + c.s(R.string.rt_more_watch), r, t, icon = SearchIcon.PAGE).takeIf { c.watch.button },
            // The watch's functions (its mode list): only a watch whose driver has it.
            entry("watchsettings/functions", c.s(R.string.watchmodes_title), c.s(R.string.watchmodes_row_sub), p + c.s(R.string.rt_more_watch), r, t, icon = SearchIcon.PAGE)
                .takeIf { org.avmedia.gshockapi.driver.Keys.WATCH_MODES.id in c.watch.catalog },
            entry("functions/page", c.s(R.string.watchmodes_title), null, p, Screens.WatchModes.route, t)
                .takeIf { org.avmedia.gshockapi.driver.Keys.WATCH_MODES.id in c.watch.catalog },
            entry("time/page", c.s(R.string.device_time), null, p, Screens.WatchTime.route, t),
            // World time and the sunrise and sunset place, in Time and button.
            entry("watchsettings/worldtime", c.s(R.string.worldtime_title), c.s(R.string.worldtime_cities), p + c.s(R.string.rt_more_watch), r, t, icon = SearchIcon.PAGE)
                .takeIf { c.watch.caps.worldCities },
            entry("worldtime/page", c.s(R.string.worldtime_title), null, p, Screens.WorldTime.route, t).takeIf { c.watch.caps.worldCities },
            entry("watchsettings/almanac", c.s(R.string.catalog_set_phone_almanac_location_title), c.s(R.string.catalog_set_phone_almanac_location_subtitle),
                p + c.s(R.string.rt_more_watch), r, t).takeIf { org.avmedia.gshockapi.driver.Keys.ALMANAC_LOCATION in c.watch.catalog },
            entry("watchsettings/almanac", c.s(R.string.watchsettings_almanac), c.s(R.string.watchsettings_almanac_tide), p + c.s(R.string.rt_more_watch), r, t)
                .takeIf { org.avmedia.gshockapi.driver.Keys.ALMANAC_LOCATION !in c.watch.catalog && c.watch.caps.tide },
            entry("button/list", c.s(R.string.button_list), null, p + c.s(R.string.button_title), Screens.WatchButton.route, t).takeIf { c.watch.button },
            entry("sound/hourly", c.s(R.string.alarms_hourly), c.s(R.string.alarms_hourly_sub), c.watchTab(c.s(R.string.notify_page_title), c.s(R.string.notify_group_other)),
                Screens.NotificationSettings.route, Screens.Device.route).takeIf { c.watch.caps.notifications },
        )
    }
}

/** Today: Edit Today at the bottom of the tab (a watch with health data). */
object TodaySearch : SearchPage(Screens.Today.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        if (!c.watch.caps.health) return emptyList()
        val t = Screens.Today.route
        return listOf(
            entry(io.github.excusemi.pulsesquared.ui.today.TODAY_EDIT_KEY, c.s(R.string.today_edit), c.s(R.string.today_edit_sub), listOf(c.tab(R.string.misc_tab_today)), t, t,
                words = listOf(c.s(R.string.today_edit_add), c.s(R.string.today_edit_reset), c.s(R.string.today_edit_full), c.s(R.string.today_edit_half), c.s(R.string.today_trends), c.s(R.string.today_card_insight)), icon = SearchIcon.PAGE),
        )
    }
}

object AlarmsSearch : SearchPage(Screens.Alarms.route, Screens.WatchAlarms.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Alarms.route
        val t = Screens.Device.route
        val p = c.watchTab(c.s(R.string.alarms_title))
        return listOf(
            entry("alarms/add", c.s(R.string.wakealarm_add), null, p, r, t),
            entry("alarms/exceptions", c.s(R.string.wakeup_once_title), null, p, r, t),
            entry("alarms/days_off", c.s(R.string.freedays_title), null, p, r, t),
            entry("alarms/on_watch", c.s(R.string.alarms_on_watch), null, p, r, t),
            entry("watchalarms/page", c.s(R.string.alarms_on_watch), c.s(R.string.alarms_on_watch_sub), p, Screens.WatchAlarms.route, t, icon = SearchIcon.PAGE),
        )
    }
}

/** Set up workouts and the heart rate zones, under the Workouts tab (watches with workouts). */
object WorkoutsSearch : SearchPage(Screens.WorkoutSettings.route, Screens.HeartZones.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        if (!c.watch.caps.workouts) return emptyList()
        val t = Screens.Activities.route
        val p = listOf(c.tab(R.string.misc_tab_activities))
        return listOf(
            entry("workouts/on_watch", c.s(R.string.workoutset_title), null, p, Screens.WorkoutSettings.route, t, icon = SearchIcon.PAGE),
            entry("zones/yours", c.s(R.string.zones_yours), c.s(R.string.rt_zones_sub), p + c.s(R.string.workoutset_title), Screens.HeartZones.route, t),
            entry("zones/targets", c.s(R.string.zones_targets), null, p + c.s(R.string.workoutset_title), Screens.HeartZones.route, t),
        )
    }
}

/** Places and phone: what the phone tells (each status), home and the areas by name. */
object PlacesSearch : SearchPage(Screens.PhoneEvents.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.PhoneEvents.route
        val p = c.appSettings(c.s(R.string.rt_places))
        val names = mapOf(
            PhoneSource.DRIVING to (R.string.phoneev_driving to R.string.phoneev_driving_sub), PhoneSource.SLEEP to (R.string.phoneev_sleep to R.string.phoneev_sleep_sub),
            PhoneSource.HOME to (R.string.phoneev_home to R.string.phoneev_home_sub), PhoneSource.DND to (R.string.phoneev_dnd to R.string.phoneev_dnd_sub),
            PhoneSource.CHARGING to (R.string.phoneev_charging to R.string.phoneev_charging_sub),
        )
        return PhoneSource.entries.map { s ->
            val (title, sub) = names.getValue(s)
            entry(SearchKeys.phone(s), c.s(title), c.s(sub), p + c.s(R.string.phoneev_sources), r)
        } + listOf(
            entry(SearchKeys.place("home"), c.s(R.string.phoneev_place_home), null, p + c.s(R.string.phoneev_places), r, icon = SearchIcon.PLACE),
            entry("places/add", c.s(R.string.phoneev_add_area), c.s(R.string.phoneev_add_area_sub), p + c.s(R.string.phoneev_places), r, icon = SearchIcon.PLACE),
        ) + c.data.places.filter { it.first != "home" }.map { (id, name) ->
            entry(SearchKeys.place(id), name, null, p + c.s(R.string.phoneev_places), r, icon = SearchIcon.PLACE)
        } + listOfNotNull(
            entry("places/waypoints", c.s(R.string.wp_title), c.s(R.string.wp_export), p, r, words = listOf(c.s(R.string.wp_action), "GPX"), icon = SearchIcon.PLACE).takeIf { c.data.waypoints },
        )
    }
}

/** Connections (Home Assistant, Tasker, Health Connect, TRMNL): each by name, its settings on its page. */
object ConnectionsSearch : SearchPage(Screens.Connections.route, Screens.Plugin.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.appSettings(c.s(R.string.rt_connections))
        return c.data.plugins.filter { it.connection }.flatMap { pl ->
            listOf(entry(SearchKeys.plugin(pl.id), pl.name, null, p, Screens.Connections.route, icon = SearchIcon.CONNECTION)) +
                pl.settings.map { s -> entry(SearchKeys.plugin(pl.id) + "/" + s, s, pl.name, p + pl.name, Screens.Plugin.route(pl.id), icon = SearchIcon.CONNECTION) }
        }
    }
}

/** Connections > Messages: the SMS permission and the Telegram and Nextcloud Talk accounts of Send a message. */
object MessagesSearch : SearchPage(Screens.Messages.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.appSettings(c.s(R.string.rt_connections), c.s(R.string.msg_page))
        val r = Screens.Messages.route
        return listOf(
            entry("messages/sms", c.s(R.string.msg_sms_row), c.s(R.string.msg_way_sms), p, r, icon = SearchIcon.CONNECTION),
            entry("messages/telegram", c.s(R.string.msg_telegram_token), c.s(R.string.msg_way_telegram), p, r, icon = SearchIcon.CONNECTION),
            entry("messages/talk", c.s(R.string.msg_way_talk), c.s(R.string.msg_talk_password), p, r, icon = SearchIcon.CONNECTION,
                words = listOf(c.s(R.string.msg_talk_server), c.s(R.string.msg_talk_user))),
        )
    }
}

/** Plugins: the person's plugins by name and their settings, Add a plugin, where plugins come from and the tools. */
object PluginsSearch : SearchPage(Screens.Integrations.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Integrations.route
        val p = c.appSettings(c.s(R.string.rt_plugins))
        return listOf(
            entry("plugins/add", c.s(R.string.misc_add_plugin), c.s(R.string.misc_add_plugin_sub), p, r, icon = SearchIcon.PLUGIN),
            entry("plugins/sources", c.s(R.string.misc_sources), c.s(R.string.misc_sources_sub), p + c.s(R.string.misc_plugins_manage), r),
            entry("plugins/available", c.s(R.string.dc_available), c.s(R.string.dc_available_note), p, r, icon = SearchIcon.PLUGIN),
        ) + c.data.available.map { a ->
            // Found by its name and what it adds; Get on the result installs it off and opens its page.
            entry(SearchKeys.available(a.id), a.name, c.s(R.string.dc_not_installed), p + c.s(R.string.dc_available), r,
                words = a.words + a.line + c.s(R.string.dc_plugin), icon = SearchIcon.PLUGIN).copy(get = a.id)
        } + c.data.plugins.filter { !it.connection }.flatMap { pl ->
            val page = pl.host?.let { Screens.UserPlugin.route(it, pl.id) } ?: Screens.Plugin.route(pl.id)
            listOf(entry(SearchKeys.plugin(pl.id), pl.name, null, p, r, icon = SearchIcon.PLUGIN)) +
                pl.settings.map { s -> entry(SearchKeys.plugin(pl.id) + "/" + s, s, pl.name, p + pl.name, page, icon = SearchIcon.PLUGIN) }
        }
    }
}

/** The routines on the Routines tab: each routine by name (its trigger), and the watch button. */
object MyRoutinesSearch : SearchPage(Screens.Routines.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Routines.route
        val t = Screens.Routines.route
        val p = c.routines()
        return listOfNotNull(
            entry("bind/new", c.s(R.string.rt_routines_none), null, p, r, t, icon = SearchIcon.ROUTINE),
            entry(SearchKeys.routine(io.github.excusemi.pulsesquared.providers.core.Binding.BUTTON), c.s(R.string.bind_t_watch_button), null, p, r, t, icon = SearchIcon.ROUTINE)
                .copy(routineIcon = io.github.excusemi.pulsesquared.routines.RoutineIcon.BUTTON).takeIf { c.watch.button },
        ) + c.data.routines.map { (id, name) -> entry(SearchKeys.routine(id), name, null, p, r, t, icon = SearchIcon.ROUTINE).withRoutineIcon(c) } +
            // A While routine by its name and the settings it sets: a search for a setting lists the routines that set it.
            c.data.whiles.map { (id, name, words) ->
                entry(SearchKeys.whileRoutine(id), name, words.takeIf { it.isNotEmpty() }?.let { c.s(R.string.sr_routine_sets, it.joinToString()) }, p, r, t,
                    words = words, icon = SearchIcon.ROUTINE).withRoutineIcon(c)
            }
    }
}

/** On the watch: what fills each slot (the face, tide ports, world cities). */
object OnTheWatchSearch : SearchPage(Screens.OnTheWatch.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.OnTheWatch.route
        val t = Screens.Device.route
        val p = c.watchTab(c.s(R.string.content_title))
        return listOfNotNull(entry("onwatch/page", c.s(R.string.content_title), null, c.watchTab(), r, t, icon = SearchIcon.PAGE)) +
            c.data.slots.map { (id, name) -> entry(SearchKeys.slot(id), name, null, p, r, t, icon = SearchIcon.WATCH) }
    }
}

/**
 * The conditions of the "Only when" editors, each where it comes from: the phone's (asleep, driving, Do Not Disturb,
 * home and areas) under Places and phone, days off under Weekends and holidays, a provider's under its page.
 */
object ConditionsSearch : SearchPage() {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val sub = c.s(R.string.sr_condition_sub)
        val places = c.appSettings(c.s(R.string.rt_places))
        val phone = listOf(
            R.string.when_c_asleep to PhoneSource.SLEEP, R.string.when_c_driving to PhoneSource.DRIVING, R.string.when_c_dnd to PhoneSource.DND,
            R.string.when_c_at_home to PhoneSource.HOME,
        ).map { (name, s) -> entry("cond:" + s.name.lowercase(), c.s(name).replaceFirstChar { it.uppercase() }, sub, places, Screens.PhoneEvents.route, words = listOf(c.s(R.string.when_only)), icon = SearchIcon.CONDITION).copy(key = SearchKeys.phone(s)) }
        val free = entry("freedays/weekend", c.s(R.string.when_c_free_day).replaceFirstChar { it.uppercase() }, sub, c.appSettings(c.s(R.string.freedays_title)), Screens.FreeDays.route,
            words = listOf(c.s(R.string.when_only)), icon = SearchIcon.CONDITION)
        val provided = c.data.conditions.map { k ->
            val (route, tab, path) = when {
                k.provider.startsWith("plugin:") -> Triple(Screens.Plugin.route(k.provider.removePrefix("plugin:")), null, c.appSettings(c.s(R.string.rt_connections), k.group))
                k.provider.startsWith("js:") -> Triple(Screens.Integrations.route, null, c.appSettings(c.s(R.string.rt_plugins), k.group))
                else -> Triple(Screens.Sources.route, Screens.Device.route, c.watchTab(c.s(R.string.rt_notifications), k.group))
            }
            entry("cond:" + k.key, k.name, sub, path, route, tab, words = listOf(c.s(R.string.when_only), k.group), icon = SearchIcon.CONDITION)
        }
        return phone + free + provided
    }
}

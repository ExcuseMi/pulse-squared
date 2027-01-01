package io.github.excusemi.pulsesquared.search

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.available
import io.github.excusemi.pulsesquared.ui.catalog.CategoryPage
import io.github.excusemi.pulsesquared.ui.catalog.CategoryPages
import io.github.excusemi.pulsesquared.ui.watchhealth.NOTIFICATION_TEXT_IDS

private const val WC_PAUSE_KEY = io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY + "/pause"
private const val WC_SKIP_KEY = io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY + "/skip"
private const val WC_SYNC_KEY = io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY + "/sync"

/** The words a pause of notifications is found by, in both languages (a meeting, a quiet hour). */
private val PAUSE_WORDS = listOf("pause", "pauze", "quiet", "stil", "meeting", "vergadering", "do not disturb", "niet storen", "mute")

/** The words skipping tomorrow's alarm is found by, in both languages. */
private val SKIP_WORDS = listOf("skip", "overslaan", "tomorrow", "morgen", "one-off", "eenmalig")

/** What Watch widgets is looked for by beside its name: its name until 0.1.507 (Watch functions), in the three languages. */
private val WIDGET_WORDS = listOf("widget", "widgets", "watch functions", "functions", "horlogefuncties", "functies", "uhrfunktionen", "funktionen")

/** What Find my phone is looked for by, in the three languages and as the watch's own menu calls it. */
internal val FIND_PHONE_WORDS = listOf("phone finder", "find phone", "find my phone", "telefoon zoeken", "zoek mijn telefoon", "handy suchen", "telefon suchen", "telefon finden")

/** What the phone's notifications on the watch are looked for by, in the three languages. */
private val APP_NOTIFICATION_WORDS = listOf("notification", "app", "apps", "whatsapp", "signal", "message", "messages", "chat", "melding", "bericht", "berichten", "benachrichtigung", "nachricht", "nachrichten")

/** What phone calls on the watch are looked for by, in the three languages. */
private val PHONE_CALL_WORDS = listOf("call", "phone", "incoming call", "ring", "oproep", "bellen", "beller", "telefoon", "anruf", "anrufer", "telefon", "klingeln")

/** The names Phone Finder had before. */
private val WATCH_BUTTON_WORDS = listOf("watch button", "horlogeknop", "uhrtaste")

private val SYNC_WORDS = listOf("sync", "synchroniseren", "read", "lezen", "refresh", "vernieuwen")

/**
 * The Watch tab: alarms, watch settings, what the app fills, the watches, About this watch; Messages to the watch
 * (notifications, alert patterns, watch sound, the test notification, morning readiness and the week's insights).
 */
object WatchTabSearch : SearchPage(Screens.Device.route, Screens.WatchTimer.route, Screens.WatchTemperature.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Device.route
        val p = c.watchTab()
        val reaches = c.watchTab(c.s(R.string.rt_group_reaches))
        return listOf(
            entry("device/buzz_patterns", c.s(R.string.bz_title), c.s(R.string.bz_sub), reaches, r, r, icon = SearchIcon.PAGE,
                words = listOf(c.s(R.string.bz_normal), c.s(R.string.bz_ring), c.s(R.string.bz_list), c.s(R.string.bz_dnd),
                    // The names of before 0.1.525.
                    "important", "urgent", "belangrijk", "dringend", "wichtig")),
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
            // App notifications and Phone calls: always there, also with no routine for them.
            entry(io.github.excusemi.pulsesquared.ui.device.PHONE_APPS_KEY, c.s(R.string.device_apps), c.s(R.string.device_apps_how), reaches, r, r,
                icon = SearchIcon.NOTIFICATION, words = APP_NOTIFICATION_WORDS),
            entry(io.github.excusemi.pulsesquared.ui.device.PHONE_CALLS_KEY, c.s(R.string.device_calls), c.s(R.string.device_calls_how), reaches, r, r,
                icon = SearchIcon.NOTIFICATION, words = PHONE_CALL_WORDS),
        ) + listOfNotNull(
            // What a press of the watch's button does; with no routine on it, its tap offers Find my phone.
            entry(io.github.excusemi.pulsesquared.ui.device.WATCH_BUTTON_KEY, c.s(R.string.rt_t_button), c.s(R.string.device_button_how), p, r, r, icon = SearchIcon.ROUTINE,
                words = listOf(c.s(R.string.find_phone)) + FIND_PHONE_WORDS + WATCH_BUTTON_WORDS).takeIf { c.watch.button },
            entry("device/on_the_watch", c.s(R.string.content_title), null, p, r, r, icon = SearchIcon.PAGE).takeIf { c.data.slots.isNotEmpty() },
            entry("device/watch_sound", c.s(R.string.notify_page_title), c.s(R.string.notify_page_sub), reaches, r, r, icon = SearchIcon.PAGE,
                words = listOf(c.s(R.string.notify_alerts_switch), c.s(R.string.notify_group_quiet), c.s(R.string.notify_group_other))).takeIf { c.watch.caps.notifications },
            entry("device/test_notification", c.s(R.string.testnotif_page), c.s(R.string.testnotif_page_sub), reaches, r, r, icon = SearchIcon.PAGE,
                words = listOf(c.s(R.string.testnotif_title), c.s(R.string.bz_pattern))),
            entry("device/temperature", c.s(R.string.battery_temperature_title), null, p, Screens.WatchTemperature.route, r, icon = SearchIcon.PAGE,
                words = listOf(c.s(R.string.temperature_celsius), c.s(R.string.temperature_fahrenheit))).takeIf { c.data.temperature },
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
 * values, and the page it is on (Watch settings, Sound and vibration, Alerts, Profile and goals).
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
                // Notification text is a group of Alerts.
                if (s.id in NOTIFICATION_TEXT_IDS) return@map entry(SearchKeys.catalog(s.id), c.catalog.title(s), c.catalog.subtitle(s).takeIf { it.isNotBlank() },
                    c.watchTab(c.s(R.string.rt_group_reaches), c.s(R.string.bz_title), c.s(R.string.notify_group_text)), Screens.BuzzPatterns.route,
                    words = options, icon = SearchIcon.WATCH)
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
    "button_tone", "button_vibration", "classic_button_tone", "classic_key_vibration", "hourly_signal" -> R.string.notify_group_other
    else -> R.string.notify_group_alerts
}

/** Watch settings' own rows beside the catalog's: time, world time, the widgets. */
object WatchSettingsSearch : SearchPage(Screens.WatchSettings.route, Screens.WatchTime.route, Screens.WatchModes.route, Screens.WorldTime.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.WatchSettings.route
        val t = Screens.Device.route
        val p = c.watchTab(c.s(R.string.rt_watch_settings))
        return listOfNotNull(
            entry("watchsettings/time", c.s(R.string.device_time), null, p + c.s(R.string.rt_more_watch), r, t, icon = SearchIcon.PAGE),
            // The watch's widgets (its mode list): only a watch whose driver has it.
            entry("watchsettings/functions", c.s(R.string.watchmodes_title), c.s(R.string.watchmodes_row_sub), p + c.s(R.string.rt_more_watch), r, t, words = WIDGET_WORDS, icon = SearchIcon.PAGE)
                .takeIf { org.avmedia.gshockapi.driver.Keys.WATCH_MODES.id in c.watch.catalog },
            entry("functions/page", c.s(R.string.watchmodes_title), null, p, Screens.WatchModes.route, t)
                .takeIf { org.avmedia.gshockapi.driver.Keys.WATCH_MODES.id in c.watch.catalog },
            entry("time/page", c.s(R.string.device_time), null, p, Screens.WatchTime.route, t),
            // World time and the sunrise and sunset place, in Time and widgets.
            entry("watchsettings/worldtime", c.s(R.string.worldtime_title), c.s(R.string.worldtime_cities), p + c.s(R.string.rt_more_watch), r, t, icon = SearchIcon.PAGE)
                .takeIf { c.watch.caps.worldCities },
            entry("worldtime/page", c.s(R.string.worldtime_title), null, p, Screens.WorldTime.route, t).takeIf { c.watch.caps.worldCities },
            entry("watchsettings/almanac", c.s(R.string.almanac_title), c.s(R.string.almanac_automatic_line),
                p + c.s(R.string.rt_more_watch), r, t).takeIf { org.avmedia.gshockapi.driver.Keys.ALMANAC_LOCATION in c.watch.catalog },
            entry("sound/hourly", c.s(R.string.alarms_hourly), c.s(R.string.alarms_hourly_sub), c.watchTab(c.s(R.string.notify_page_title), c.s(R.string.notify_group_other)),
                Screens.NotificationSettings.route, Screens.Device.route).takeIf { c.watch.caps.notifications },
        )
    }
}

package io.github.excusemi.pulsesquared.search

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog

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
            entry("settings/permissions", c.s(R.string.perm_title), c.s(R.string.perm_settings_sub), p, r, icon = SearchIcon.PAGE,
                words = listOf("permission", "machtiging", "toestemming", "allow", "toestaan")),
            entry("settings/theme", c.s(R.string.settings_theme), c.s(R.string.settings_theme_sub), p, r,
                words = listOf(c.s(R.string.language_automatic), c.s(R.string.theme_light), c.s(R.string.theme_dark), "dark mode", "donkere modus", "Dunkelmodus")),
            entry("settings/units", c.s(R.string.units), c.s(R.string.settings_units_sub), p, r, words = listOf(c.s(R.string.kilometres), c.s(R.string.miles))),
            entry("settings/temperature", c.s(R.string.settings_temperature), c.s(R.string.settings_temperature_sub), p, r,
                words = listOf(c.s(R.string.language_automatic), c.s(R.string.temperature_celsius), c.s(R.string.temperature_fahrenheit))),
            entry("settings/clock", c.s(R.string.settings_clock), c.s(R.string.settings_clock_sub), p, r,
                words = listOf(c.s(R.string.language_automatic), c.s(R.string.clock_12h), c.s(R.string.clock_24h))),
            entry("settings/language", c.s(R.string.language), c.s(R.string.language_note), p, r,
                words = listOf(c.s(R.string.language_automatic)) + io.github.excusemi.pulsesquared.i18n.AppLanguage.let { l -> l.tags(c.context).map { l.name(it) } }),
            entry("settings/home_widget", c.s(R.string.homewidget_title), c.s(R.string.homewidget_row_sub), p, r, icon = SearchIcon.PAGE, words = HOME_WIDGET_WORDS),
            entry("settings/days_off", c.s(R.string.freedays_title), null, c.appSettings(c.s(R.string.freedays_section)), r, icon = SearchIcon.PAGE),
            entry("settings/profile", c.catalog.title(health), c.catalog.subtitle(health), you, r, icon = SearchIcon.PAGE).takeIf { c.watch.caps.health },
            entry("settings/places", c.s(R.string.rt_places), null, c.appSettings(c.s(R.string.rt_group_uses)), r, icon = SearchIcon.PAGE),
            entry("settings/connections", c.s(R.string.rt_connections), null, c.appSettings(c.s(R.string.rt_group_uses)), r, icon = SearchIcon.PAGE),
            entry("settings/plugins", c.s(R.string.rt_plugins), null, c.appSettings(c.s(R.string.rt_group_uses)), r, icon = SearchIcon.PAGE),
            entry("settings/calendars", c.s(R.string.settings_calendars), c.s(R.string.settings_calendars_sub), c.appSettings(c.s(R.string.rt_group_uses)), r, icon = SearchIcon.PAGE,
                words = listOf("ICS", "webcal", "iCal", "kalender", "add calendar", "agenda toevoegen", "calendar link", "agendalink")),
            entry("settings/health-connect", io.github.excusemi.pulsesquared.ui.healthconnect.HC_NAME, c.s(R.string.hc_settings_line), data, r,
                words = listOf(c.s(R.string.hc_kind_steps), c.s(R.string.hc_kind_heart_rate), c.s(R.string.hc_kind_sleep))),
            entry("settings/backup", c.s(R.string.data_export), c.s(R.string.data_export_line), data, r),
            entry("settings/full-backup", c.s(R.string.data_full_export), c.s(R.string.data_full_export_line), data, r,
                words = listOf("password", "wachtwoord", "full backup", "volledige back-up")),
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

/** Permissions: one entry per row, found by its name and what it is for. */
object PermissionsSearch : SearchPage(Screens.Permissions.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Permissions.route
        val p = c.appSettings(c.s(R.string.perm_title))
        return io.github.excusemi.pulsesquared.permissions.AppPermissions.rows(c.context).map {
            entry("permissions/${it.name.lowercase()}", c.s(it.title), c.s(it.purpose), p, r)
        }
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
            entry("about/version", c.s(R.string.settings2_app_version), null, p + c.s(R.string.settings2_version), r),
            entry("about/library", c.s(R.string.settings2_library_version), null, p + c.s(R.string.settings2_version), r),
            entry("about/licences", c.s(R.string.settings2_licences), null, p, r),
        )
    }
}

/** What the home screen widget is looked for by, in the three languages. */
private val HOME_WIDGET_WORDS = listOf("widget", "widgets", "home screen", "launcher", "startscherm", "beginscherm", "Startbildschirm", "Homescreen")

object HomeWidgetSearch : SearchPage(Screens.HomeWidget.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.HomeWidget.route
        val p = c.appSettings(c.s(R.string.homewidget_title))
        return listOfNotNull(
            entry("homewidget/values", c.s(R.string.homewidget_shows), io.github.excusemi.pulsesquared.widget.WidgetValue.entries.joinToString(", ") { c.s(it.title) }, p, r, words = HOME_WIDGET_WORDS),
            entry("homewidget/add", c.s(R.string.homewidget_how), null, p, r, words = HOME_WIDGET_WORDS),
            // Only with a choice to make.
            entry("homewidget/watch", c.s(R.string.homewidget_watch), c.s(R.string.homewidget_watch_open), p, r, words = HOME_WIDGET_WORDS).takeIf { c.watch.count > 1 },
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
            entry("freedays/routines", c.s(R.string.rt_tab), c.s(R.string.freedays_routines_sub), p + c.s(R.string.freedays_follows), r),
            entry("freedays/wake", c.s(R.string.wakealarm_title), null, p + c.s(R.string.freedays_follows), r),
        )
    }
}

/** The Routines tab's overview: the routines and the ideas (Notifications moved to the Watch tab, Places, Connections and Plugins to App settings). */
object RoutinesTabSearch : SearchPage(Screens.Routines.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Routines.route
        return listOf(
            entry("routines/mine", c.s(R.string.rt_my_routines), c.s(R.string.rt_routines_none), c.routines(), r, r, icon = SearchIcon.PAGE),
            // Phone notifications on the watch are routines: the hit opens the Routines tab, where their idea is.
            entry("routines/phone_notifications", c.s(R.string.rt_sg_phone), c.s(R.string.rt_sg_phone_about), c.routines(), r, r, block = "routines/mine",
                icon = SearchIcon.PAGE, words = listOf(c.s(R.string.rt_notifications))),
            entry("routines/calls", c.s(R.string.rt_sg_calls), c.s(R.string.rt_sg_calls_about), c.routines(c.s(R.string.rp_ideas)), r, r, block = "routines/mine",
                icon = SearchIcon.ROUTINE),
        ) + listOfNotNull(
            // Find my phone is a routine too: the first of the Ideas there.
            entry("routines/find_phone", c.s(R.string.find_phone), c.s(R.string.rt_sg_find_phone_about), c.routines(c.s(R.string.rp_ideas)), r, r, block = "routines/mine",
                icon = SearchIcon.ROUTINE, words = FIND_PHONE_WORDS).takeIf { c.watch.button },
        )
    }
}

/** Alerts: what each choice does, during Do Not Disturb, vibrate only during it, try on the watch. */
object BuzzPatternsSearch : SearchPage(Screens.BuzzPatterns.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.watchTab(c.s(R.string.rt_group_reaches), c.s(R.string.bz_title))
        val r = Screens.BuzzPatterns.route
        return listOf(
            entry("buzz/list", c.s(R.string.bz_list), c.s(R.string.bz_list_line), p, r),
            entry("buzz/normal", c.s(R.string.bz_normal), c.s(R.string.bz_normal_line), p, r),
            entry("buzz/ring", c.s(R.string.bz_ring), c.s(R.string.bz_ring_line), p, r),
            entry("buzz/dnd", c.s(R.string.bz_dnd), c.s(R.string.bz_dnd_sub), p + c.s(R.string.bz_dnd_group), r,
                words = listOf(c.s(R.string.bz_dnd_always), c.s(R.string.bz_dnd_buzz))),
            entry("buzz/try", c.s(R.string.bz_try), null, p, r),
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

/** Send a test notification: its type and how the watch alerts for it. */
object TestNotificationSearch : SearchPage(Screens.TestNotification.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.watchTab(c.s(R.string.testnotif_page))
        val r = Screens.TestNotification.route
        return listOf(
            entry("testnotif/type", c.s(R.string.testnotif_type), null, p, r, words = listOf(c.s(R.string.testnotif_title))),
            entry("testnotif/pattern", c.s(R.string.bz_pattern), null, p, r, words = listOf(c.s(R.string.testnotif_title), c.s(R.string.bz_title))),
        )
    }
}

/** What the app changes on the watch by itself: listed under the routines on the Routines tab. */
object ChangingSearch : SearchPage(Screens.Routines.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.routines()
        val r = Screens.Routines.route
        val caps = c.watch.caps
        // The app does it by itself: "automatic watch face".
        val words = listOf("automatic", "automatically", "automatisch", "vanzelf", "von selbst")
        return listOfNotNull(
            entry("changing/face", c.s(R.string.auto_face), null, p, r, Screens.Routines.route, words = words),
            entry("changing/step", c.s(R.string.auto_step_reminder), null, p, r, Screens.Routines.route, words = words).takeIf { caps.health },
            entry("changing/hourly", c.s(R.string.auto_hourly_signal), null, p, r, Screens.Routines.route, words = words),
        )
    }
}


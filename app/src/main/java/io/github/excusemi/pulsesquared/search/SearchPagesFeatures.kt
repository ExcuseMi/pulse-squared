package io.github.excusemi.pulsesquared.search

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.catalog.available
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource

/** Today: Edit Today at the bottom of the tab (a watch with health data). */
object TodaySearch : SearchPage(Screens.Today.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        if (!c.watch.caps.health) return emptyList()
        val t = Screens.Today.route
        return listOf(
            entry(io.github.excusemi.pulsesquared.ui.today.TODAY_EDIT_KEY, c.s(R.string.today_edit), c.s(R.string.today_edit_sub), listOf(c.tab(R.string.misc_tab_today)), t, t,
                words = listOf(c.s(R.string.today_add_card), c.s(R.string.today_card_score), c.s(R.string.today_edit_reset), c.s(R.string.today_trends), c.s(R.string.today_card_insight)), icon = SearchIcon.PAGE),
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

/** Connections > Messages: the email accounts, the ntfy topics, the SMS permission and the Telegram and Nextcloud Talk accounts of Send a message. */
object MessagesSearch : SearchPage(Screens.Messages.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val p = c.appSettings(c.s(R.string.rt_connections), c.s(R.string.msg_page))
        val r = Screens.Messages.route
        return listOf(
            entry("messages/email", c.s(R.string.msg_way_email), c.s(R.string.email_add_title), p, r, icon = SearchIcon.CONNECTION),
            entry("messages/ntfy", c.s(R.string.msg_way_ntfy), c.s(R.string.ntfy_add), p, r, icon = SearchIcon.CONNECTION),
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

/** The routines on the Routines tab: each routine by its name and sentence, each While routine by name and the settings it sets. */
object MyRoutinesSearch : SearchPage(Screens.Routines.route) {
    override fun entries(c: SearchContext): List<SearchEntry> {
        val r = Screens.Routines.route
        val t = Screens.Routines.route
        val p = c.routines()
        // A While routine by its name and the settings it sets: a search for a setting lists the routines that set it.
        // A routine by its name and its sentence: the result opens its page.
        val routines = c.data.routines.map { x ->
            entry(SearchKeys.routineRow(x.id), x.title, x.sentence.takeIf { it != x.title }, p + x.group, Screens.Routine.route(x.id), t,
                words = listOf(x.sentence, x.group), icon = SearchIcon.ROUTINE)
        }
        return routines + c.data.whiles.map { (id, name, words) ->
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
                else -> Triple(Screens.Routines.route, Screens.Routines.route, c.routines())
            }
            entry("cond:" + k.key, k.name, sub, path, route, tab, words = listOf(c.s(R.string.when_only), k.group), icon = SearchIcon.CONDITION)
        }
        return phone + free + provided
    }
}

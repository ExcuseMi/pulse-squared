package io.github.excusemi.pulsesquared

sealed class Screens(val route: String) {
    // The bottom bar ([mainTabs]): Today (start), Activities, Sleep, Routines, Device, by what the watch has.
    data object Today : Screens("Today")
    data object Activities : Screens("Activities")
    data object Sleep : Screens("Sleep")
    /** The tide page (watches with tide): a sub-page now, opened from the Tide card on Today. */
    data object Tide : Screens("Tide")
    /** The timeline: nights, naps, workouts and step goals by day, from See all of its card on Today. */
    data object Timeline : Screens("Timeline")
    /**
     * Routines: the person's routines first (each with its switch), what changes by itself, what reaches the watch and
     * what all of it uses (places, connections, plugins), for the watch chosen at its top.
     */
    data object Routines : Screens("Routines")
    data object Device : Screens("Device")
    /** Watch settings: light, heart rate, face, time and widgets in one page, from the Watch tab. */
    data object WatchSettings : Screens("WatchSettings")
    /** Watch widgets: which ones the watch shows with its mode button and their order, from Watch settings. */
    data object WatchModes : Screens("WatchModes")
    /** World time: the home city and the world cities of the watch, from Watch settings. */
    data object WorldTime : Screens("WorldTime")
    /** Connections: Home Assistant, Tasker, Health Connect, TRMNL, from Routines. */
    data object Connections : Screens("Connections")
    /** Messages: the accounts and the SMS permission of Send a message, from Connections. */
    data object Messages : Screens("Messages")
    /** Buzz patterns: how the watch buzzes, one list app-wide, from Routines and from every pattern choice. */
    data object BuzzPatterns : Screens("BuzzPatterns")
    /** A test notification with every field and an alert pattern, from Routines > What reaches you. */
    data object TestNotification : Screens("TestNotification")

    /** From the top bar (on every tab). */
    data object Integrations : Screens("Integrations")
    data object Settings : Screens("Settings")

    /**
     * Activity: everything that happened, newest first, with filter chips (the clock icon in the top bar); a page's
     * "Last:" line opens it filtered to that item ([route] with its filter).
     */
    /** Search: every setting, notification kind, routine, condition, plugin and place of the watch shown (the top bar's search icon). */
    data object Search : Screens("Search")

    data object Activity : Screens("Activity?kind={kind}&item={item}") {
        fun route(f: io.github.excusemi.pulsesquared.ui.activity.ActivityFilter = io.github.excusemi.pulsesquared.ui.activity.ActivityFilter()): String {
            val q = listOfNotNull(f.kind?.let { "kind=" + it.key }, f.item?.let { "item=" + android.net.Uri.encode(it) })
            return "Activity" + if (q.isEmpty()) "" else "?" + q.joinToString("&")
        }
    }
    /** The Alarms page: wake-up alarms, exceptions, weekends and holidays, and a row to the alarms stored on the watch. */
    data object Alarms : Screens("Alarms")
    /** The alarms stored on the watch: the smart alarm and its daily alarms (a page of their own). */
    data object WatchAlarms : Screens("WatchAlarms")
    /** The watch's countdown timer: its start time and quick start times, from the Watch tab. */
    data object WatchTimer : Screens("WatchTimer")
    /** The watch's own tide settings, from the Tide page. */
    data object TideOnWatch : Screens("TideOnWatch")
    data object AppLog : Screens("AppLog")
    data object About : Screens("About")
    /** App log, sending logs, remote help and the update channel, from App settings. */
    data object Troubleshooting : Screens("Troubleshooting")
    /** What Android allows the app, with Allow for each, from App settings and Today's notice. */
    data object Permissions : Screens("Permissions")
    /** Add plugin and Sources: an alias of the Plugins page ([Integrations]) now. */
    data object BuildYourOwn : Screens("BuildYourOwn")
    data object PhoneEvents : Screens("PhoneEvents")
    /** Weekends and holidays: the weekend, the holiday and what follows them, from Settings. */
    data object FreeDays : Screens("FreeDays")
    /** Home screen widget: how to add it, what it shows and of which watch, from Settings. */
    data object HomeWidget : Screens("HomeWidget")
    /** What one placed home screen widget shows, by its id. */
    data object HomeWidgetChoice : Screens("HomeWidgetChoice/{id}") {
        fun route(id: Int) = "HomeWidgetChoice/$id"
    }
    data object NotificationSettings : Screens("NotificationSettings")
    /** Workouts on the watch: which ones, in what order; a tap opens one's settings ([WorkoutActivity]). */
    data object WorkoutSettings : Screens("WorkoutSettings")
    /** The workout that runs now with the phone's GPS, full screen: a tap on Workouts' live card. */
    data object LiveWorkout : Screens("LiveWorkout")
    /** Heart rate zones, from Workouts on the watch. */
    data object HeartZones : Screens("HeartZones")
    /** One While routine's page (watch settings kept a certain way), by its id, for the watch shown. */
    data object WhileRoutine : Screens("WhileRoutine/{id}") {
        fun route(id: String) = "WhileRoutine/" + android.net.Uri.encode(id)
    }
    /** One routine's page (When this happens, do that), by its id. */
    data object Routine : Screens("Routine/{id}") {
        fun route(id: String) = "Routine/" + android.net.Uri.encode(id)
    }
    /** Why a routine ran as it did (a message on the watch), by the run's id. */
    data object RoutineRun : Screens("RoutineRun/{id}") {
        fun route(id: String) = "RoutineRun/" + android.net.Uri.encode(id)
    }
    /** Sent to the watch: the routines' messages, each with why, from Routines. */
    data object RoutinesSent : Screens("RoutinesSent")
    /** On the watch: what fills each content slot (face, tide ports, world cities, alarms), from Routines. */
    data object OnTheWatch : Screens("OnTheWatch")
    /** The step reminder's rules (rules, then Otherwise: the value set by hand), from On the watch, Active now and Profile and goals. */
    /** One content slot's page, by its id ("WORLD_CITY:2"). */
    data object Slot : Screens("Slot/{id}") {
        fun route(id: String) = "Slot/" + android.net.Uri.encode(id)
    }
    /** The setup page of an ntfy subscription or an email account or rule, by its key ("app:ntfy/<id>"). */
    data object Source : Screens("Source/{key}") {
        fun route(key: String) = "Source/" + android.net.Uri.encode(key)
    }
    /** The time the watch is set to, from the Device tab. */
    data object WatchTime : Screens("WatchTime")
    /** The watch battery over time, from the Device tab's battery and the top bar. */
    data object Battery : Screens("Battery")
    /** The watch's own temperature over time, from its row on the Watch tab. */
    data object WatchTemperature : Screens("WatchTemperature")
    /** One measure's history ([io.github.excusemi.pulsesquared.ui.detail.Measure]), opened by a tap on its chart. */
    data object Detail : Screens("Detail/{measure}?day={day}") {
        /** [day]: the day that is open in its list. */
        fun route(measure: io.github.excusemi.pulsesquared.ui.detail.Measure, day: java.time.LocalDate? = null) = "Detail/${measure.name}" + (day?.let { "?day=$it" } ?: "")
    }
    /** A settings catalog category, by id. */
    data object Category : Screens("Category/{id}") {
        fun route(id: String) = "Category/$id"
    }
    data object WorkoutActivity : Screens("WorkoutActivity/{activity}") {
        fun route(activity: Int) = "WorkoutActivity/$activity"
    }
    /** A plugin's page (its switch, settings and status), by plugin id. */
    data object Plugin : Screens("Plugin/{id}") {
        fun route(id: String) = "Plugin/$id"
    }
    /** A plugin's own full screen, for a plugin without page content. */
    data object PluginOwn : Screens("PluginOwn/{id}") {
        fun route(id: String) = "PluginOwn/$id"
    }

    /** A user plugin's page (a script), drawn by the plugin that runs it ([host]). */
    data object UserPlugin : Screens("UserPlugin/{host}/{id}") {
        fun route(host: String, id: String) = "UserPlugin/$host/$id"
    }

    companion object {
        /** Every route, for the check that each one is hosted under the tabs (MainRoutesTest). */
        val all: List<Screens> by lazy {
            Screens::class.java.declaredClasses.filter { Screens::class.java.isAssignableFrom(it) }
                .mapNotNull { runCatching { it.getField("INSTANCE").get(null) as Screens }.getOrNull() }
        }
    }
}

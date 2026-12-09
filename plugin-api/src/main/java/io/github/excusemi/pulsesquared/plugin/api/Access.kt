package io.github.excusemi.pulsesquared.plugin.api

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * What a plugin uses, declared once ([WatchPlugin.access]). The person sees it before turning the plugin on, and the
 * host keeps to it: data of an undeclared kind is not served or delivered, an undeclared control is refused
 * ([FailReason.NOT_DECLARED]). A checked promise to the person, not a sandbox: plugins are compiled into the app.
 */
data class PluginAccess(
    /**
     * The watch and phone data the plugin reads. [DataUse.ALL] for a plugin that maps everything (the person then
     * sees "everything your watch provides"); the host still serves only what is in this set.
     */
    val reads: Set<DataUse> = emptySet(),
    /** What it may make the watch do; [Control.ALL] for all of it. */
    val controls: Set<Control> = emptySet(),
    /** Where its data goes, in a few plain words ("your Home Assistant server", "Health Connect on this phone"). */
    val sendsTo: List<String> = emptyList(),
    /** What it keeps itself ("Home Assistant URL and token"). */
    val stores: List<String> = emptyList(),
    /**
     * What a watch must have for the plugin to work at all (Health Connect: [Capability.HEALTH_LOG]). Never model
     * names: a new model with the same capabilities works without a plugin update.
     */
    val requires: Set<Capability> = emptySet(),
    /** What the plugin uses where a watch has it (Home Assistant: notifications, settings, health, ...). */
    val uses: Set<Capability> = emptySet(),
    /**
     * Android permissions the plugin itself needs, each with a one-line reason (Health Connect's write permissions,
     * POST_NOTIFICATIONS for its own notifications). Phone data the host has ([DataUse.PHONE_LOCATION],
     * [DataUse.PHONE_BATTERY]) is declared under [reads] instead: the host asks for it. The host shows these, asks for
     * the runtime ones when the plugin is turned on ([PluginHost.requestPermissions]) and shows "Needs permission" while
     * one is missing. List only what the plugin uses: its manifest permissions become the app's.
     */
    val androidPermissions: List<AndroidPermission> = emptyList(),
)

/** An Android permission a plugin needs ([PluginAccess.androidPermissions]): its name and why, in a few plain words. */
data class AndroidPermission(val name: String, val reason: String)

/**
 * A kind of data a plugin may read. The host states the kind of every value ([ValueInfo.use]); a value without one is
 * not served to any plugin.
 */
enum class DataUse {
    /** Steps, distance, energy, activity time. */
    STEPS,
    HEART_RATE,
    /** Sleep, nightly recharge, breathing: each night with its heart rate and breathing ([NightRecord.heartRate]). */
    SLEEP,
    BLOOD_OXYGEN,
    WORKOUTS,
    BATTERY_AND_TEMPERATURE,
    /** Watch settings, alarms, cities, timer. */
    WATCH_SETTINGS,
    /**
     * Reading the body profile kept on the watch: height, weight, sex, heart rate limits, VO2max. Writing those rows
     * needs [Control.WATCH_SETTINGS], for good: no separate control for the profile will come.
     */
    BODY_PROFILE,
    /** Watch name, model, firmware, connection. */
    WATCH_INFO,
    /** The phone's time zone, the app's version and state, the time of a read (`event`, `timestamp`, `app.*`). */
    PHONE,
    /** The phone's battery level. */
    PHONE_BATTERY,
    /**
     * The phone's coarse location (about 1 km), read by the host: the host asks the person for the location
     * permission, a plugin never declares one for this. Last known, so it may be old: the app has no background
     * location, it is updated while the app is open. [WatchValues.readAtMillis] is the time of the read, not of the fix.
     */
    PHONE_LOCATION,

    /**
     * What the phone sees of the person, as activity log events: driving, what they do (walking, still, ...), asleep
     * (since 0.3.1), Do Not Disturb. Home and areas need [PHONE_LOCATION], charging and the phone's battery [PHONE_BATTERY], each besides
     * [ACTIVITY_LOG]. Since 0.2.4.
     */
    PHONE_STATE,

    /**
     * The activity log of the app, the watch and the other plugins ([PluginHost.events], [PluginHost.subscribe]): served
     * only after the person also said yes on the plugin's page ("Read the activity log"). A plugin's own events need
     * nothing. An event's values still need their own kind (a step count needs [STEPS], last seen [PHONE_LOCATION]).
     * Since 0.2.3.
     */
    ACTIVITY_LOG,

    /**
     * The calendars the person shared with plugins (phone calendars switched on, ICS links added): events, calendar
     * names and each phone event's own reminder minutes. Read by the JS runtime for its plugins, never the other
     * calendars. Since 0.4.14.
     */
    CALENDAR,

    /**
     * Workout routes: the precise positions the phone recorded during a workout ([PluginHost.workoutRoute]). Personal:
     * served only to a plugin that names it; never part of [ALL]. Since 0.4.24.
     */
    ROUTES,

    /**
     * Location during workouts: the phone's precise positions live while a workout uses the phone's GPS
     * ([WatchEvent.WorkoutStarted], [WatchEvent.WorkoutPosition], [WatchEvent.WorkoutStopped]). Personal: served only to a
     * plugin that names it; never part of [ALL]. Since 0.4.26.
     */
    WORKOUT_LOCATION,

    /**
     * What the person ate: the food entries of every plugin ([DataKind.Food]) and the day's total
     * ([DayRecord.eatenKcal]). Personal: served only to a plugin that names it; never part of [ALL]. Writing needs
     * [Control.FOOD]. Since 0.4.27.
     */
    FOOD;

    companion object {
        /**
         * Every kind but [ROUTES] and [WORKOUT_LOCATION]: for a plugin that maps everything the watch and phone give ([PluginAccess.reads]).
         * Workout routes are named on their own, so "everything" never includes where the person went.
         */
        val ALL: Set<DataUse> get() = entries.toSet() - ROUTES - WORKOUT_LOCATION - FOOD

        /** The kinds that come from the watch (not the phone's, not the activity log). */
        val WATCH: Set<DataUse> get() = entries.toSet() - setOf(PHONE, PHONE_BATTERY, PHONE_LOCATION, PHONE_STATE, ACTIVITY_LOG, CALENDAR, ROUTES, WORKOUT_LOCATION, FOOD)

        /** What a stored record of [kind] needs. */
        fun of(kind: DataKind<*>): DataUse = when (kind) {
            DataKind.Days, DataKind.Hours -> STEPS
            DataKind.HeartRate -> HEART_RATE
            DataKind.Nights -> SLEEP
            DataKind.Workouts -> WORKOUTS
            DataKind.Oxygen -> BLOOD_OXYGEN
            DataKind.Food -> FOOD
        }
    }
}

/** What a plugin may make the watch or the app do. */
enum class Control {
    NOTIFICATIONS,
    WATCH_SETTINGS,
    /** The watch face settings ([SettingInfo.control] says which rows). */
    WATCH_FACE,
    /** Run on a press of the watch button ([PluginNeeds.buttonPress]). */
    BUTTON_PRESS,

    /**
     * Run the person's own plugins (user scripts) and write for them ([PluginHost.userPlugin]): their writes are
     * events with their own actor (PLUGIN, kind USER). Since 0.2.6.
     */
    USER_PLUGINS,

    /**
     * Write food entries ([PluginHost.addFood]): a plugin changes and removes only its own. Never part of [ALL]. Since
     * 0.4.27.
     */
    FOOD;

    companion object {
        /** Every control ([PluginAccess.controls]) but [FOOD], which is named on its own. */
        val ALL: Set<Control> get() = entries.toSet() - FOOD
    }
}

/** A plugin's icon: a drawable of its own resources or a vector. The host has a fallback for none. */
sealed interface PluginIcon {
    data class Drawable(@DrawableRes val id: Int) : PluginIcon

    data class Vector(val image: ImageVector) : PluginIcon
}

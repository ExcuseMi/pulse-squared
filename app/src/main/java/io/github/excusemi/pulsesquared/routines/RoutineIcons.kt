package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind

/** What a routine's row shows in its icon box: what a While routine sets, or what starts a When routine. */
enum class RoutineIcon {
    LIGHT, FACE, SOUND, BUTTON, STEPS, HEART, SLEEP, WAKE, ALARM, TIMER, WORKOUT, POWER, TIME, NOTIFICATIONS,
    RAIN, WEATHER, PLACE, CALENDAR, BATTERY, WATCH, TIDE, MAIL,
    /** A While routine of anything else. */
    SETTINGS,
    /** A When routine whose trigger says nothing more. */
    TRIGGER,
}

/** Which icon a routine gets. Pure. */
object RoutineIcons {
    /**
     * A While routine by its main setting group, the one of its first setting: the light, the face, the watch's sound
     * (sound and vibration, button tones, hourly signal, do not disturb), steps, heart rate, sleep, alarms, workouts.
     */
    fun ofWhile(sets: List<String>): RoutineIcon {
        val id = sets.firstOrNull() ?: return RoutineIcon.SETTINGS
        if (id in io.github.excusemi.pulsesquared.conditions.WatchSound.SETTINGS) return RoutineIcon.SOUND
        if (id == io.github.excusemi.pulsesquared.hrsensor.HrSensor.KEY) return RoutineIcon.HEART
        val category = SettingsCatalog.CATEGORIES.firstOrNull { c -> c.settings.any { it.id == id } } ?: return RoutineIcon.SETTINGS
        val section = category.sections.first { s -> s.settings.any { it.id == id } }.id
        return when (category) {
            SettingsCatalog.FACES -> RoutineIcon.FACE
            SettingsCatalog.ACTIVITY -> RoutineIcon.WORKOUT
            SettingsCatalog.ALARMS -> if (section == SettingsCatalog.TIMER_SECTION) RoutineIcon.TIMER else RoutineIcon.ALARM
            SettingsCatalog.NOTIFICATIONS -> if (section == "how") RoutineIcon.NOTIFICATIONS else RoutineIcon.SOUND
            SettingsCatalog.HEALTH -> when (section) {
                "steps" -> RoutineIcon.STEPS
                "heart" -> RoutineIcon.HEART
                "sleep" -> RoutineIcon.SLEEP
                else -> RoutineIcon.SETTINGS
            }
            SettingsCatalog.WATCH -> when (section) {
                "light" -> RoutineIcon.LIGHT
                "power" -> RoutineIcon.POWER
                "time" -> RoutineIcon.TIME
                else -> RoutineIcon.SETTINGS
            }
            else -> RoutineIcon.SETTINGS
        }
    }

    /** A When routine by its trigger: the kind, else what its condition's or plugin trigger's key speaks of. */
    fun ofTrigger(t: Trigger): RoutineIcon = when (t.kind) {
        TriggerKind.WATCH_BUTTON -> RoutineIcon.BUTTON
        TriggerKind.WATCH_CONNECTED, TriggerKind.WATCH_DISCONNECTED -> RoutineIcon.WATCH
        TriggerKind.HOME_ENTERED, TriggerKind.HOME_LEFT, TriggerKind.AREA_ENTERED, TriggerKind.AREA_LEFT -> RoutineIcon.PLACE
        TriggerKind.FELL_ASLEEP, TriggerKind.SLEEP_LEFT -> RoutineIcon.SLEEP
        TriggerKind.WOKE_UP, TriggerKind.WAKEUP_ALARM_STOPPED, TriggerKind.AWAKE_CHECK_CONFIRMED, TriggerKind.AWAKE_CHECK_MISSED -> RoutineIcon.WAKE
        TriggerKind.FACT_TRUE, TriggerKind.FACT_FALSE, TriggerKind.PROVIDER -> ofKey(t.param)
    }

    /** "js:weather/rain_within_15" is rain, "app:calendar/starts:work" a calendar; words of a plugin's key too ("battery_low"). */
    fun ofKey(key: String): RoutineIcon {
        // A plugin's name says nothing of its trigger ("home_assistant"): only the app's own keys are read whole.
        val k = key.lowercase().let { if (it.startsWith("app:") || '/' !in it) it else it.substringAfter('/') }
        fun has(vararg w: String) = w.any { it in k }
        return when {
            has("rain", "umbrella", "shower") -> RoutineIcon.RAIN
            has("weather", "wind", "pollen", "air_", "cold", "temperature", "storm", "snow") -> RoutineIcon.WEATHER
            has("calendar", "in_event", "event", "meeting") -> RoutineIcon.CALENDAR
            has("tide") -> RoutineIcon.TIDE
            has("battery", "charg") -> RoutineIcon.BATTERY
            has("heart", "pulse", "hr_", "bpm") -> RoutineIcon.HEART
            has("email", "mail", "unread") -> RoutineIcon.MAIL
            has("notif", "ntfy", "message") -> RoutineIcon.NOTIFICATIONS
            has("asleep", "sleep", "bedtime", "night") -> RoutineIcon.SLEEP
            has("wake", "awake", "morning", "sunrise") -> RoutineIcon.WAKE
            has("home", "area", "place", "zone", "location", "arriv", "leav") -> RoutineIcon.PLACE
            has("time", "clock", "hour", "alarm", "timer", "schedule") -> RoutineIcon.TIME
            has("step", "walk", "move") -> RoutineIcon.STEPS
            else -> RoutineIcon.TRIGGER
        }
    }
}

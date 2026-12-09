package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** A routine's icon: what a While routine sets (its first setting's group), what starts a When routine. */
class RoutineIconsTest {
    @Test fun whileRoutinesByWhatTheySet() {
        assertEquals(RoutineIcon.LIGHT, RoutineIcons.ofWhile(listOf("auto_light", "light_duration")))
        assertEquals(RoutineIcon.LIGHT, RoutineIcons.ofWhile(listOf("classic_auto_light")))
        assertEquals(RoutineIcon.FACE, RoutineIcons.ofWhile(FaceRoutine.SETS))
        assertEquals(RoutineIcon.SOUND, RoutineIcons.ofWhile(io.github.excusemi.pulsesquared.conditions.WatchSound.SETTINGS))
        assertEquals(RoutineIcon.SOUND, RoutineIcons.ofWhile(listOf("hourly_signal")))
        assertEquals(RoutineIcon.SOUND, RoutineIcons.ofWhile(listOf("classic_button_tone")))
        assertEquals(RoutineIcon.STEPS, RoutineIcons.ofWhile(listOf("step_reminder")))
        assertEquals(RoutineIcon.HEART, RoutineIcons.ofWhile(listOf("hr_measurement")))
        assertEquals(RoutineIcon.ALARM, RoutineIcons.ofWhile(listOf("smart_alarm")))
        assertEquals(RoutineIcon.TIMER, RoutineIcons.ofWhile(listOf("countdown_timer")))
        assertEquals(RoutineIcon.POWER, RoutineIcons.ofWhile(listOf("classic_power_saving")))
        assertEquals(RoutineIcon.NOTIFICATIONS, RoutineIcons.ofWhile(listOf("notification_pattern")))
        // The first setting decides; anything else is the generic one.
        assertEquals(RoutineIcon.STEPS, RoutineIcons.ofWhile(listOf("step_reminder", "auto_light")))
        assertEquals(RoutineIcon.SETTINGS, RoutineIcons.ofWhile(listOf("energy_unit")))
        assertEquals(RoutineIcon.SETTINGS, RoutineIcons.ofWhile(listOf("gone")))
        assertEquals(RoutineIcon.SETTINGS, RoutineIcons.ofWhile(emptyList()))
    }

    @Test fun whenRoutinesByTheirTrigger() {
        assertEquals(RoutineIcon.PLACE, RoutineIcons.ofTrigger(Trigger(TriggerKind.HOME_ENTERED)))
        assertEquals(RoutineIcon.PLACE, RoutineIcons.ofTrigger(Trigger(TriggerKind.AREA_LEFT, "Gym")))
        assertEquals(RoutineIcon.SLEEP, RoutineIcons.ofTrigger(Trigger(TriggerKind.FELL_ASLEEP)))
        assertEquals(RoutineIcon.WAKE, RoutineIcons.ofTrigger(Trigger(TriggerKind.WOKE_UP)))
        assertEquals(RoutineIcon.WATCH, RoutineIcons.ofTrigger(Trigger(TriggerKind.WATCH_CONNECTED)))
        assertEquals(RoutineIcon.BUTTON, RoutineIcons.ofTrigger(Trigger(TriggerKind.WATCH_BUTTON)))
        assertEquals(RoutineIcon.RAIN, RoutineIcons.ofTrigger(Trigger(TriggerKind.FACT_TRUE, "js:weather/rain_within_15")))
        assertEquals(RoutineIcon.WEATHER, RoutineIcons.ofTrigger(Trigger(TriggerKind.FACT_TRUE, "js:weather/windy")))
        assertEquals(RoutineIcon.CALENDAR, RoutineIcons.ofTrigger(Trigger(TriggerKind.PROVIDER, "app:calendar/starts:work")))
        assertEquals(RoutineIcon.CALENDAR, RoutineIcons.ofTrigger(Trigger(TriggerKind.FACT_FALSE, "app:calendar/in_event:work")))
        assertEquals(RoutineIcon.MAIL, RoutineIcons.ofTrigger(Trigger(TriggerKind.FACT_TRUE, "app:email/unread:a1")))
        assertEquals(RoutineIcon.TIDE, RoutineIcons.ofTrigger(Trigger(TriggerKind.FACT_TRUE, "app:tide/high")))
        assertEquals(RoutineIcon.BATTERY, RoutineIcons.ofTrigger(Trigger(TriggerKind.PROVIDER, "plugin:phone_state/battery_low")))
        assertEquals(RoutineIcon.HEART, RoutineIcons.ofTrigger(Trigger(TriggerKind.FACT_TRUE, "plugin:fit/heart_rate_high")))
        assertEquals(RoutineIcon.NOTIFICATIONS, RoutineIcons.ofTrigger(Trigger(TriggerKind.PROVIDER, "plugin:ntfy/notification")))
        // A plugin's name says nothing: Home Assistant's doorbell is no place.
        assertEquals(RoutineIcon.TRIGGER, RoutineIcons.ofTrigger(Trigger(TriggerKind.PROVIDER, "plugin:home_assistant/doorbell")))
        assertEquals(RoutineIcon.TRIGGER, RoutineIcons.ofTrigger(Trigger(TriggerKind.PROVIDER, "plugin:tasker/washer_done")))
    }
}

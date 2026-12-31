package io.github.excusemi.pulsesquared.routines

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
        assertEquals(RoutineIcon.SOUND, RoutineIcons.ofWhile(listOf("button_vibration")))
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
}

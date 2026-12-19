package io.github.excusemi.pulsesquared.services

import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.wakeup.LateAlarmNotice
import io.github.excusemi.pulsesquared.wakeup.WakeUpNotifications
import org.junit.Assert.assertEquals
import org.junit.Test

/** The app's own phone notifications each have their own id: one never replaces or clears another. */
class NotificationIdsTest {
    @Test fun eachPhoneNotificationHasItsOwnId() {
        val ids = listOf(
            ConnectionNotification.ID, EveningCheck.ID, EveningCheck.BATTERY_ID, EveningCheck.SILENCE_ID, WatchBattery.NOTIFICATION_ID,
            WakeUpNotifications.ID_SERVICE, WakeUpNotifications.ID_FALLBACK, WakeUpNotifications.ID_INFO, WakeUpNotifications.ID_ATTENTION, WakeUpNotifications.ID_ALERT_SUMMARY,
            LateAlarmNotice.ID,
        )
        assertEquals(ids.size, ids.toSet().size)
    }
}

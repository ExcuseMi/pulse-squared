package io.github.excusemi.pulsesquared.notifications

import android.app.Notification
import org.avmedia.gshockapi.NotificationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PhoneNotificationTypeTest {
    private fun of(category: String?, pkg: String = "com.example.app", ringing: Boolean = false) = PhoneNotificationType.of(pkg, category, ringing)

    @Test fun `a ringing call is the watch's incoming call, also a chat app's`() {
        assertEquals(NotificationType.PHONE_CALL_URGENT, of(Notification.CATEGORY_CALL, ringing = true))
        assertEquals(NotificationType.PHONE_CALL_URGENT, of(Notification.CATEGORY_CALL, "com.whatsapp", ringing = true))
        assertEquals(1, PhoneNotificationType.RINGING.value)
    }

    @Test fun `a call that does not ring is no incoming call`() = assertEquals(NotificationType.PHONE_CALL, of(Notification.CATEGORY_CALL))

    @Test fun `alarms, reminders and events are the watch's schedule`() {
        for (c in listOf(Notification.CATEGORY_ALARM, Notification.CATEGORY_REMINDER, Notification.CATEGORY_EVENT)) assertEquals(c, NotificationType.CALENDAR, of(c))
        assertEquals(5, NotificationType.CALENDAR.value)
    }

    @Test fun `the others keep their type`() {
        assertEquals(NotificationType.EMAIL_SMS, of(Notification.CATEGORY_EMAIL))
        assertEquals(NotificationType.MESSAGE, of(Notification.CATEGORY_MESSAGE))
        assertEquals(NotificationType.MESSAGE, of(null, "com.whatsapp"))
        assertEquals(NotificationType.GENERIC, of(Notification.CATEGORY_SOCIAL))
        assertEquals(NotificationType.GENERIC, of(null))
    }

    @Test fun `a ringing call is never kept for sending again`() {
        val n = org.avmedia.gshockapi.AppNotification(PhoneNotificationType.RINGING, "20261201T090000", "Phone", "Sam Example", "Incoming call", key = "k")
        assertFalse(WatchNotificationRules.kept(n))
    }
}

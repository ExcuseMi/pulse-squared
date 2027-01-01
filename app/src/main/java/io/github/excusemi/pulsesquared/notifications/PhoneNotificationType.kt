package io.github.excusemi.pulsesquared.notifications

import android.app.Notification
import org.avmedia.gshockapi.NotificationType

/** The watch's type (its icon and how it alerts) of a phone notification. Pure. */
object PhoneNotificationType {
    /**
     * A ringing call: the watch's incoming call (1), which alerts for up to 20 s until its entry is deleted when the
     * ringing stops. Only an alert choice of Ring like a call is written as it ([onWatch]).
     */
    val RINGING = NotificationType.PHONE_CALL_URGENT

    /**
     * A ringing call with Buzz or Only in the list: the watch's missed call (2), which alerts once and shows a phone
     * icon. The watch writes no words of its own for it: what it shows is ours, the caller and "Incoming call".
     */
    val ONCE = NotificationType.PHONE_CALL

    /** The type [type] goes to the watch as with [pattern]: a ringing call is the watch's incoming call only when it may ring. */
    fun onWatch(type: NotificationType, pattern: BuzzPattern): NotificationType = if (type == RINGING && !pattern.ring) ONCE else type

    private val knownApps = mapOf(
        "com.google.android.calendar" to NotificationType.CALENDAR,
        "com.google.android.gm" to NotificationType.EMAIL_SMS,
        "com.whatsapp" to NotificationType.MESSAGE,
        "com.google.android.apps.messaging" to NotificationType.MESSAGE,
        "com.facebook.messenger" to NotificationType.MESSAGE,
        "com.facebook.katana" to NotificationType.GENERIC, // Social
        "com.twitter.android" to NotificationType.GENERIC, // Social
        "com.instagram.android" to NotificationType.GENERIC, // Social
        "com.linkedin.android" to NotificationType.GENERIC, // Social
    )

    /** The type of a notification of the app [pkg] with Android's [category]; [ringing]: a call that rings now, also a chat app's. */
    fun of(pkg: String, category: String?, ringing: Boolean): NotificationType {
        if (ringing) return RINGING
        knownApps[pkg]?.let { return it }
        return when (category) {
            // Type 6 is email on the watch; the constant named EMAIL is 3, its voicemail.
            Notification.CATEGORY_EMAIL -> NotificationType.EMAIL_SMS
            Notification.CATEGORY_MESSAGE -> NotificationType.MESSAGE
            // The watch's "Schedule": events, alarms and reminders.
            Notification.CATEGORY_EVENT, Notification.CATEGORY_ALARM, Notification.CATEGORY_REMINDER -> NotificationType.CALENDAR
            Notification.CATEGORY_CALL -> NotificationType.PHONE_CALL
            else -> NotificationType.GENERIC
        }
    }
}

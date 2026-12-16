package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore

/**
 * What the policy needs to know about one posted phone notification. [importance] is -1000 when Android did not say.
 * [who]: its sender, group and words for the app's filters ([AppFilter]); its text never shows in [toString].
 */
data class PostedNotification(
    val packageName: String, val flags: Int, val importance: Int, val who: Who = Who.NONE,
    /** Its notification type: the app's Android channel id (null: none known). */
    val channel: String? = null,
)

/**
 * Which phone notifications go to the watch. Nothing is sent until the switch is on, Android's notification access is
 * granted and the app is chosen; ongoing ones (media, navigation, downloads), silent or low-importance ones, group
 * summaries and this app's own never are. Home Assistant messages do not pass through here.
 */
object PhoneNotificationPolicy {
    // The values of android.app.Notification and NotificationManager, written out so the rule runs in a plain unit test.
    const val FLAG_ONGOING_EVENT = 0x00000002
    const val FLAG_FOREGROUND_SERVICE = 0x00000040
    const val FLAG_GROUP_SUMMARY = 0x00000200
    const val IMPORTANCE_DEFAULT = 3
    const val IMPORTANCE_UNKNOWN = -1000

    const val OFF = "phone notifications are off"
    const val NO_ACCESS = "no notification access"
    /** The app is a work app and the weekend is on: the notification stays on the phone. */
    const val QUIET_WEEKEND = "quiet for the weekend"
    /** The app is a work app and holiday mode is on. */
    const val QUIET_HOLIDAY = "quiet for the holiday"
    /** The phone apps' "Only when" rule holds them back now (Do Not Disturb on, say). */
    const val RULE = "only when"
    /** The chosen app's own "Only when" rule holds it back now. */
    const val APP_RULE = "its Only when does not hold"

    /** Why [n] is not sent, in plain words; null = it is sent. */
    fun skipReason(
        on: Boolean, access: Boolean, chosen: Set<String>, n: PostedNotification, ownPackage: String,
    ): String? = when {
        !on -> OFF
        !access -> NO_ACCESS
        n.packageName == ownPackage -> "this app's own"
        n.packageName !in chosen -> "app not chosen"
        n.flags and (FLAG_ONGOING_EVENT or FLAG_FOREGROUND_SERVICE) != 0 -> "ongoing"
        n.flags and FLAG_GROUP_SUMMARY != 0 -> "group summary"
        n.importance != IMPORTANCE_UNKNOWN && n.importance < IMPORTANCE_DEFAULT -> "silent"
        else -> null
    }

    /** A decision as the phone's event: which app (never the text), sent or skipped and why. [watch]: the watch's key, if one. */
    fun decisionEvent(appName: String, skipped: String?, watch: String? = null) {
        val f = LinkedHashMap<String, io.github.excusemi.pulsesquared.events.EventField>()
        f[io.github.excusemi.pulsesquared.log.EventText.APP] = io.github.excusemi.pulsesquared.events.EventField(appName)
        f[io.github.excusemi.pulsesquared.log.EventText.ROUTED] = io.github.excusemi.pulsesquared.events.EventField(
            if (skipped == null) io.github.excusemi.pulsesquared.log.EventText.SENT else io.github.excusemi.pulsesquared.log.EventText.SKIPPED,
        )
        skipped?.let { f[io.github.excusemi.pulsesquared.log.EventText.SKIP_REASON] = io.github.excusemi.pulsesquared.events.EventField(it) }
        io.github.excusemi.pulsesquared.events.Events.emit(
            io.github.excusemi.pulsesquared.events.EventKind.PHONE_NOTIFICATION_RECEIVED, io.github.excusemi.pulsesquared.events.Actor.phone(), f,
            watch = watch,
        )
    }
}

/**
 * What each watch keeps of the phone side ([WatchStore]): its weekend (free days, quiet hours), with the app-wide buzz
 * patterns and holiday mode. Which phone notifications go to a watch is the routines' (app:phone/notification).
 */
class PhoneNotificationSettings(private val store: KeyValueStore, private val watches: WatchStore = WatchStore(store)) {
    /** The weekend of [watch]: Friday 18:00 to Monday 07:00 until the person changes it. */
    fun weekend(watch: String): WeekendWindow = WeekendWindow.decode(watches.get(watch, W_WEEKEND)?.value)

    fun setWeekend(watch: String, window: WeekendWindow) = watches.put(watch, W_WEEKEND, window.encode())

    /** The buzz patterns (Normal, Important, Urgent and the person's own), app-wide. */
    val patterns = BuzzPatterns(store)

    /** Holiday mode (the phone's, not the watch's). */
    val holiday = HolidaySettings(store)

    /** Why work is quiet at [at] (the phone's local time) for [watch]; null when it is not. */
    fun quietAt(watch: String, at: java.time.LocalDateTime): WorkQuiet? = WorkQuiet.at(at, weekend(watch), holiday.active(at.toLocalDate()))

    private companion object {
        const val W_WEEKEND = "phone_notifications.weekend"
    }
}
